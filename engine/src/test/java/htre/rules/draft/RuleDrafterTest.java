package htre.rules.draft;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import htre.config.OllamaSettings;
import htre.rules.RuleFormatException;
import htre.rules.RuleJson;
import htre.rules.draft.RuleDrafter.Draft;
import htre.rules.draft.RuleDrafter.Source;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Uses a small HTTP server in place of Ollama, with the request and answer format of its API. */
class RuleDrafterTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TEXT = "flag 97110 above 4 units";

    private HttpServer server;
    private volatile String answer;
    private volatile int status = 200;
    private volatile JsonNode request;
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
        server.start();
    }

    @AfterEach
    void stop() {
        stopped.countDown();
        server.stop(0);
    }

    private RuleDrafter drafter() {
        return new RuleDrafter(new OllamaSettings("http://localhost:" + server.getAddress().getPort(), "a-model", 1));
    }

    @Test
    void usesTheModelIfItIsThere() throws Exception {
        answer = "{\"when\":{\"hcpcs_in\":[\"97110\"],\"units_gt\":4},\"action\":\"FLAG\",\"message\":\"Many units\"}";
        Draft draft = drafter().draft("R-101", "Watch out for 97110 with at least 5 units");
        assertThat(draft.source()).isEqualTo(Source.OLLAMA);
        assertThat(draft.note()).isNull();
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
        assertThat(assertFallback(drafter().draft("R-101", TEXT))).isEqualTo("Ollama took too long");
        stopped.countDown();
        server.stop(0);
        assertThat(assertFallback(drafter().draft("R-101", TEXT))).isEqualTo("Ollama is not running");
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
