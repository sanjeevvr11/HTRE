package htre.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.MiniTables;
import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.Quarter;
import htre.tables.PtpTable;
import htre.tables.RawTables;
import htre.tables.Snapshots;
import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VersionRegistryTest {

    private static final Quarter Q1 = Quarter.parse("2026Q1");
    private static final Quarter Q2 = Quarter.parse("2026Q2");
    private static final LocalDate MARCH_31 = LocalDate.of(2026, 3, 31);
    private static final LocalDate APRIL_1 = LocalDate.of(2026, 4, 1);

    @TempDir
    static Path folder;
    private static TableLoader loader;
    private static VersionRegistry both;

    @BeforeAll
    static void load() throws IOException {
        RawTables raw = new RawTables(MiniTables.FOLDER);
        Snapshots snapshots = new Snapshots(folder);
        for (ClaimType claimType : ClaimType.values()) {
            for (Quarter quarter : raw.quarters(claimType)) {
                snapshots.write(raw.readPtp(claimType, quarter));
                snapshots.write(raw.readMue(claimType, quarter));
            }
        }
        loader = new TableLoader(snapshots);
        both = loader.loadAll(List.of(Q1, Q2));
    }

    /** The modifier indicator of the edit that applies on that date, or -1 if none does. */
    private static int indicator(ClaimType claimType, String column1, String column2, LocalDate date) {
        PtpTable ptp = both.find(claimType, date).ptp();
        int row = ptp.find(Hcpcs.encode(column1), Hcpcs.encode(column2), (int) date.toEpochDay(), true);
        return row == PtpTable.NOT_FOUND ? -1 : ptp.modifierIndicator(row);
    }

    private static int mueValue(ClaimType claimType, String code, LocalDate date) {
        return both.find(claimType, date).mue().find(Hcpcs.encode(code)).value();
    }

    @Test
    void theDateOfServicePicksTheQuarter() {
        assertThat(both.find(ClaimType.PRA, LocalDate.of(2026, 1, 1)).quarter()).isEqualTo(Q1);
        assertThat(both.find(ClaimType.PRA, MARCH_31).quarter()).isEqualTo(Q1);
        assertThat(both.find(ClaimType.PRA, APRIL_1).quarter()).isEqualTo(Q2);
        assertThat(both.find(ClaimType.PRA, LocalDate.of(2026, 6, 30)).quarter()).isEqualTo(Q2);
    }

    @Test
    void editsChangeAtTheQuarterBoundary() {
        assertThat(indicator(ClaimType.PRA, "X2001", "X2002", MARCH_31)).isEqualTo(1);
        assertThat(indicator(ClaimType.PRA, "X2001", "X2002", APRIL_1)).isZero();
        assertThat(indicator(ClaimType.PRA, "X1001", "X1005", MARCH_31)).as("last active day").isEqualTo(1);
        assertThat(indicator(ClaimType.PRA, "X1001", "X1005", APRIL_1)).as("deleted").isEqualTo(-1);
        assertThat(indicator(ClaimType.PRA, "X1001", "X1007", MARCH_31)).as("not added yet").isEqualTo(-1);
        assertThat(indicator(ClaimType.PRA, "X1001", "X1007", APRIL_1)).isEqualTo(1);
        assertThat(mueValue(ClaimType.PRA, "X4001", MARCH_31)).isEqualTo(2);
        assertThat(mueValue(ClaimType.PRA, "X4001", APRIL_1)).isEqualTo(3);
    }

    @Test
    void claimTypesNeverShareTables() {
        assertThat(indicator(ClaimType.PRA, "X1001", "X1003", MARCH_31)).isZero();
        assertThat(indicator(ClaimType.OPH, "X1001", "X1003", MARCH_31)).isEqualTo(1);
        assertThat(indicator(ClaimType.PRA, "X5001", "X5002", MARCH_31)).isEqualTo(-1);
        assertThat(mueValue(ClaimType.PRA, "X1001", MARCH_31)).isEqualTo(1);
        assertThat(mueValue(ClaimType.OPH, "X1001", MARCH_31)).isEqualTo(2);
    }

    @Test
    void datesOutsideTheLoadedQuartersFindNothing() throws IOException {
        assertThat(both.find(ClaimType.PRA, LocalDate.of(2025, 12, 31))).isNull();
        assertThat(both.find(ClaimType.PRA, LocalDate.of(2026, 7, 1))).isNull();
        assertThat(VersionRegistry.empty().find(ClaimType.PRA, MARCH_31)).isNull();

        VersionRegistry onlyPra = VersionRegistry.empty().with(loader.load(ClaimType.PRA, Q1));
        assertThat(onlyPra.find(ClaimType.OPH, MARCH_31)).isNull();
    }

    @Test
    void aGapBetweenLoadedQuartersIsNotFilledByTheOlderOne() throws IOException {
        VersionRegistry onlyQ1 = loader.loadAll(List.of(Q1));
        assertThat(onlyQ1.find(ClaimType.PRA, MARCH_31)).isNotNull();
        assertThat(onlyQ1.find(ClaimType.PRA, APRIL_1)).isNull();
    }

    @Test
    void addingAQuarterLeavesTheOldRegistryAndTheOldTablesAlone() throws IOException {
        VersionRegistry before = loader.loadAll(List.of(Q1));
        VersionRegistry after = before.with(loader.load(ClaimType.PRA, Q2));
        assertThat(before.find(ClaimType.PRA, APRIL_1)).isNull();
        assertThat(after.find(ClaimType.PRA, APRIL_1).quarter()).isEqualTo(Q2);
        assertThat(after.find(ClaimType.PRA, MARCH_31)).isSameAs(before.find(ClaimType.PRA, MARCH_31));
        assertThat(after.all()).hasSize(3);
    }

    @Test
    void reloadingAQuarterReplacesIt() throws IOException {
        TableSet again = loader.load(ClaimType.PRA, Q1);
        VersionRegistry after = both.with(again);
        assertThat(after.all()).hasSize(4);
        assertThat(after.find(ClaimType.PRA, MARCH_31)).isSameAs(again);
    }

    @Test
    void aMissingQuarterFailsToLoad() {
        assertThatThrownBy(() -> loader.loadAll(List.of(Q1, Quarter.parse("2026Q3"))))
                .isInstanceOf(IOException.class).hasMessageContaining("PTP-PRA-2026Q3");
    }

    @Test
    void tablesOfDifferentVersionsCannotBePaired() throws IOException {
        TableSet q1 = loader.load(ClaimType.PRA, Q1);
        TableSet q2 = loader.load(ClaimType.PRA, Q2);
        assertThatIllegalArgumentException().isThrownBy(() -> new TableSet(q1.ptp(), q2.mue()));
    }
}
