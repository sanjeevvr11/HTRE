package htre.cli;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import htre.config.EngineConfig;
import htre.engine.ClaimProcessor;
import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.Edit;
import htre.model.Hcpcs;
import htre.model.LineResult;
import htre.rules.CompiledRule;
import htre.rules.RuleJson;
import htre.store.RegistryHolder;
import htre.store.VersionRegistry;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Writes, checks, tries out and publishes rules, and then runs them in the engine. */
class RulesCommandTest {

    @TempDir
    Path folder;
    private Path config;
    private String out;
    private String err;

    @BeforeEach
    void configWithoutOllama() throws IOException {
        // Port 1 refuses connections, so the test does not depend on what runs on this computer.
        String text = Files.readString(Path.of("../config/engine.yaml"));
        assertThat(text).contains("localhost:11434");
        config = Files.writeString(folder.resolve("engine.yaml"), text.replace("localhost:11434", "localhost:1"));
        Files.copy(Path.of("../config/ncci_modifiers.yaml"), folder.resolve("ncci_modifiers.yaml"));
    }

    private int htre(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.addAll(List.of("--config", config.toString(), "--rules", folder.resolve("rules").toString()));
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        int code = Main.run(all.toArray(String[]::new), new PrintStream(outBytes, true, UTF_8),
                new PrintStream(errBytes, true, UTF_8));
        out = outBytes.toString(UTF_8);
        err = errBytes.toString(UTF_8);
        return code;
    }

    @Test
    void draftCheckPublishRun() throws IOException {
        assertThat(htre("rules", "draft", "flag X4001 above 2 units")).isZero();
        assertThat(out).contains("no Gemini key is set, and Ollama is not running", "drafted by fixed phrases", "saved as R-101 v1, DRAFT",
                "no conflicts found");
        assertThat(htre("rules", "draft", "deny X4001 above 1 units")).isZero();
        assertThat(out).contains("saved as R-102 v1", "CONFLICT: R-102 says DENY and R-101 says FLAG",
                "X4001, units 3", "1 findings");
        assertThat(htre("rules", "publish", "R-101")).isZero();

        Path claims = Files.writeString(folder.resolve("claims.tsv"),
                "claim_id\tline_no\tbene_id\tprovider_id\tclaim_type\tdos\thcpcs\tmodifiers\tunits\tpaid_amount\n"
                        + "C1\t1\tB1\tP1\tPRA\t2026-02-10\tX4001\t\t3\t10.00\n");
        Path tables = folder.resolve("tables");
        assertThat(Main.run(new String[] {"tables", "build", "--raw", "../testdata/mini_tables", "--tables",
            tables.toString()}, new PrintStream(new ByteArrayOutputStream()), System.err)).isZero();
        Path results = folder.resolve("results.jsonl");
        assertThat(htre("run", "--in", claims.toString(), "--out", results.toString(), "--tables", tables.toString(),
                "--quarters", "2026Q1")).as(err).isZero();
        assertThat(out).contains("custom rules: [CUSTOM:R-101@v1]", "CUSTOM 1");
        assertThat(Files.readString(results)).contains("\"rule_id\":\"MUE:X4001\"",
                "{\"edit_type\":\"CUSTOM\",\"rule_id\":\"CUSTOM:R-101@v1\",\"table_version\":null,"
                        + "\"detail\":\"FLAG: flag X4001 above 2 units\"}");

        assertThat(htre("rules", "list")).isZero();
        assertThat(out).contains("active v1", "not active", "2 rules");
        assertThat(htre("rules", "show", "R-101")).isZero();
        assertThat(out).contains("from: flag X4001 above 2 units", "PUBLISHED v1");
        assertThat(htre("rules", "retire", "R-101")).isZero();
        assertThat(htre("rules", "retire", "R-101")).isEqualTo(1);
        assertThat(err).contains("rule R-101 is not active");
    }

    @Test
    void savesARuleFileAndReportsBadOnes() throws IOException {
        Path file = Files.writeString(folder.resolve("rule.json"),
                "{\"id\":\"X-1\",\"action\":\"DENY\",\"message\":\"m\",\"when\":{\"units_gt\":4,\"units_lt\":2}}");
        assertThat(htre("rules", "save", file.toString())).isZero();
        assertThat(out).contains("UNREACHABLE", "units_gt, units_lt");
        Files.writeString(file, "{}");
        assertThat(htre("rules", "save", file.toString())).isEqualTo(1);
        assertThat(err).contains("id is missing");
        assertThat(htre("rules", "show")).isEqualTo(2);
        assertThat(htre("rules", "erase")).isEqualTo(2);
    }

    @Test
    void theSimulationMatchesCountingByHand() throws IOException {
        Random random = new Random(11);
        StringBuilder text = new StringBuilder(
                "claim_id\tline_no\tbene_id\tprovider_id\tclaim_type\tdos\thcpcs\tmodifiers\tunits\tpaid_amount\n");
        int linesHit = 0;
        int lines = 0;
        long cents = 0;
        Set<Integer> claimsHit = new HashSet<>();
        for (int claim = 0; claim < 3000; claim++) {
            int size = 1 + random.nextInt(4);
            String[] codes = new String[size];
            String[] days = new String[size];
            for (int i = 0; i < size; i++) {
                codes[i] = "X400" + random.nextInt(4);
                days[i] = "2026-0" + (1 + random.nextInt(2)) + "-15";
            }
            for (int i = 0; i < size; i++) {
                int units = 1 + random.nextInt(4);
                int paid = random.nextInt(10_000);
                String modifier = random.nextBoolean() ? "59" : "";
                text.append(String.format(Locale.ROOT, "C%d\t%d\tB\tP\tPRA\t%s\t%s\t%s\t%d\t%d.%02d%n", claim, i + 1,
                        days[i], codes[i], modifier, units, paid / 100, paid % 100).replace("\r", ""));
                boolean companion = false;
                for (int j = 0; j < size; j++) {
                    companion |= j != i && codes[j].equals("X4002") && days[j].equals(days[i]);
                }
                lines++;
                if (codes[i].equals("X4001") && units > 2 && modifier.isEmpty() && companion) {
                    linesHit++;
                    cents += paid;
                    claimsHit.add(claim);
                }
            }
        }
        Path claims = Files.writeString(folder.resolve("claims.tsv"), text);
        assertThat(htre("rules", "draft", "deny X4001 with X4002 above 2 units unless modifier 59")).as(err).isZero();
        assertThat(htre("rules", "simulate", "R-101", "--in", claims.toString())).as(err).isZero();
        assertThat(linesHit).isPositive();
        assertThat(out).contains(
                String.format(Locale.ROOT, "(DRAFT) on %,d lines of 3,000 claims", lines),
                String.format(Locale.ROOT, "lines hit:  %,d (", linesHit),
                String.format(Locale.ROOT, "claims hit: %,d (", claimsHit.size()),
                String.format(Locale.ROOT, "paid for the lines hit: $%,.2f", cents / 100.0));
    }

    @Test
    void newRulesComeIntoUseWithoutTouchingTheTables() throws Exception {
        ClaimProcessor processor = new ClaimProcessor(EngineConfig.read(config), false);
        RegistryHolder holder = new RegistryHolder(VersionRegistry.empty());
        Claim claim = new Claim("C", "B", ClaimType.PRA, List.of(
                new ClaimLine(1, "P", 20_000, Hcpcs.encode("X4001"), 0, 3, 0)));
        assertThat(processor.process(claim, holder.get()).getFirst().edits()).isEmpty();
        CompiledRule rule = new CompiledRule(RuleJson.parse(
                "{\"id\":\"R-9\",\"action\":\"FLAG\",\"message\":\"m\",\"when\":{\"units_gt\":2}}"), 3);
        holder.setCustomRules(List.of(rule));
        assertThat(holder.add().customRules()).as("loading tables keeps the rules").containsExactly(rule);
        LineResult result = processor.process(claim, holder.get()).getFirst();
        assertThat(result.edits()).extracting(Edit::ruleId).containsExactly("CUSTOM:R-9@v3");
        assertThat(result.status()).as("a custom edit does not hide the missing table (A-12)")
                .isEqualTo(LineResult.Status.NO_TABLE_VERSION);
    }
}
