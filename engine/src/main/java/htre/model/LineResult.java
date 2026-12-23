package htre.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** What the engine found for one claim line. The checkers fill it in on one thread, so it is not thread-safe. */
public final class LineResult {

    public enum Status {
        PASS,
        EDIT,
        /** No loaded table covers the date of service, so nothing was checked. */
        NO_TABLE_VERSION
    }

    private final Claim claim;
    private final ClaimLine line;
    private final boolean tracing;
    private Quarter checkedWith;
    private Status status = Status.PASS;
    // Most lines have no edits, so the lists are created on first use.
    private List<Edit> edits = List.of();
    private List<TraceEntry> trace = List.of();
    private int bypasses;

    public LineResult(Claim claim, ClaimLine line, boolean tracing) {
        this.claim = claim;
        this.line = line;
        this.tracing = tracing;
    }

    /** Notes the version of the tables that this line is checked against. */
    public void checkedWith(Quarter quarter) {
        checkedWith = quarter;
    }

    public void noTableVersion() {
        status = Status.NO_TABLE_VERSION;
    }

    public void fire(Edit edit) {
        if (edits.isEmpty()) {
            edits = new ArrayList<>(2);
        }
        edits.add(edit);
        if (status == Status.PASS) {
            status = Status.EDIT; // A custom edit must not hide that the CMS tables were missing (A-12).
        }
        if (tracing) {
            trace(edit.ruleId(), edit.version(), TraceEntry.Outcome.FIRED, edit.detail());
        }
    }

    /** Counts a bypassed PTP edit. The caller adds the reason with {@link #trace} when {@link #tracing()}. */
    public void bypass() {
        bypasses++;
    }

    public void trace(String ruleId, TableVersion version, TraceEntry.Outcome outcome, String reason) {
        if (trace.isEmpty()) {
            trace = new ArrayList<>(2);
        }
        trace.add(new TraceEntry(ruleId, version, outcome, reason));
    }

    public Claim claim() {
        return claim;
    }

    public ClaimLine line() {
        return line;
    }

    public boolean tracing() {
        return tracing;
    }

    /** The quarter of the tables that were used, or null for {@link Status#NO_TABLE_VERSION}. */
    public Quarter checkedWith() {
        return checkedWith;
    }

    public Status status() {
        return status;
    }

    public List<Edit> edits() {
        return Collections.unmodifiableList(edits);
    }

    public List<TraceEntry> trace() {
        return Collections.unmodifiableList(trace);
    }

    /** PTP edits that matched this line and were switched off by a modifier. */
    public int bypasses() {
        return bypasses;
    }
}
