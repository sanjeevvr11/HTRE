package htre.rules.draft;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import htre.config.GeminiSettings;
import htre.config.OllamaSettings;
import htre.rules.RuleFormatException;
import htre.rules.RuleJson;
import htre.rules.draft.RuleDrafter.Draft;
import htre.rules.draft.RuleDrafter.Source;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Uses a small HTTP server in place of Gemini and Ollama, with the request and answer formats of their APIs. */
class RuleDrafterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RULE =
            "{\"when\":{\"hcpcs_in\":[\"97110\"],\"units_gt\":4},\"action\":\"FLAG\",\"message\":\"Many units\"}";
    private static final String TEXT = "flag 97110 above 4 units";

    private HttpServer server;
    private volatile String answer;
    private volatile int status = 200;
    private volatile JsonNode request;
    private volatile String geminiAnswer;
    private volatile int geminiStatus = 200;
    private volatile JsonNode geminiRequest;
    private volatile String geminiKey;
    private final CountDownLatch stopped = new CountDownLatch(1);

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/api/generate", exchange -> {
            request = JSON.readTree(exchange.getRequestBody());
            if (answer == null) {
                try {
                    stopped.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return;
            }
            byte[] body = JSON.writeValueAsBytes(JSON.createObjectNode().put("response", answer).put("done", true));
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/v1beta/models/g-model:generateContent", exchange -> {
            geminiRequest = JSON.readTree(exchange.getRequestBody());
            geminiKey = exchange.getRequestHeaders().getFirst("x-goog-api-key");
            byte[] body = geminiAnswer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(geminiStatus, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        stopped.countDown();
        server.stop(0);
    }

    private RuleDrafter drafter() {
        return drafter(null);
    }

    private RuleDrafter drafter(String key) {
        String url = "http://localhost:" + server.getAddress().getPort();
        return new RuleDrafter(new GeminiSettings(url, "g-model", 1, key), new OllamaSettings(url, "a-model", 1));
    }

    private static String fromGemini(String rule) {
        ObjectNode answer = JSON.createObjectNode();
        ArrayNode parts = answer.putArray("candidates").addObject().putObject("content").putArray("parts");
        parts.addObject().put("text", "Let me think").put("thought", true);
        parts.addObject().put("text", rule);
        return answer.toString();
    }

    @Test
    void asksGeminiFirst() throws Exception {
        geminiAnswer = fromGemini(RULE);
        Draft draft = drafter("a-key").draft("R-101", "Watch out for 97110 with at least 5 units");
        assertThat(draft.source()).isEqualTo(Source.GEMINI);
        assertThat(draft.note()).isNull();
        assertThat(draft.rule().id()).isEqualTo("R-101");
        assertThat(draft.rule().message()).isEqualTo("Many units");
        assertThat(geminiKey).isEqualTo("a-key");
        assertThat(geminiRequest.at("/contents/0/parts/0/text").asText()).contains("Watch out for 97110");
        assertThat(geminiRequest.at("/systemInstruction/parts/0/text").asText()).contains("units_gt");
        assertThat(geminiRequest.at("/generationConfig/responseFormat/text/mimeType").asText())
                .isEqualTo("APPLICATION_JSON");
        assertThat(geminiRequest.at("/generationConfig/responseFormat/text/schema/properties/action/enum")).hasSize(2);
        assertThat(request).as("Ollama is not asked").isNull();
    }

    @Test
    void asksOllamaIfGeminiFails() throws Exception {
        answer = RULE;
        assertThat(ollamaNote(null)).isEqualTo("no Gemini key is set");
        assertThat(geminiRequest).as("nothing is sent without a key").isNull();
        geminiAnswer = fromGemini(RULE.replace("97110", "97112"));
        assertThat(ollamaNote("a-key")).contains("the draft from Gemini was rejected", "97112");
        geminiAnswer = "{\"promptFeedback\":{\"blockReason\":\"OTHER\"}}";
        assertThat(ollamaNote("a-key")).isEqualTo("Gemini gave no answer");
        geminiStatus = 429;
        geminiAnswer = "{\"error\":{\"code\":429,\"message\":\"Quota exceeded.\"}}";
        assertThat(ollamaNote("a-key")).isEqualTo("Gemini answered 429: Quota exceeded");
        assertThat(ollamaNote("a\nkey")).contains("not valid").doesNotContain("a\nkey");
    }

    private String ollamaNote(String key) throws RuleFormatException {
        Draft draft = drafter(key).draft("R-101", TEXT);
        assertThat(draft.source()).isEqualTo(Source.OLLAMA);
        assertThat(draft.rule().when().unitsGt()).isEqualTo(4);
        return draft.note();
    }

    @Test
    void usesFixedPhrasesIfBothFail() throws Exception {
        geminiAnswer = fromGemini("not JSON");
        answer = "[]";
        assertThat(assertFallback(drafter("a-key").draft("R-101", TEXT)))
                .contains("Gemini did not return JSON", "the draft from Ollama was rejected");
    }

    @Test
    void theKeyIsNotPrinted() {
        assertThat(new GeminiSettings("http://localhost", "g-model", 1, "a-key").toString()).doesNotContain("a-key");
    }

    @Test
    void sendsOllamaTheRequestAndTheSchema() throws Exception {
        answer = RULE;
        Draft draft = drafter().draft("R-101", "Watch out for 97110 with at least 5 units");
        assertThat(draft.source()).isEqualTo(Source.OLLAMA);
        assertThat(draft.rule().id()).isEqualTo("R-101");
        assertThat(draft.rule().message()).isEqualTo("Many units");
        assertThat(request.get("model").asText()).isEqualTo("a-model");
        assertThat(request.get("stream").asBoolean(true)).isFalse();
        assertThat(request.get("prompt").asText()).contains("Watch out for 97110");
        assertThat(request.at("/format/properties/action/enum")).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "not JSON",
        "[]",
        "{\"when\":{\"hcpcs_in\":[\"97110\"],\"units_gt\":4},\"action\":\"STOP\",\"message\":\"m\"}",
        "{\"when\":{\"hcpcs_in\":[\"97112\"],\"units_gt\":4},\"action\":\"FLAG\",\"message\":\"wrong code\"}",
        "{\"when\":{\"units_gt\":4},\"action\":\"FLAG\",\"message\":\"no code\"}",
        "{\"when\":{\"hcpcs_in\":[\"97110\"],\"units_gt\":40},\"action\":\"FLAG\",\"message\":\"wrong units\"}",
        "{\"when\":{\"hcpcs_in\":[\"97110\"],\"units_gt\":4,\"modifiers_none\":[\"59\"]},\"action\":\"FLAG\","
                + "\"message\":\"invented modifier\"}",
        "{\"when\":{\"hcpcs_in\":[\"97110\"],\"units_gt\":4,\"dos_from\":\"2025-01-01\"},\"action\":\"FLAG\","
                + "\"message\":\"invented date\"}"})
    void fallsBackIfTheModelIsWrong(String wrong) throws Exception {
        answer = wrong;
        assertFallback(drafter().draft("R-101", TEXT));
    }

    @Test
    void fallsBackIfTheModelIsMissingOrSlow() throws Exception {
        answer = "model not found";
        status = 404;
        assertThat(assertFallback(drafter().draft("R-101", TEXT))).contains("404");
        answer = null;
        assertThat(assertFallback(drafter().draft("R-101", TEXT))).endsWith("Ollama took too long");
        stopped.countDown();
        server.stop(0);
        assertThat(assertFallback(drafter().draft("R-101", TEXT))).endsWith("Ollama is not running");
        assertThatThrownBy(() -> drafter().draft("R-101", "look at 97110")).isInstanceOf(RuleFormatException.class)
                .hasMessageContaining("Ollama is not running").hasMessageContaining("fixed phrases");
    }

    private static String assertFallback(Draft draft) {
        assertThat(draft.source()).isEqualTo(Source.TEMPLATE);
        assertThat(draft.rule().when().unitsGt()).isEqualTo(4);
        assertThat(draft.rule().when().codes()).hasToString("97110");
        assertThat(draft.rule().when().modifiersNone()).isEmpty();
        assertThat(draft.note()).isNotBlank();
        return draft.note();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            flag 97110 above 4 units                         | {"hcpcs_in":["97110"],"units_gt":4}
            Flag code 97110 with at least 5 units.           | {"hcpcs_in":["97110"],"units_gt":4}
            flag 97110, 97112 and g0283 above 4              | {"hcpcs_in":["97110","97112","G0283"],"units_gt":4}
            deny 99202-99215 under 2 units for hospitals     | {"hcpcs_in":["99202-99215"],"units_lt":2,"claim_type":"OPH"}
            flag 99202 to 99215 up to 3 units on PRA claims  | {"hcpcs_in":["99202-99215"],"units_lt":4,"claim_type":"PRA"}
            deny 97140 with 97530 unless modifier 59         | {"hcpcs_in":["97140"],"with_hcpcs_in":["97530"],"modifiers_none":["59"]}
            deny 97140 billed with 97530 or 97150 without modifiers 59, XE or XU from April 1, 2026 | {"hcpcs_in":["97140"],"with_hcpcs_in":["97530","97150"],"modifiers_none":["59","XE","XU"],"dos_from":"2026-04-01"}
            deny 97140 unless modifier 59 on practitioner claims | {"hcpcs_in":["97140"],"modifiers_none":["59"],"claim_type":"PRA"}
            deny 97140 unless modifier 59, from 2026-04-01   | {"hcpcs_in":["97140"],"modifiers_none":["59"],"dos_from":"2026-04-01"}
            flag 97110 with modifier GP after 31 Mar 2026    | {"hcpcs_in":["97110"],"modifiers_any":["GP"],"dos_from":"2026-04-01"}
            flag 97110 from 2026-04-01 to 2026-06-30         | {"hcpcs_in":["97110"],"dos_from":"2026-04-01","dos_to":"2026-06-30"}
            flag 97110 before 1 July 2026                    | {"hcpcs_in":["97110"],"dos_to":"2026-06-30"}
            """)
    void fixedPhrases(String text, String when) throws Exception {
        assertThat(JSON.readTree(RuleJson.write(TemplateDrafter.draft("R-1", text)).get("when").toString()))
                .isEqualTo(JSON.readTree(when));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            stop 97110                                   | must start with 'flag' or 'deny'
            flag 97110 for patients under 18 years       | could not understand: patients years
            flag 97110 above 4 units or 97112            | could not understand
            flag 97110 above 4 units, at least 9 units   | sets units_gt twice
            flag 97110 from February 30, 2026            | not a date
            flag 97110 for practitioners and hospitals   | both claim types
            flag                                         | at least one condition
            """)
    void refusesWhatItDoesNotUnderstand(String text, String problem) {
        assertThatThrownBy(() -> TemplateDrafter.draft("R-1", text)).isInstanceOf(RuleFormatException.class)
                .hasMessageContaining(problem);
    }
}
