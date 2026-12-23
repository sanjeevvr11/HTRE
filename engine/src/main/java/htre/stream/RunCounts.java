package htre.stream;

import htre.model.Edit;
import htre.model.EditType;
import htre.model.LineResult;
import java.util.List;

/** What a run did. "In" comes from the input text and "out" from the written results, so a lost line would show. */
public final class RunCounts {

    long claimsIn;
    long linesIn;
    long claimsOut;
    long linesOut;
    private long linesPassed;
    private long linesWithEdits;
    private long linesWithoutTable;
    private long ptpEdits;
    private long mueEdits;
    private long bypasses;

    /** Counts the finished results of one claim. */
    void addClaim(List<LineResult> results) {
        claimsOut++;
        for (LineResult result : results) {
            linesOut++;
            bypasses += result.bypasses();
            switch (result.status()) {
                case PASS -> linesPassed++;
                case EDIT -> linesWithEdits++;
                case NO_TABLE_VERSION -> linesWithoutTable++;
            }
            for (Edit edit : result.edits()) {
                if (edit.type() == EditType.PTP) {
                    ptpEdits++;
                } else {
                    mueEdits++;
                }
            }
        }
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
        bypasses += other.bypasses;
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

    public long bypasses() {
        return bypasses;
    }
}
