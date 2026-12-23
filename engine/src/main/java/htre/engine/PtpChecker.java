package htre.engine;

import htre.model.ClaimLine;
import htre.model.Edit;
import htre.model.EditType;
import htre.model.Hcpcs;
import htre.model.LineResult;
import htre.model.TraceEntry;
import htre.tables.PtpTable;
import java.util.List;

/** Finds code pairs that should not be billed together. The column 2 line is the one flagged. */
final class PtpChecker {

    private final ModifierRules modifierRules;
    private final boolean deletionDateInclusive;

    PtpChecker(ModifierRules modifierRules, boolean deletionDateInclusive) {
        this.modifierRules = modifierRules;
        this.deletionDateInclusive = deletionDateInclusive;
    }

    /** @param group lines with the same beneficiary, provider and date of service */
    void check(List<LineResult> group, PtpTable table) {
        for (LineResult column2 : group) {
            for (int i = 0; i < group.size(); i++) {
                int code1 = group.get(i).line().hcpcs();
                if (code1 == column2.line().hcpcs() || CodeGroups.occursBefore(group, i)) {
                    continue;
                }
                int row = table.find(code1, column2.line().hcpcs(), column2.line().dosDay(), deletionDateInclusive);
                if (row != PtpTable.NOT_FOUND) {
                    apply(group, i, column2, table, row);
                }
            }
        }
    }

    /**
     * Compares the column 2 line with every line of the column 1 code. One pair without a bypass is enough to fire
     * (A-10), and the rule fires at most once per line.
     *
     * @param first the first line that has the column 1 code
     */
    private void apply(List<LineResult> group, int first, LineResult column2, PtpTable table, int row) {
        int code1 = group.get(first).line().hcpcs();
        int indicator = table.modifierIndicator(row);
        long bypassing = 0;
        for (int i = first; i < group.size(); i++) {
            ClaimLine column1 = group.get(i).line();
            if (column1.hcpcs() != code1) {
                continue;
            }
            long mask = indicator == 0 ? 0 : modifierRules.bypassing(column1, column2.line());
            if (mask == 0) {
                fire(column1, column2, table, row);
                return;
            }
            bypassing |= mask;
        }
        column2.bypass();
        if (column2.tracing()) {
            column2.trace(ruleId(table, row), table.version(), TraceEntry.Outcome.BYPASSED,
                    "modifier indicator 1, bypassed by " + modifierRules.names(bypassing));
        }
    }

    private static void fire(ClaimLine column1, LineResult column2, PtpTable table, int row) {
        String modifiers = table.modifierIndicator(row) == 0
                ? "modifier indicator 0, never bypassed"
                : "modifier indicator 1, no modifier that bypasses it";
        String detail = "not payable with " + Hcpcs.decode(column1.hcpcs()) + " on line " + column1.lineNo() + "; "
                + modifiers + "; " + table.rationale(row);
        column2.fire(new Edit(EditType.PTP, ruleId(table, row), table.version(), detail, null));
    }

    private static String ruleId(PtpTable table, int row) {
        long pair = table.pair(row);
        return "PTP:" + Hcpcs.decode(Hcpcs.column1(pair)) + ":" + Hcpcs.decode(Hcpcs.column2(pair));
    }
}
