package htre.tables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.Quarter;
import htre.model.TableType;
import htre.model.TableVersion;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PtpTableTest {

    private static final TableVersion Q1 = new TableVersion(TableType.PTP, ClaimType.PRA, Quarter.parse("2026Q1"));
    private static final int A = Hcpcs.encode("X1001");
    private static final int B = Hcpcs.encode("X1002");
    private static final int C = Hcpcs.encode("X1003");

    private final PtpTable.Builder builder = new PtpTable.Builder(Q1);

    private static int day(String date) {
        return (int) LocalDate.parse(date).toEpochDay();
    }

    private void add(int column1, int column2, String effective, String deletion, int indicator)
            throws TableFormatException {
        builder.add(column1, column2, day(effective), deletion.equals("*") ? PtpTable.NO_DELETION : day(deletion),
                indicator, "because");
    }

    private static boolean active(PtpTable table, String date, boolean inclusive) {
        return table.find(A, B, day(date), inclusive) != PtpTable.NOT_FOUND;
    }

    @Test
    void theOrderOfThePairMatters() throws TableFormatException {
        add(A, B, "2020-01-01", "*", 1);
        PtpTable table = builder.build();
        int row = table.find(A, B, day("2026-02-01"), true);
        assertThat(table.modifierIndicator(row)).isEqualTo(1);
        assertThat(table.rationale(row)).isEqualTo("because");
        assertThat(table.pair(row)).isEqualTo(Hcpcs.pairKey(A, B));
        assertThat(table.find(B, A, day("2026-02-01"), true)).isEqualTo(PtpTable.NOT_FOUND);
        assertThat(table.find(A, C, day("2026-02-01"), true)).isEqualTo(PtpTable.NOT_FOUND);
    }

    @Test
    void anEditAppliesFromItsEffectiveDateToItsDeletionDate() throws TableFormatException {
        add(A, B, "2026-02-10", "2026-03-10", 0);
        PtpTable table = builder.build();
        assertThat(active(table, "2026-02-09", true)).isFalse();
        assertThat(active(table, "2026-02-10", true)).isTrue();
        assertThat(active(table, "2026-03-10", true)).isTrue();
        assertThat(active(table, "2026-03-11", true)).isFalse();
    }

    @Test
    void theDeletionDateCanBeExcluded() throws TableFormatException {
        add(A, B, "2020-01-01", "2026-03-31", 0);
        PtpTable table = builder.build();
        assertThat(active(table, "2026-03-30", false)).isTrue();
        assertThat(active(table, "2026-03-31", false)).isFalse();
        assertThat(active(table, "2026-03-31", true)).isTrue();
    }

    @Test
    void picksThePeriodThatCoversTheDateWhenAPairHasSeveral() throws TableFormatException {
        add(A, B, "2026-03-01", "*", 0);
        add(A, C, "2020-01-01", "*", 0);
        add(A, B, "2020-01-01", "2026-01-31", 1);
        PtpTable table = builder.build();
        assertThat(table.modifierIndicator(table.find(A, B, day("2026-01-31"), true))).isEqualTo(1);
        assertThat(active(table, "2026-02-15", true)).isFalse();
        assertThat(table.modifierIndicator(table.find(A, B, day("2026-03-01"), true))).isZero();
    }

    @Test
    void leavesOutRowsThatCannotFireInTheQuarterAndCountsThem() throws TableFormatException {
        add(A, B, "2026-01-15", "2026-01-15", 9);
        add(A, B, "2020-01-01", "2025-12-31", 1);
        add(A, B, "2026-04-01", "*", 1);
        add(A, C, "2020-01-01", "2026-01-01", 1);
        add(B, C, "2026-03-31", "*", 1);
        PtpTable table = builder.build();
        assertThat(table.counts()).isEqualTo(new PtpTable.Counts(5, 1, 2));
        assertThat(table.size()).isEqualTo(2).isEqualTo(table.counts().kept());
        assertThat(active(table, "2026-01-15", true)).as("indicator 9 never fires").isFalse();
        assertThat(table.find(A, C, day("2026-01-01"), true)).isNotNegative();
        assertThat(table.find(B, C, day("2026-03-31"), true)).isNotNegative();
    }

    @Test
    void twoEditsForOnePairOnTheSameDayAreRejected() throws TableFormatException {
        add(A, B, "2020-01-01", "2026-02-01", 1);
        add(A, B, "2026-02-01", "*", 0);
        assertThatThrownBy(builder::build).isInstanceOf(TableFormatException.class)
                .hasMessageContaining("X1001/X1002").hasMessageContaining("2026-02-01");
    }

    @Test
    void aDeletionBeforeTheEffectiveDateIsRejected() {
        assertThatThrownBy(() -> add(A, B, "2026-02-01", "2026-01-31", 1)).isInstanceOf(TableFormatException.class);
    }
}
