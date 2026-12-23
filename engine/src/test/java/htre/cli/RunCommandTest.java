package htre.cli;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import htre.MiniTables;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunCommandTest {

    private static final String CLAIMS = """
            claim_id\tline_no\tbene_id\tprovider_id\tclaim_type\tdos\thcpcs\tmodifiers\tunits\tpaid_amount
            C1\t1\tB1\tP1\tPRA\t2026-02-01\tX1001\t\t1\t1.00
            C1\t2\tB1\tP1\tPRA\t2026-02-01\tX1002\t\t1\t1.00
            C2\t1\tB1\tP1\tPRA\t2026-05-01\tX4002\t\t4\t1.00
            """;

    @TempDir
    Path folder;
    private Path input;
    private Path output;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int htre(String... args) {
        return Main.run(args, new PrintStream(out, true, UTF_8), new PrintStream(err, true, UTF_8));
    }

    private int run(String... more) {
        List<String> args = new ArrayList<>(List.of("run", "--in", input.toString(), "--out", output.toString(),
                "--tables", folder.toString(), "--config", "../config/engine.yaml", "--quarters", "2026Q1,2026Q2"));
        args.addAll(List.of(more));
        return htre(args.toArray(String[]::new));
    }

    private List<JsonNode> results() throws IOException {
        List<JsonNode> results = new ArrayList<>();
        for (String line : Files.readAllLines(output)) {
            results.add(new ObjectMapper().readTree(line));
        }
        return results;
    }

    @BeforeEach
    void prepare() throws IOException {
        input = Files.writeString(folder.resolve("claims.tsv"), CLAIMS);
        output = folder.resolve("results.jsonl");
        assertThat(htre("tables", "build", "--raw", MiniTables.FOLDER.toString(), "--tables", folder.toString()))
                .isZero();
        out.reset();
    }

    @Test
    void writesOneResultPerLine() throws IOException {
        assertThat(run()).as(err.toString(UTF_8)).isZero();
        List<JsonNode> results = results();
        assertThat(results).hasSize(3);
        assertThat(results.get(0)).hasToString("{\"claim_id\":\"C1\",\"line_no\":1,\"result\":\"PASS\",\"edits\":[]}");

        JsonNode ptp = results.get(1).get("edits").get(0);
        assertThat(results.get(1).get("result").asText()).isEqualTo("EDIT");
        assertThat(ptp.get("edit_type").asText()).isEqualTo("PTP");
        assertThat(ptp.get("rule_id").asText()).isEqualTo("PTP:X1001:X1002");
        assertThat(ptp.get("table_version").asText()).isEqualTo("PTP-PRA-2026Q1");
        assertThat(ptp.has("group_id")).isFalse();

        JsonNode mue = results.get(2).get("edits").get(0);
        assertThat(mue.get("table_version").asText()).isEqualTo("MUE-PRA-2026Q2");
        assertThat(mue.get("group_id").asText()).isEqualTo("C2:P1:2026-05-01:X4002");
        assertThat(out.toString(UTF_8)).contains("claims in 2, out 2").contains("lines  in 3, out 3");
    }

    @Test
    void theTraceIsOptional() throws IOException {
        assertThat(run("--trace", "--threads", "2")).isZero();
        JsonNode trace = results().get(1).get("trace");
        assertThat(trace).hasSize(1);
        assertThat(trace.get(0).get("outcome").asText()).isEqualTo("FIRED");
    }

    @Test
    void benchTimesBothWaysAndLeavesNoFile() {
        int code = htre("bench", "--in", input.toString(), "--tables", folder.toString(), "--config",
                "../config/engine.yaml", "--quarters", "2026Q1,2026Q2", "--runs", "2", "--threads", "2");
        assertThat(code).as(err.toString(UTF_8)).isZero();
        assertThat(out.toString(UTF_8)).contains("end to end").contains("checks only")
                .contains("lines in 3, out 3; PTP edits 1, MUE edits 1, bypassed 0").containsPattern("sha256 [0-9a-f]{64}");
    }

    private int reloadDemo(String... more) {
        List<String> args = new ArrayList<>(List.of("reload-demo", "--in", input.toString(), "--tables",
                folder.toString(), "--config", "../config/engine.yaml", "--quarters", "2026Q1", "--load-after", "1"));
        args.addAll(List.of(more));
        return htre(args.toArray(String[]::new));
    }

    @Test
    void reloadDemoLoadsTheNextQuarterAndChecksTheResults() throws IOException {
        StringBuilder claims = new StringBuilder(CLAIMS.lines().findFirst().orElseThrow()).append('\n');
        for (int i = 0; i < 60_000; i++) {
            claims.append("C%d\t1\tB1\tP1\tPRA\t2026-0%d-01\tX4002\t\t4\t1.00\n".formatted(i, i % 2 == 0 ? 3 : 4));
        }
        Files.writeString(input, claims);
        assertThat(reloadDemo("--rate", "30000")).as(err.toString(UTF_8)).isZero();
        assertThat(out.toString(UTF_8)).contains("2026Q2 will be loaded").contains(">> loaded 2026Q2")
                .contains("lines  in 60,000, out 60,000").containsPattern("30,000 lines outside 2026Q2")
                .containsPattern(" 0 wrong lines");
    }

    @Test
    void reloadDemoFailsIfTheClaimsRunOutFirst() {
        assertThat(reloadDemo()).isEqualTo(1);
        assertThat(err.toString(UTF_8)).contains("the claims ended before 2026Q2 was loaded");
        assertThat(reloadDemo("--load", "2026Q1")).isEqualTo(2);
    }

    @Test
    void diffPrintsAndWritesTheReport() throws IOException {
        Path report = folder.resolve("diff.json");
        assertThat(htre("diff", "--from", "2026Q1", "--to", "2026Q2", "--in", input.toString(), "--out",
                report.toString(), "--tables", folder.toString(), "--config", "../config/engine.yaml", "--changes",
                folder.toString())).as(err.toString(UTF_8)).isZero();
        assertThat(out.toString(UTF_8)).contains("PRA, 2026Q1 to 2026Q2", "PTP pairs: 1 added, 2 deleted, 1 with",
                "checked as if they were in 2026Q1 and in 2026Q2");
        JsonNode json = new ObjectMapper().readTree(report.toFile());
        assertThat(json.at("/diffs/0/changes")).hasSize(8);
        assertThat(json.at("/diffs/0/counts/MUE_VALUE").asInt()).isEqualTo(1);
        assertThat(json.at("/replay/claims").asInt()).isEqualTo(2);
        assertThat(htre("diff", "--from", "2026Q2", "--to", "2026Q1", "--config", "../config/engine.yaml"))
                .isEqualTo(2);
    }

    @Test
    void reportsBadInput() throws IOException {
        assertThat(htre("run", "--in", "x")).isEqualTo(2);
        assertThat(run("--threads", "0")).isEqualTo(2);
        assertThat(run("--trace", "--trace")).isEqualTo(2);
        assertThat(err.toString(UTF_8)).contains("--out is missing").contains("--threads must be 1 or more")
                .contains("--trace is given twice");

        Files.writeString(input, CLAIMS + "C3\t1\n");
        assertThat(run()).isEqualTo(1);
        assertThat(err.toString(UTF_8)).contains("claims.tsv:5: expected 10 columns, found 2");
    }
}
