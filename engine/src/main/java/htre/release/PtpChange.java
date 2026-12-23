package htre.release;

import htre.model.Hcpcs;

/**
 * A code pair whose PTP edit differs between two quarters.
 *
 * @param before modifier indicator in the older quarter, or null if the pair had no edit
 * @param after modifier indicator in the newer quarter, or null if the pair has no edit any more
 */
public record PtpChange(int column1, int column2, Integer before, Integer after) {

    public enum Kind {
        ADDED,
        DELETED,
        INDICATOR
    }

    public Kind kind() {
        return before == null ? Kind.ADDED : after == null ? Kind.DELETED : Kind.INDICATOR;
    }

    public String ruleId() {
        return "PTP:" + Hcpcs.decode(column1) + ":" + Hcpcs.decode(column2);
    }
}
