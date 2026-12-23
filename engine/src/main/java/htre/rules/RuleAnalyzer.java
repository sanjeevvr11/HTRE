package htre.rules;

import htre.model.Claim;
import java.util.ArrayList;
import java.util.List;

/** Compares rules by their conditions and reports problems, each with a claim that shows it. */
public final class RuleAnalyzer {

    public enum Kind {
        /** No claim can ever trigger the rule. */
        UNREACHABLE,
        /** Both rules hit the same line and ask for different actions. */
        CONFLICT,
        /** Same conditions and same action. */
        DUPLICATE,
        /** The other rule already hits every line that this one hits, with the same action. */
        COVERED,
        /** Some lines are hit by both rules, with the same action. */
        OVERLAP
    }

    /**
     * @param ruleId the rule the finding is about
     * @param otherId the other rule, or null if only one is involved
     * @param witness the smallest claim that triggers both rules on line 1, or null for an unreachable rule
     */
    public record Finding(Kind kind, String ruleId, String otherId, String explanation, Claim witness) {
    }

    private RuleAnalyzer() {
    }

    /** Everything wrong with one rule, alone and next to the others. */
    public static List<Finding> check(Rule rule, List<Rule> others) {
        WitnessFinder.Search alone = WitnessFinder.find(rule);
        if (alone.witness() == null) {
            return List.of(new Finding(Kind.UNREACHABLE, rule.id(), null,
                    "no line can meet these conditions together: " + alone.clash(), null));
        }
        List<Finding> findings = new ArrayList<>();
        for (Rule other : others) {
            Finding finding = compare(rule, other);
            if (finding != null) {
                findings.add(finding);
            }
        }
        return findings;
    }

    /** Checks every rule, and every pair once. */
    public static List<Finding> checkAll(List<Rule> rules) {
        List<Finding> findings = new ArrayList<>();
        for (int i = 0; i < rules.size(); i++) {
            findings.addAll(check(rules.get(i), rules.subList(i + 1, rules.size())));
        }
        return findings;
    }

    /** @return null if no line can be hit by both */
    private static Finding compare(Rule rule, Rule other) {
        Claim witness = WitnessFinder.find(rule, other).witness();
        if (witness == null) {
            return null;
        }
        boolean covered = covers(other.when(), rule.when());
        boolean covering = covers(rule.when(), other.when());
        if (rule.action() != other.action()) {
            String extent = covered && covering ? "every line of both rules" : "some lines";
            return new Finding(Kind.CONFLICT, rule.id(), other.id(), "%s says %s and %s says %s for %s".formatted(
                    rule.id(), rule.action(), other.id(), other.action(), extent), witness);
        }
        if (covered && covering) {
            return new Finding(Kind.DUPLICATE, rule.id(), other.id(),
                    rule.id() + " and " + other.id() + " hit exactly the same lines", witness);
        }
        if (covered) {
            return covered(rule, other, witness);
        }
        if (covering) {
            return covered(other, rule, witness);
        }
        return new Finding(Kind.OVERLAP, rule.id(), other.id(),
                rule.id() + " and " + other.id() + " both hit some lines", witness);
    }

    private static Finding covered(Rule narrow, Rule wide, Claim witness) {
        return new Finding(Kind.COVERED, narrow.id(), wide.id(),
                wide.id() + " already hits every line that " + narrow.id() + " hits", witness);
    }

    /** Whether every line that meets the narrow conditions also meets the wide ones. */
    static boolean covers(Conditions wide, Conditions narrow) {
        return covers(wide.codes(), narrow.codes())
                && covers(wide.withCodes(), narrow.withCodes())
                && wide.minUnits() <= narrow.minUnits() && wide.maxUnits() >= narrow.maxUnits()
                && (wide.modifiersAny().isEmpty() || !neededModifiers(narrow).isEmpty()
                        && wide.modifiersAny().containsAll(neededModifiers(narrow)))
                && narrow.modifiersNone().containsAll(wide.modifiersNone())
                && (wide.claimType() == null || wide.claimType() == narrow.claimType())
                && !wide.firstDay().isAfter(narrow.firstDay()) && !wide.lastDay().isBefore(narrow.lastDay());
    }

    private static boolean covers(CodeSet wide, CodeSet narrow) {
        return wide == null || narrow != null && wide.containsAll(narrow);
    }

    /** modifiers_any without those that modifiers_none rules out anyway. */
    private static List<String> neededModifiers(Conditions when) {
        return when.modifiersAny().stream().filter(m -> !when.modifiersNone().contains(m)).toList();
    }
}
