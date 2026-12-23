package htre.model;

/** One rule that matched a line, and what came of it. Only collected when tracing is on. */
public record TraceEntry(String ruleId, TableVersion version, Outcome outcome, String reason) {

    public enum Outcome {
        FIRED,
        /** A PTP edit that a modifier switched off. */
        BYPASSED,
        /** Units are not over the MUE value. */
        WITHIN_LIMIT
    }
}
