package htre.stream;

import htre.model.Edit;
import htre.model.LineResult;
import htre.model.Quarter;
import htre.model.TablesKey;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** What a run did. "In" comes from the input text and "out" from the written results, so a lost line would show. */
public final class RunCounts {

    private static final Lines ONE_CHECKED = new Lines(1, 0);
    private static final Lines ONE_WITHOUT_TABLE = new Lines(0, 1);

    long claimsIn;
    long linesIn;
    long claimsOut;
    long linesOut;
    private long linesPassed;
    private long linesWithEdits;
    private long linesWithoutTable;
    private long ptpEdits;
    private long mueEdits;
    private long customEdits;
    private long bypasses;
    private final Map<TablesKey, Lines> byTables = new TreeMap<>();

    /** Lines whose date of service falls in one quarter. */
    public record Lines(long checked, long withoutTable) {

        private Lines plus(Lines other) {
            return new Lines(checked + other.checked, withoutTable + other.withoutTable);
        }
    }

    /** Counts the finished results of one claim. */
    void addClaim(List<LineResult> results) {
        claimsOut++;
        for (LineResult result : results) {
            linesOut++;
            bypasses += result.bypasses();
            countTables(result);
            switch (result.status()) {
                case PASS -> linesPassed++;
                case EDIT -> linesWithEdits++;
                case NO_TABLE_VERSION -> linesWithoutTable++;
            }
            for (Edit edit : result.edits()) {
                switch (edit.type()) {
                    case PTP -> ptpEdits++;
                    case MUE -> mueEdits++;
                    case CUSTOM -> customEdits++;
                }
            }
        }
    }

    private void countTables(LineResult result) {
        boolean checked = result.checkedWith() != null;
        Quarter quarter = checked ? result.checkedWith() : Quarter.of(LocalDate.ofEpochDay(result.line().dosDay()));
        byTables.merge(new TablesKey(quarter, result.claim().type()), checked ? ONE_CHECKED : ONE_WITHOUT_TABLE,
                Lines::plus);
    }

    void add(RunCounts other) {
        claimsIn += other.claimsIn;
        linesIn += other.linesIn;
        claimsOut += other.claimsOut;
        linesOut += other.linesOut;
        linesPassed += other.linesPassed;
        linesWithEdits += other.linesWithEdits;
        linesWithoutTable += other.linesWithoutTable;
        ptpEdits += other.ptpEdits;
        mueEdits += other.mueEdits;
        customEdits += other.customEdits;
        bypasses += other.bypasses;
        other.byTables.forEach((key, lines) -> byTables.merge(key, lines, Lines::plus));
    }

    /** Lines per claim type and quarter of the date of service. This is a copy. */
    public Map<TablesKey, Lines> byTables() {
        return new TreeMap<>(byTables);
    }

    public boolean balanced() {
        return claimsIn == claimsOut && linesIn == linesOut;
    }

    public long claimsIn() {
        return claimsIn;
    }

    public long linesIn() {
        return linesIn;
    }

    public long claimsOut() {
        return claimsOut;
    }

    public long linesOut() {
        return linesOut;
    }

    public long linesPassed() {
        return linesPassed;
    }

    public long linesWithEdits() {
        return linesWithEdits;
    }

    public long linesWithoutTable() {
        return linesWithoutTable;
    }

    public long ptpEdits() {
        return ptpEdits;
    }

    public long mueEdits() {
        return mueEdits;
    }

    public long customEdits() {
        return customEdits;
    }

    public long bypasses() {
        return bypasses;
    }
}
