package htre.release;

import htre.model.Hcpcs;
import htre.tables.MueEdit;

/**
 * A code whose unit limit differs between two quarters.
 *
 * @param before the limit in the older quarter, or null if the code had none
 * @param after the limit in the newer quarter, or null if the code has none any more
 */
public record MueChange(int hcpcs, MueEdit before, MueEdit after) {

    public enum Kind {
        ADDED,
        DELETED,
        VALUE,
        MAI,
        VALUE_AND_MAI
    }

    public Kind kind() {
        if (before == null) {
            return Kind.ADDED;
        }
        if (after == null) {
            return Kind.DELETED;
        }
        if (before.mai() == after.mai()) {
            return Kind.VALUE;
        }
        return before.value() == after.value() ? Kind.MAI : Kind.VALUE_AND_MAI;
    }

    public String ruleId() {
        return "MUE:" + Hcpcs.decode(hcpcs);
    }
}
