package htre.engine;

import htre.model.ClaimLine;
import htre.model.Edit;
import htre.model.EditType;
import htre.model.Hcpcs;
import htre.model.LineResult;
import htre.model.Mai;
import htre.model.TableVersion;
import htre.model.TraceEntry;
import htre.tables.MueEdit;
import htre.tables.MueTable;
import java.time.LocalDate;
import java.util.List;

/** Compares units with the MUE value, per line (MAI 1) or per date of service (MAI 2 and 3). */
final class MueChecker {

    /** @param group lines with the same beneficiary, provider and date of service */
    void check(List<LineResult> group, MueTable table) {
        for (int i = 0; i < group.size(); i++) {
            LineResult result = group.get(i);
            MueEdit limit = table.find(result.line().hcpcs());
            if (limit == null) {
                continue;
            }
            if (limit.mai() == Mai.LINE) {
                int units = result.line().units();
                report(result, limit, table.version(), units > limit.value(), units + " units on the line", null);
            } else if (!CodeGroups.occursBefore(group, i)) {
                checkDateOfService(group, i, limit, table.version());
            }
        }
    }

    /** Adds up every line of the code. If the sum is over the value, all of them are flagged. */
    private static void checkDateOfService(List<LineResult> group, int first, MueEdit limit, TableVersion version) {
        int code = group.get(first).line().hcpcs();
        long units = 0;
        int lines = 0;
        for (int i = first; i < group.size(); i++) {
            if (group.get(i).line().hcpcs() == code) {
                units += group.get(i).line().units();
                lines++;
            }
        }
        boolean over = units > limit.value();
        if (!over && !group.get(first).tracing()) {
            return;
        }
        String counted = units + " units on the date of service, over " + lines + (lines == 1 ? " line" : " lines");
        String groupId = over ? groupId(group.get(first)) : null;
        for (int i = first; i < group.size(); i++) {
            if (group.get(i).line().hcpcs() == code) {
                report(group.get(i), limit, version, over, counted, groupId);
            }
        }
    }

    private static void report(LineResult result, MueEdit limit, TableVersion version, boolean over, String counted,
            String groupId) {
        if (!over && !result.tracing()) {
            return;
        }
        String ruleId = "MUE:" + Hcpcs.decode(result.line().hcpcs());
        String detail = counted + (over ? ", more than" : ", within") + " the MUE value of " + limit.value() + "; MAI "
                + limit.mai().code() + "; " + limit.rationale();
        if (over) {
            result.fire(new Edit(EditType.MUE, ruleId, version, detail, groupId));
        } else {
            result.trace(ruleId, version, TraceEntry.Outcome.WITHIN_LIMIT, detail);
        }
    }

    private static String groupId(LineResult result) {
        ClaimLine line = result.line();
        return result.claim().id() + ":" + line.providerId() + ":" + LocalDate.ofEpochDay(line.dosDay()) + ":"
                + Hcpcs.decode(line.hcpcs());
    }
}
