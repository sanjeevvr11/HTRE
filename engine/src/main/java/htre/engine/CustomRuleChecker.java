package htre.engine;

import htre.model.Edit;
import htre.model.EditType;
import htre.model.LineResult;
import htre.rules.CompiledRule;
import java.util.List;

/** Applies the active custom rules. Every rule that matches a line fires, in the order of the rule IDs. */
final class CustomRuleChecker {

    /** @param group lines with the same beneficiary, provider and date of service */
    void check(List<LineResult> group, List<CompiledRule> rules) {
        for (CompiledRule rule : rules) {
            for (LineResult result : group) {
                if (rule.matches(result, group)) {
                    String detail = rule.rule().action() + ": " + rule.rule().message();
                    result.fire(new Edit(EditType.CUSTOM, rule.ruleId(), null, detail, null));
                }
            }
        }
    }
}
