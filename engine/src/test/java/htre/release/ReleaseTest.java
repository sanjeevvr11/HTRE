package htre.release;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import htre.MiniTables;
import htre.config.EngineConfig;
import htre.engine.ClaimProcessor;
import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.LineResult;
import htre.model.Mai;
import htre.model.Quarter;
import htre.model.TableType;
import htre.model.TableVersion;
import htre.store.TableSet;
import htre.store.VersionRegistry;
import htre.stream.ClaimReader;
import htre.tables.MueEdit;
import htre.tables.MueTable;
import htre.tables.PtpTable;
import htre.tables.RawTables;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReleaseTest {

    private static final Quarter Q1 = Quarter.parse("2026Q1");
    private static final Quarter Q2 = Quarter.parse("2026Q2");
    private static final String HEADER =
            "claim_id\tline_no\tbene_id\tprovider_id\tclaim_type\tdos\thcpcs\tmodifiers\tunits\tpaid_amount\n";

    private static VersionRegistry tables = VersionRegistry.empty();
    private static ClaimProcessor processor;
    private static QuarterDiff pra;
    private static QuarterDiff oph;

    @TempDir
    Path folder;

    @BeforeAll
    static void load() throws IOException {
        RawTables raw = new RawTables(MiniTables.FOLDER);
        for (ClaimType type : ClaimType.values()) {
            for (Quarter quarter : List.of(Q1, Q2)) {
                tables = tables.with(new TableSet(raw.readPtp(type, quarter), raw.readMue(type, quarter)));
            }
        }
        processor = new ClaimProcessor(EngineConfig.read(Path.of("..").resolve(EngineConfig.DEFAULT_FILE)), true);
        pra = diff(ClaimType.PRA);
        oph = diff(ClaimType.OPH);
    }

    private static QuarterDiff diff(ClaimType type) {
        return QuarterDiff.between(tables.find(type, Q1.firstDay()), tables.find(type, Q2.firstDay()));
    }

    @Test
    void findsEveryChange() {
        assertThat(pra.ptp()).extracting(PtpChange::ruleId, PtpChange::kind, PtpChange::before, PtpChange::after)
                .containsExactly(
                        tuple("PTP:X1001:X1005", PtpChange.Kind.DELETED, 1, null),
                        tuple("PTP:X1001:X1007", PtpChange.Kind.ADDED, null, 1),
                        tuple("PTP:X2001:X2002", PtpChange.Kind.INDICATOR, 1, 0),
                        tuple("PTP:X3001:X3002", PtpChange.Kind.DELETED, 0, null));
        assertThat(pra.mue()).extracting(MueChange::ruleId, MueChange::kind).containsExactly(
                tuple("MUE:X4001", MueChange.Kind.VALUE),
                tuple("MUE:X4002", MueChange.Kind.MAI),
                tuple("MUE:X4003", MueChange.Kind.DELETED),
                tuple("MUE:X4004", MueChange.Kind.ADDED));
        assertThat(oph.ptp()).extracting(PtpChange::ruleId).containsExactly("PTP:X5001:X5002");
        assertThat(oph.mue()).isEmpty();
        assertThat(new MueChange(1, new MueEdit(1, Mai.ofCode(1), ""), new MueEdit(2, Mai.ofCode(3), "")).kind())
                .isEqualTo(MueChange.Kind.VALUE_AND_MAI);
    }

    @Test
    void sameTablesHaveNoChanges() {
        TableSet set = tables.find(ClaimType.PRA, Q1.firstDay());
        assertThat(QuarterDiff.between(set, set).ptp()).isEmpty();
        assertThat(QuarterDiff.between(set, set).mue()).isEmpty();
        assertThatThrownBy(() -> QuarterDiff.between(set, tables.find(ClaimType.OPH, Q2.firstDay())))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void countsSwappedPairs() throws IOException {
        QuarterDiff diff = QuarterDiff.between(pairs(Q1, "A0001", "A0002", "A0003", "A0004"),
                pairs(Q2, "A0002", "A0001", "A0005", "A0006"));
        assertThat(diff.count(PtpChange.Kind.ADDED)).isEqualTo(2);
        assertThat(diff.count(PtpChange.Kind.DELETED)).isEqualTo(2);
        assertThat(diff.swapped()).isEqualTo(1);
    }

    private static TableSet pairs(Quarter quarter, String... codes) throws IOException {
        PtpTable.Builder ptp = new PtpTable.Builder(new TableVersion(TableType.PTP, ClaimType.PRA, quarter));
        for (int i = 0; i < codes.length; i += 2) {
            ptp.add(Hcpcs.encode(codes[i]), Hcpcs.encode(codes[i + 1]), 0, PtpTable.NO_DELETION, 1, "r");
        }
        return new TableSet(ptp.build(),
                new MueTable.Builder(new TableVersion(TableType.MUE, ClaimType.PRA, quarter)).build());
    }

    private Replay.Impact replay(String lines) throws IOException {
        Path file = Files.writeString(folder.resolve("claims.tsv"), HEADER + lines);
        try (ClaimReader reader = new ClaimReader(file)) {
            return Replay.run(reader, processor, tables, Q1, Q2);
        }
    }

    @Test
    void replayShowsWhichLinesChange() throws IOException {
        Replay.Impact impact = replay("""
                SAME\t1\tB\tP\tPRA\t2020-01-01\tX1001\t\t1\t1.00
                SAME\t2\tB\tP\tPRA\t2020-01-01\tX1002\t\t1\t2.00
                NEW\t1\tB\tP\tPRA\t2020-01-01\tX1001\t\t1\t4.00
                NEW\t2\tB\tP\tPRA\t2020-01-01\tX1007\t\t1\t8.50
                GONE\t1\tB\tP\tPRA\t2020-01-01\tX4001\t\t3\t16.25
                OTHER\t1\tB\tP\tPRA\t2020-01-01\tX1001\t\t1\t32.00
                OTHER\t2\tB\tP\tPRA\t2020-01-01\tX1005\t\t1\t64.00
                APART\t1\tB\tP\tPRA\t2020-01-01\tX1001\t\t1\t1.00
                APART\t2\tB\tP\tPRA\t2020-05-05\tX1007\t\t1\t1.00
                """);
        assertThat(impact.claims()).isEqualTo(5);
        assertThat(impact.lines()).isEqualTo(9);
        assertThat(impact.claimsChanged()).isEqualTo(3);
        assertThat(impact.totals()).isEqualTo(Map.of(
                Replay.Kind.NEWLY_FLAGGED, new Replay.Total(1, 850),
                Replay.Kind.NO_LONGER_FLAGGED, new Replay.Total(2, 1625 + 6400),
                Replay.Kind.OTHER_EDITS, new Replay.Total(0, 0)));
        assertThat(impact.rules()).containsExactly(new Replay.RuleImpact("MUE:X4001", 0, 1),
                new Replay.RuleImpact("PTP:X1001:X1005", 0, 1), new Replay.RuleImpact("PTP:X1001:X1007", 1, 0));
        Replay.Example example = impact.examples().getFirst();
        assertThat(example.claim().id()).isEqualTo("NEW");
        assertThat(example.line().lineNo()).isEqualTo(2);
        assertThat(example.before()).isEmpty();
        assertThat(example.after()).containsExactly("PTP:X1001:X1007");
    }

    @Test
    void everyDifferenceComesFromAChangedRule() throws IOException {
        List<String> codes = List.of("X1001", "X1002", "X1005", "X1007", "X2001", "X2002", "X3001", "X3002", "X4001",
                "X4002", "X4003", "X4004", "X5001", "X5002");
        List<String> modifiers = List.of("", "", "59", "LT", "26");
        Random random = new Random(8);
        StringBuilder lines = new StringBuilder();
        for (int claim = 0; claim < 3000; claim++) {
            String type = random.nextInt(4) == 0 ? "OPH" : "PRA";
            for (int line = 1; line <= 4; line++) {
                lines.append("C%d\t%d\tB\tP\t%s\t2020-01-0%d\t%s\t%s\t%d\t1.00\n".formatted(claim, line, type,
                        1 + random.nextInt(2), codes.get(random.nextInt(codes.size())),
                        modifiers.get(random.nextInt(modifiers.size())), 1 + random.nextInt(4)));
            }
        }
        Set<String> changed = pra.ptp().stream().map(PtpChange::ruleId).collect(Collectors.toSet());
        pra.mue().forEach(c -> changed.add(c.ruleId()));
        oph.ptp().forEach(c -> changed.add(c.ruleId()));
        Set<String> seen = replay(lines.toString()).rules().stream().map(Replay.RuleImpact::ruleId)
                .collect(Collectors.toSet());
        assertThat(changed).containsAll(seen);
        assertThat(seen).hasSizeGreaterThanOrEqualTo(6);
    }

    @Test
    void movedClaimsKeepTheirDaysApart() {
        Claim claim = new Claim("C", "B", ClaimType.PRA, List.of(line(1, 500), line(2, 90), line(3, 500)));
        int first = (int) Q2.firstDay().toEpochDay();
        assertThat(ClaimDates.moveTo(claim, Q2).lines()).extracting(ClaimLine::dosDay)
                .containsExactly(first + 1, first, first + 1);
    }

    private static ClaimLine line(int number, int day) {
        return new ClaimLine(number, "P", day, Hcpcs.encode("X1001"), 0, 1, 0);
    }

    @Test
    void boundaryClaimsShowTheChange() {
        PtpChange indicator = pra.ptp().get(2);
        assertThat(BoundaryClaims.of(indicator, pra, processor, tables)).extracting(BoundaryClaims.Case::name,
                c -> fired(c.before()), c -> fired(c.after())).containsExactly(
                        tuple("no modifier", List.of(2), List.of(2)),
                        tuple("59 on column 2", List.of(), List.of(2)),
                        tuple("25 on column 1", List.of(), List.of(2)),
                        tuple("LT on both codes", List.of(2), List.of(2)));
        MueChange value = pra.mue().getFirst();
        assertThat(BoundaryClaims.of(value, pra, processor, tables)).extracting(BoundaryClaims.Case::name,
                c -> fired(c.before()), c -> fired(c.after())).containsExactly(
                        tuple("2 units", List.of(), List.of()),
                        tuple("3 units", List.of(1), List.of()),
                        tuple("4 units", List.of(1), List.of(1)),
                        tuple("2 + 1 units on two lines", List.of(), List.of()),
                        tuple("3 + 1 units on two lines", List.of(1), List.of()));
    }

    /** Numbers of the lines with an edit. */
    private static List<Integer> fired(List<LineResult> results) {
        return results.stream().filter(r -> !r.edits().isEmpty()).map(r -> r.line().lineNo()).toList();
    }

    @Test
    void comparesWithTheCmsLists() throws IOException {
        assertThat(CmsChangeLists.compare(pra, folder.resolve("none"))).isEmpty();
        String note = "\"Copyright notice\nover two lines\"\t\t\nColumn 1\tColumn 2\t\"Modifier\n0=not allowed\"\n";
        zip("ptp.zip", Map.of("MCR_NCCI_Additions_x.txt", note + "X1001\tX1007\t1\r\n",
                "MCR_NCCI_Deletions_x.txt", note + "X1001\tX1005\t1\nX9999\tX9998\t0\n",
                "MCR_NCCI_CCMIChgs_x.txt", note + "X2001\tX2002\t0\n",
                "MCR_NCCI_OCE_Additions_x.txt", note));
        zip("mue.zip", Map.of("MCR_MUE_PRA_Additions_x.txt", "Code\tValue\nX4004\t1\n",
                "MCR_MUE_PRA_Deletions_x.txt", "X4003\t0\n", "MCR_MUE_PRA_Revisions_x.txt", "X4001\t3\nX4002\t4\n"));
        assertThat(CmsChangeLists.compare(pra, folder)).containsExactly(
                new CmsChangeLists.Comparison("PTP additions", 1, 1, 0, 0),
                new CmsChangeLists.Comparison("PTP deletions", 2, 2, 1, 1),
                new CmsChangeLists.Comparison("PTP modifier indicators", 1, 1, 0, 0),
                new CmsChangeLists.Comparison("MUE additions", 1, 1, 0, 0),
                new CmsChangeLists.Comparison("MUE deletions", 1, 1, 0, 0),
                new CmsChangeLists.Comparison("MUE revisions", 2, 2, 1, 1));
        assertThatThrownBy(() -> CmsChangeLists.compare(oph, folder)).isInstanceOf(IOException.class)
                .hasMessageContaining("MCR_NCCI_OCE_Deletions");
    }

    private void zip(String name, Map<String, String> files) throws IOException {
        try (OutputStream file = Files.newOutputStream(folder.resolve(name));
                ZipOutputStream zip = new ZipOutputStream(file)) {
            for (Map.Entry<String, String> entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(UTF_8));
            }
        }
    }
}
