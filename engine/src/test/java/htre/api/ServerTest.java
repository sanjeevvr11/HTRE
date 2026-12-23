package htre.api;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import htre.MiniTables;
import htre.config.EngineConfig;
import htre.config.GeminiSettings;
import htre.config.OllamaSettings;
import htre.model.ClaimType;
import htre.model.Quarter;
import htre.tables.RawTables;
import htre.tables.Snapshots;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** Talks to a running server over HTTP, as the page does. */
@Timeout(60)
class ServerTest {

    private static final int CLAIMS = 40_000;
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path folder;
    private final HttpClient http = HttpClient.newHttpClient();
    private Server server;
    private int status;

    @BeforeEach
    void start() throws IOException {
        RawTables raw = new RawTables(MiniTables.FOLDER);
        Snapshots snapshots = new Snapshots(folder.resolve("tables"));
        for (ClaimType type : ClaimType.values()) {
            for (String quarter : List.of("2026Q1", "2026Q2")) {
                snapshots.write(raw.readPtp(type, Quarter.parse(quarter)));
                snapshots.write(raw.readMue(type, Quarter.parse(quarter)));
            }
        }
        StringBuilder claims = new StringBuilder(
                "claim_id\tline_no\tbene_id\tprovider_id\tclaim_type\tdos\thcpcs\tmodifiers\tunits\tpaid_amount\n");
        for (int i = 0; i < CLAIMS; i++) {
            String date = i % 2 == 0 ? "2026-02-01" : "2026-05-01";
            claims.append("C%d\t1\tB\tP\tPRA\t%s\tX1001\t\t1\t1.00\n".formatted(i, date));
            claims.append("C%d\t2\tB\tP\tPRA\t%s\tX1002\t%s\t1\t2.00\n".formatted(i, date, i % 3 == 0 ? "59" : ""));
            claims.append("C%d\t3\tB\tP\tPRA\t%s\tX4001\t\t3\t4.00\n".formatted(i, date));
        }
        Files.createDirectories(folder.resolve("claims"));
        Files.writeString(folder.resolve("claims/some.tsv"), claims);
        Files.writeString(folder.resolve("secret.tsv"), claims);

        EngineConfig c = EngineConfig.read(Path.of("..").resolve(EngineConfig.DEFAULT_FILE));
        EngineConfig config = new EngineConfig(c.tablesDir(), c.preloadQuarters(), 2, c.ptp(), c.modifiers(), c.rulesDir(),
                new GeminiSettings("http://localhost:1", "none", 1, null), new OllamaSettings("http://localhost:1", "none", 1));
        server = new Server(new Workspace(config, new Workspace.Folders(true, folder.resolve("tables"),
                folder.resolve("claims"), folder.resolve("rules"), List.of(Quarter.parse("2026Q1")))), Path.of("../ui"));
        server.start(0);
    }

    @AfterEach
    void stop() {
        server.close();
    }

    private JsonNode send(HttpRequest.Builder request) throws Exception {
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        status = response.statusCode();
        return JSON.readTree(response.body());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path));
    }

    private JsonNode get(String path) throws Exception {
        return send(request(path));
    }

    private JsonNode post(String path, String body) throws Exception {
        return send(request(path).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private JsonNode waitFor(Predicate<JsonNode> condition) throws Exception {
        for (JsonNode now = get("/api/status"); ; now = get("/api/status")) {
            if (condition.test(now)) {
                return now;
            }
            Thread.sleep(20);
        }
    }

    @Test
    void servesThePage() throws Exception {
        for (String file : List.of("/", "/app.js", "/style.css", "/fonts/archivo.woff2")) {
            assertThat(http.send(request(file).build(), HttpResponse.BodyHandlers.ofString()).statusCode())
                    .as(file).isEqualTo(200);
        }
    }

    @Test
    void aQuarterAndARuleCanBeAddedWhileClaimsRun() throws Exception {
        assertThat(post("/api/stream/start", "{\"file\":\"some.tsv\",\"rate\":60000}").at("/stream/running").asBoolean())
                .isTrue();
        post("/api/stream/start", "{\"file\":\"some.tsv\",\"rate\":0}");
        assertThat(status).as("only one stream at a time").isEqualTo(400);
        post("/api/tables/reset", "{}");
        assertThat(status).as("no reset during a stream").isEqualTo(400);

        waitFor(s -> s.at("/stream/lines_out").asLong() > 20_000);
        post("/api/tables/load", "{\"quarter\":\"2026Q2\"}");
        String rule = "{\"id\":\"R-101\",\"action\":\"FLAG\",\"message\":\"m\",\"when\":{\"units_gt\":2}}";
        assertThat(post("/api/rules", "{\"rule\":" + rule + "}").get("version").asInt()).isEqualTo(1);
        assertThat(post("/api/rules/publish", "{\"id\":\"R-101\",\"version\":1}").get("active").asInt()).isEqualTo(1);

        JsonNode end = waitFor(s -> !s.at("/stream/running").asBoolean());
        JsonNode run = end.get("stream");
        assertThat(run.get("error").isNull()).isTrue();
        assertThat(run.get("lines_in").asLong()).isEqualTo(3L * CLAIMS);
        assertThat(run.get("lines_out").asLong()).isEqualTo(3L * CLAIMS);
        assertThat(run.get("custom").asLong()).isBetween(1L, CLAIMS - 1L);
        JsonNode second = run.get("by_tables").get(1);
        assertThat(second.get("quarter").asText()).isEqualTo("2026Q2");
        assertThat(second.get("checked").asLong()).isPositive();
        assertThat(second.get("without_table").asLong()).isPositive();
        assertThat(run.get("recent")).isNotEmpty();
        assertThat(end.get("custom_rules").get(0).asText()).isEqualTo("CUSTOM:R-101@v1");

        JsonNode reset = post("/api/tables/reset", "{}");
        assertThat(reset.get("quarters_in_use")).hasSize(1);
        assertThat(reset.get("custom_rules")).as("a reset keeps the rules").hasSize(1);
        post("/api/rules/retire", "{\"id\":\"R-101\"}");
        assertThat(get("/api/status").get("custom_rules")).isEmpty();
    }

    @Test
    void aStoppedStreamLosesNothing() throws Exception {
        post("/api/stream/start", "{\"file\":\"some.tsv\",\"rate\":20000}");
        waitFor(s -> s.at("/stream/lines_out").asLong() > 0);
        post("/api/stream/stop", "{}");
        JsonNode run = waitFor(s -> !s.at("/stream/running").asBoolean()).get("stream");
        assertThat(run.get("lines_out").asLong()).isEqualTo(run.get("lines_in").asLong()).isLessThan(3L * CLAIMS);
    }

    @Test
    void inspectsClaims() throws Exception {
        JsonNode claim = get("/api/claims?file=some.tsv&id=C2");
        assertThat(claim.at("/lines/1/edits/0/rule_id").asText()).isEqualTo("PTP:X1001:X1002");
        assertThat(claim.at("/lines/1/edits/0/table_version").asText()).isEqualTo("PTP-PRA-2026Q1");
        assertThat(get("/api/claims?file=some.tsv&id=C0").at("/lines/1/trace/0/outcome").asText())
                .isEqualTo("BYPASSED");
        assertThat(get("/api/claims/examples?file=some.tsv").findValuesAsText("kind"))
                .containsExactly("PTP edit", "PTP bypassed", "MUE edit", "No table version");

        get("/api/claims?file=some.tsv&id=nope");
        assertThat(status).isEqualTo(404);
        get("/api/claims?file=../secret.tsv&id=C2");
        assertThat(status).as("only listed files").isEqualTo(400);

        String typed = "{\"claim_type\":\"PRA\",\"lines\":[{\"hcpcs\":\"x1001\",\"dos\":\"2026-02-01\",\"units\":1},"
                + "{\"hcpcs\":\"X1002\",\"dos\":\"2026-02-01\",\"units\":1,\"modifiers\":\"%s\"}]}";
        assertThat(post("/api/claims/check", typed.formatted("26")).at("/lines/1/result").asText()).isEqualTo("EDIT");
        assertThat(post("/api/claims/check", typed.formatted("26, 59")).at("/lines/1/result").asText())
                .isEqualTo("PASS");
        assertThat(post("/api/claims/check", typed.formatted("5")).get("error").asText()).contains("not a modifier");
        assertThat(status).isEqualTo(400);
    }

    @Test
    void draftsChecksAndSimulatesRules() throws Exception {
        JsonNode draft = post("/api/rules/draft", "{\"text\":\"flag X4001 above 2 units\"}");
        assertThat(draft.get("source").asText()).isEqualTo("TEMPLATE");
        assertThat(draft.get("note").asText()).isEqualTo("no Gemini key is set, and Ollama is not running");
        assertThat(draft.at("/rule/id").asText()).isEqualTo("R-101");
        assertThat(get("/api/rules")).as("a draft is not saved").isEmpty();
        JsonNode impact = post("/api/rules/simulate", "{\"file\":\"some.tsv\",\"rule\":" + draft.get("rule") + "}");
        assertThat(impact.get("lines_hit").asInt()).isEqualTo(CLAIMS);
        assertThat(impact.get("paid").asDouble()).isEqualTo(4.0 * CLAIMS);

        post("/api/rules", "{\"text\":\"t\",\"rule\":" + draft.get("rule") + "}");
        JsonNode second = post("/api/rules/draft", "{\"text\":\"deny X4001 above 1 units\"}");
        assertThat(second.at("/findings/0/kind").asText()).isEqualTo("CONFLICT");
        assertThat(second.at("/findings/0/witness/lines/0/units").asInt()).isEqualTo(3);
        assertThat(post("/api/rules/check", "{\"rule\":{\"id\":\"R-1\"}}").get("problems")).hasSize(3);
        assertThat(status).isEqualTo(400);
    }

    @Test
    void comparesQuartersWithoutLoadingThem() throws Exception {
        String quarters = "from=2026Q1&to=2026Q2&claim_type=PRA";
        JsonNode release = get("/api/release?" + quarters);
        assertThat(release.at("/counts/PTP_DELETED").asInt()).isEqualTo(2);
        assertThat(release.get("matching").asInt()).isEqualTo(8);
        assertThat(get("/api/release?" + quarters + "&kind=MUE_VALUE&code=x4001").get("changes")).hasSize(1);
        JsonNode cases = get("/api/release/cases?" + quarters + "&rule_id=PTP:X2001:X2002");
        assertThat(cases.at("/1/name").asText()).isEqualTo("59 on column 2");
        assertThat(cases.at("/1/before/1/result").asText()).isEqualTo("PASS");
        assertThat(cases.at("/1/after/1/result").asText()).isEqualTo("EDIT");
        JsonNode replay = post("/api/release/replay", "{\"from\":\"2026Q1\",\"to\":\"2026Q2\",\"file\":\"some.tsv\"}");
        assertThat(replay.at("/lines_changed/NO_LONGER_FLAGGED/lines").asInt()).isEqualTo(CLAIMS);
        assertThat(get("/api/status").get("quarters_in_use")).as("the tables in use do not change").hasSize(1);

        get("/api/release?from=2026Q2&to=2026Q1&claim_type=PRA");
        assertThat(status).isEqualTo(400);
        get("/api/release/cases?" + quarters + "&rule_id=PTP:X1001:X1002");
        assertThat(status).isEqualTo(404);
    }

    @Test
    void refusesOtherWebsites() throws Exception {
        send(request("/api/status").header("Origin", "https://example.com"));
        assertThat(status).isEqualTo(400);
        send(request("/api/status").header("Origin", "http://localhost:" + server.port()));
        assertThat(status).isEqualTo(200);
        send(request("/api/stream/stop").header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("{}")));
        assertThat(status).isEqualTo(400);
        // The Java client does not let us set Host, so this one is written by hand.
        try (Socket socket = new Socket("127.0.0.1", server.port())) {
            socket.getOutputStream().write("GET /api/status HTTP/1.1\r\nHost: example.com\r\nConnection: close\r\n\r\n"
                    .getBytes(UTF_8));
            assertThat(new String(socket.getInputStream().readAllBytes(), UTF_8)).startsWith("HTTP/1.1 400");
        }
    }
}
