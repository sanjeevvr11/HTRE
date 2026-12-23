package htre.engine;

import static org.assertj.core.api.Assertions.assertThat;

import htre.MiniTables;
import htre.config.EngineConfig;
import htre.config.PtpSettings;
import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.Edit;
import htre.model.Hcpcs;
import htre.model.LineResult;
import htre.model.LineResult.Status;
import htre.model.Mai;
import htre.model.Modifiers;
import htre.model.Quarter;
import htre.model.TableType;
import htre.model.TableVersion;
import htre.model.TraceEntry;
import htre.store.TableSet;
import htre.store.VersionRegistry;
import htre.tables.MueEdit;
import htre.tables.MueTable;
import htre.tables.PtpTable;
import htre.tables.RawTables;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Every rule of CLAUDE.md section 3, on the tables in testdata/mini_tables. */
class ClaimProcessorTest {

    private static final String Q1_DAY = "2026-02-01";
    private static final String Q2_DAY = "2026-05-01";

    private static EngineConfig config;
    private static VersionRegistry registry;

    @BeforeAll
    static void load() throws IOException {
        config = EngineConfig.read(Path.of("..").resolve(EngineConfig.DEFAULT_FILE));
        registry = registry("2026Q1", "2026Q2");
    }

    private static VersionRegistry registry(String... quarters) throws IOException {
        RawTables raw = new RawTables(MiniTables.FOLDER);
        VersionRegistry loaded = VersionRegistry.empty();
        for (String quarter : quarters) {
            for (ClaimType type : ClaimType.values()) {
                Quarter q = Quarter.parse(quarter);
                loaded = loaded.with(new TableSet(raw.readPtp(type, q), raw.readMue(type, q)));
            }
        }
        return loaded;
    }

    /** A line written as "code", "code*units", "code-modifier,modifier" or "code-modifier*units". */
    private static ClaimLine line(int number, String provider, String date, String text) {
        String[] units = text.split("\\*");
        String[] code = units[0].split("-");
        return new ClaimLine(number, provider, (int) LocalDate.parse(date).toEpochDay(), Hcpcs.encode(code[0]),
                Modifiers.parse(code.length > 1 ? code[1] : ""), units.length > 1 ? Integer.parseInt(units[1]) : 1, 0);
    }

    private static Claim claim(ClaimType type, String date, String... lines) {
        List<ClaimLine> parsed = new ArrayList<>();
        for (String text : lines) {
            parsed.add(line(parsed.size() + 1, "P1", date, text));
        }
        return new Claim("C1", "B1", type, parsed);
    }

    private static List<LineResult> check(Claim claim) {
        return new ClaimProcessor(config, true).process(claim, registry);
    }

    private static List<LineResult> check(String date, String... lines) {
        return check(claim(ClaimType.PRA, date, lines));
    }

    private static List<LineResult> check(PtpSettings settings, String date, String... lines) {
        EngineConfig changed = new EngineConfig(config.tablesDir(), config.preloadQuarters(), 1, settings,
                config.modifiers(), config.rulesDir(), config.gemini(), config.ollama());
        return new ClaimProcessor(changed, true).process(claim(ClaimType.PRA, date, lines), registry);
    }

    /** The fired rules per line, such as ["", "PTP:X1001:X1002"]. */
    private static List<String> rules(List<LineResult> results) {
        return results.stream().map(r -> String.join(" ", r.edits().stream().map(Edit::ruleId).toList())).toList();
    }

    // --- PTP ---

    @Test
    void theColumn2LineIsFlaggedWhateverTheLineOrder() {
        assertThat(rules(check(Q1_DAY, "X1001", "X1002"))).containsExactly("", "PTP:X1001:X1002");
        assertThat(rules(check(Q1_DAY, "X1002", "X1001"))).containsExactly("PTP:X1001:X1002", "");
    }

    @Test
    void aFiredEditNamesItsTableVersionAndTheOtherLine() {
        LineResult result = check(Q1_DAY, "X1001", "X1002").get(1);
        assertThat(result.status()).isEqualTo(Status.EDIT);
        assertThat(result.edits()).singleElement().satisfies(edit -> {
            assertThat(edit.version()).hasToString("PTP-PRA-2026Q1");
            assertThat(edit.detail()).contains("X1001 on line 1").contains("Misuse of Column Two code");
            assertThat(edit.groupId()).isNull();
        });
    }

    @Test
    void bothCodesMustShareTheDateOfServiceAndTheProvider() {
        Claim otherDate = new Claim("C1", "B1", ClaimType.PRA, List.of(
                line(1, "P1", Q1_DAY, "X1001"), line(2, "P1", "2026-02-02", "X1002")));
        Claim otherProvider = new Claim("C1", "B1", ClaimType.PRA, List.of(
                line(1, "P1", Q1_DAY, "X1001"), line(2, "P2", Q1_DAY, "X1002")));
        Claim mixed = new Claim("C1", "B1", ClaimType.PRA, List.of(
                line(1, "P1", Q1_DAY, "X1001"), line(2, "P2", Q1_DAY, "X1002"), line(3, "P1", Q1_DAY, "X1002")));
        assertThat(rules(check(otherDate))).containsExactly("", "");
        assertThat(rules(check(otherProvider))).containsExactly("", "");
        assertThat(rules(check(mixed))).as("results stay in line order").containsExactly("", "", "PTP:X1001:X1002");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            # indicator 1: bypassed by an NCCI-associated modifier on either code
            X1001       | X1002       | fires
            X1001       | X1002-59    | bypassed
            X1001-59    | X1002       | bypassed
            X1001-XS    | X1002       | bypassed
            X1001-25    | X1002       | bypassed
            X1001       | X1002-26    | fires
            X1001-TC    | X1002-26,76 | fires
            X1001       | X1002-26,59 | bypassed
            # A-07: the same anatomic modifier on both codes does not count by itself
            X1001       | X1002-LT    | bypassed
            X1001-LT    | X1002-LT    | fires
            X1001-LT    | X1002-RT    | bypassed
            X1001-LT    | X1002-LT,59 | bypassed
            X1001-LT,RT | X1002-LT    | bypassed
            X1001-59    | X1002-59    | bypassed
            # indicator 0: never bypassed
            X1001       | X1003       | fires
            X1001-59    | X1003-59    | fires
            X1001-LT    | X1003-RT,XU | fires
            """)
    void modifiersBypassByIndicator(String column1, String column2, String outcome) {
        LineResult result = check(Q1_DAY, column1, column2).get(1);
        String rule = "PTP:X1001:" + column2.substring(0, 5);
        assertThat(result.edits()).hasSize(outcome.equals("fires") ? 1 : 0);
        assertThat(result.bypasses()).isEqualTo(outcome.equals("fires") ? 0 : 1);
        assertThat(result.trace()).filteredOn(t -> t.ruleId().equals(rule)).singleElement()
                .extracting(TraceEntry::outcome)
                .isEqualTo(outcome.equals("fires") ? TraceEntry.Outcome.FIRED : TraceEntry.Outcome.BYPASSED);
    }

    @Test
    void theTraceNamesTheModifierThatBypassed() {
        assertThat(check(Q1_DAY, "X1001-26", "X1002-59").get(1).trace()).singleElement()
                .satisfies(t -> assertThat(t.reason()).endsWith("bypassed by 59"));
    }

    @Test
    void indicator9NeverFires() {
        assertThat(rules(check(Q1_DAY, "X1001", "X1004"))).containsExactly("", "");
    }

    @Test
    void modifierScopeCanBeLimitedToColumn2() {
        PtpSettings column2Only = new PtpSettings(true, true, true, true);
        assertThat(rules(check(column2Only, Q1_DAY, "X1001-59", "X1002"))).containsExactly("", "PTP:X1001:X1002");
        assertThat(rules(check(column2Only, Q1_DAY, "X1001", "X1002-59"))).containsExactly("", "");
    }

    @Test
    void theAnatomicRuleCanBeTurnedOff() {
        PtpSettings off = new PtpSettings(false, true, false, true);
        assertThat(rules(check(off, Q1_DAY, "X1001-LT", "X1002-LT"))).containsExactly("", "");
    }

    @ParameterizedTest
    @CsvSource({
        "2026-02-14, ''", "2026-02-15, PTP:X3001:X3002", "2026-03-10, PTP:X3001:X3002", "2026-03-11, ''"})
    void anEditAppliesFromItsEffectiveToItsDeletionDate(String date, String expected) {
        assertThat(rules(check(date, "X3001", "X3002"))).containsExactly("", expected);
    }

    @Test
    void theDeletionDateCanBeExcluded() {
        PtpSettings excluded = new PtpSettings(false, false, true, true);
        assertThat(rules(check(excluded, "2026-03-10", "X3001", "X3002"))).containsExactly("", "");
        assertThat(rules(check(excluded, "2026-03-09", "X3001", "X3002"))).containsExactly("", "PTP:X3001:X3002");
    }

    @Test
    void oneColumn1LineWithoutABypassIsEnoughToFireOnce() {
        assertThat(rules(check(Q1_DAY, "X1001-59", "X1001", "X1002"))).element(2).isEqualTo("PTP:X1001:X1002");
        assertThat(rules(check(Q1_DAY, "X1001-RT", "X1001-LT", "X1002-RT"))).element(2).isEqualTo("PTP:X1001:X1002");
        assertThat(rules(check(Q1_DAY, "X1001-59", "X1001-XU", "X1002"))).element(2).isEqualTo("");
        LineResult result = check(Q1_DAY, "X1001-59", "X1001", "X1001", "X1002").get(3);
        assertThat(result.edits()).singleElement().satisfies(e -> assertThat(e.detail()).contains("on line 2"));
        assertThat(result.bypasses()).isZero();
    }

    @Test
    void everyColumn2LineIsJudgedByItsOwnModifiers() {
        assertThat(rules(check(Q1_DAY, "X1001", "X1002", "X1002-59")))
                .containsExactly("", "PTP:X1001:X1002", "");
    }

    @Test
    void aLineCanHaveSeveralEdits() {
        VersionRegistry tables = tables(new String[][] {{"99213", "36000", "0"}, {"99214", "36000", "1"}},
                new String[][] {{"36000", "1", "1"}});
        List<LineResult> results = new ClaimProcessor(config, false).process(
                claim(ClaimType.PRA, Q1_DAY, "99213", "99214", "36000*2"), tables);
        assertThat(rules(results)).containsExactly("", "", "PTP:99213:36000 PTP:99214:36000 MUE:36000");
        assertThat(results.get(2).trace()).as("tracing is off").isEmpty();
    }

    // --- A-08 needs real E&M code numbers, so it uses tables built here ---

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            36000    | 99202-59    | fires
            36000    | 99499-XU    | fires
            36000    | 77427-59    | fires
            36000    | 99202-25    | bypassed
            36000    | 99202-59,25 | bypassed
            36000-59 | 99202       | bypassed
            36000    | 99201-59    | bypassed
            """)
    void distinctServiceModifiersDoNotCountOnEmCodes(String column1, String column2, String outcome) {
        VersionRegistry tables = tables(new String[][] {{"36000", column2.substring(0, 5), "1"}}, new String[0][]);
        Claim claim = claim(ClaimType.PRA, Q1_DAY, column1, column2);
        assertThat(new ClaimProcessor(config, false).process(claim, tables).get(1).edits())
                .hasSize(outcome.equals("fires") ? 1 : 0);
    }

    /** One PRA 2026Q1 version. PTP rows are {column 1, column 2, indicator}, MUE rows {code, value, MAI}. */
    private static VersionRegistry tables(String[][] ptpRows, String[][] mueRows) {
        try {
            Quarter q1 = Quarter.parse("2026Q1");
            PtpTable.Builder ptp = new PtpTable.Builder(new TableVersion(TableType.PTP, ClaimType.PRA, q1));
            for (String[] row : ptpRows) {
                ptp.add(Hcpcs.encode(row[0]), Hcpcs.encode(row[1]), 0, PtpTable.NO_DELETION,
                        Integer.parseInt(row[2]), "test");
            }
            MueTable.Builder mue = new MueTable.Builder(new TableVersion(TableType.MUE, ClaimType.PRA, q1));
            for (String[] row : mueRows) {
                mue.add(Hcpcs.encode(row[0]),
                        new MueEdit(Integer.parseInt(row[1]), Mai.ofCode(Integer.parseInt(row[2])), "test"));
            }
            return VersionRegistry.empty().with(new TableSet(ptp.build(), mue.build()));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    // --- MUE ---

    @Test
    void mai1ComparesEachLineOnItsOwn() {
        assertThat(rules(check(Q1_DAY, "X4001*2"))).containsExactly("");
        assertThat(rules(check(Q1_DAY, "X4001*3"))).containsExactly("MUE:X4001");
        assertThat(rules(check(Q1_DAY, "X4001*2", "X4001*2"))).as("the sum does not matter").containsExactly("", "");
        assertThat(rules(check(Q1_DAY, "X4001*3", "X4001*1"))).as("only the line over it").containsExactly(
                "MUE:X4001", "");
        assertThat(check(Q1_DAY, "X4001*3").getFirst().edits().getFirst().groupId()).isNull();
    }

    /** X4002 has value 3 in both quarters, with MAI 3 in Q1 and MAI 2 in Q2. */
    @ParameterizedTest
    @ValueSource(strings = {Q1_DAY, Q2_DAY})
    void mai2And3AddUpTheDateOfService(String date) {
        assertThat(rules(check(date, "X4002*3"))).containsExactly("");
        assertThat(rules(check(date, "X4002*4"))).containsExactly("MUE:X4002");
        assertThat(rules(check(date, "X4002*2", "X4002*1"))).containsExactly("", "");

        List<LineResult> over = check(date, "X4002*2", "Y0001*9", "X4002-59*1", "X4002*1");
        assertThat(rules(over)).containsExactly("MUE:X4002", "", "MUE:X4002", "MUE:X4002");
        assertThat(over.stream().flatMap(r -> r.edits().stream()).map(Edit::groupId).distinct())
                .containsExactly("C1:P1:" + date + ":X4002");
    }

    @Test
    void unitsAreAddedUpPerProviderAndDate() {
        Claim claim = new Claim("C1", "B1", ClaimType.PRA, List.of(
                line(1, "P1", Q1_DAY, "X4002*2"), line(2, "P1", "2026-02-02", "X4002*2"),
                line(3, "P2", Q1_DAY, "X4002*2")));
        assertThat(rules(check(claim))).containsExactly("", "", "");
    }

    @Test
    void anMueValueOfZeroFiresOnAnyUnit() {
        assertThat(rules(check(Q1_DAY, "X4003"))).containsExactly("MUE:X4003");
    }

    @Test
    void hugeUnitsDoNotOverflow() {
        String units = "X4002*" + Integer.MAX_VALUE;
        assertThat(rules(check(Q1_DAY, units, units))).containsExactly("MUE:X4002", "MUE:X4002");
    }

    @Test
    void aCodeWithoutAnEntryPasses() {
        assertThat(check(Q1_DAY, "Y0001*500")).singleElement().satisfies(r -> {
            assertThat(r.status()).isEqualTo(Status.PASS);
            assertThat(r.trace()).isEmpty();
        });
    }

    @Test
    void theTraceShowsAnMueCheckThatPassed() {
        assertThat(check(Q1_DAY, "X4002*2", "X4002").get(1).trace()).singleElement().satisfies(t -> {
            assertThat(t.outcome()).isEqualTo(TraceEntry.Outcome.WITHIN_LIMIT);
            assertThat(t.reason()).contains("3 units").contains("over 2 lines").contains("MUE value of 3");
        });
    }

    // --- Versions ---

    @Test
    void theDateOfServicePicksTheTables() {
        assertThat(rules(check("2026-03-31", "X4001*3"))).as("value 2 in Q1").containsExactly("MUE:X4001");
        assertThat(rules(check("2026-04-01", "X4001*3"))).as("value 3 in Q2").containsExactly("");
        assertThat(rules(check("2026-03-31", "X1001", "X1005"))).containsExactly("", "PTP:X1001:X1005");
        assertThat(rules(check("2026-04-01", "X1001", "X1005"))).containsExactly("", "");
        assertThat(rules(check("2026-03-31", "X2001", "X2002-59"))).as("indicator 1").containsExactly("", "");
        assertThat(rules(check("2026-04-01", "X2001", "X2002-59"))).as("indicator 0")
                .containsExactly("", "PTP:X2001:X2002");
    }

    @Test
    void oneClaimCanSpanTwoQuarters() {
        List<LineResult> results = check(new Claim("C1", "B1", ClaimType.PRA, List.of(
                line(1, "P1", "2026-03-31", "X4001*4"), line(2, "P1", "2026-04-01", "X4001*4"),
                line(3, "P1", "2026-07-01", "X4001*4"))));
        assertThat(results).extracting(LineResult::status)
                .containsExactly(Status.EDIT, Status.EDIT, Status.NO_TABLE_VERSION);
        assertThat(results.get(0).edits().getFirst().version()).hasToString("MUE-PRA-2026Q1");
        assertThat(results.get(1).edits().getFirst().version()).hasToString("MUE-PRA-2026Q2");
    }

    @Test
    void datesWithoutATableAreReportedAndNeverPass() {
        for (String date : List.of("2025-12-31", "2026-07-01")) {
            assertThat(check(date, "X1001", "X1003")).allSatisfy(r -> {
                assertThat(r.status()).isEqualTo(Status.NO_TABLE_VERSION);
                assertThat(r.edits()).isEmpty();
            });
        }
    }

    @Test
    void loadingALaterQuarterDoesNotChangeOldResults() throws IOException {
        Claim old = claim(ClaimType.PRA, "2026-03-31", "X2001", "X2002-59", "X4001*3", "X1001", "X1005");
        ClaimProcessor processor = new ClaimProcessor(config, false);
        List<LineResult> before = processor.process(old, registry("2026Q1"));
        List<LineResult> after = processor.process(old, registry);
        assertThat(after).extracting(LineResult::edits).isEqualTo(before.stream().map(LineResult::edits).toList());
        assertThat(rules(before)).containsExactly("", "", "MUE:X4001", "", "PTP:X1001:X1005");
    }

    @Test
    void claimTypesUseTheirOwnTables() {
        String[] lines = {"X1001", "X1003-59"};
        assertThat(rules(check(claim(ClaimType.PRA, Q1_DAY, lines)))).as("indicator 0")
                .containsExactly("", "PTP:X1001:X1003");
        assertThat(rules(check(claim(ClaimType.OPH, Q1_DAY, lines)))).as("indicator 1").containsExactly("", "");
        assertThat(rules(check(claim(ClaimType.OPH, Q1_DAY, "X4001*3")))).as("value 4").containsExactly("");
        assertThat(check(claim(ClaimType.OPH, Q1_DAY, "X5001", "X5002")).get(1).edits().getFirst().version())
                .hasToString("PTP-OPH-2026Q1");
    }

    @Test
    void theWholeCommittedModifierListIsUsed() {
        List<String> all = new ArrayList<>(config.modifiers().anatomic());
        all.addAll(config.modifiers().globalSurgery());
        all.addAll(config.modifiers().other());
        assertThat(all).hasSize(44).allSatisfy(modifier ->
                assertThat(rules(check(Q1_DAY, "X1001", "X1002-" + modifier))).containsExactly("", ""));
        assertThat(Arrays.asList("22", "26", "TC", "50", "76", "GC")).allSatisfy(modifier ->
                assertThat(rules(check(Q1_DAY, "X1001", "X1002-" + modifier))).containsExactly("", "PTP:X1001:X1002"));
    }
}
