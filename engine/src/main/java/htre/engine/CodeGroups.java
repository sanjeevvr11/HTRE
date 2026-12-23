package htre.engine;

import htre.model.LineResult;
import java.util.List;

/** Helps the checkers handle a code once when several lines have it. */
final class CodeGroups {

    private CodeGroups() {
    }

    /** Whether a line before this one has the same code. Groups are small, so a scan beats a set. */
    static boolean occursBefore(List<LineResult> group, int index) {
        int code = group.get(index).line().hcpcs();
        for (int i = 0; i < index; i++) {
            if (group.get(i).line().hcpcs() == code) {
                return true;
            }
        }
        return false;
    }
}
