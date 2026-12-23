package htre.rules;

import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.LineResult;
import htre.model.Modifiers;
import java.util.List;
import java.util.Set;

/** A rule turned into plain comparisons on packed values, for the claim stream. Immutable. */
public final class CompiledRule {

    private final Rule rule;
    private final String ruleId;
    private final CodeSet codes;
    private final CodeSet withCodes;
    private final long minUnits;
    private final long maxUnits;
    private final int[] modifiersAny;
    private final int[] modifiersNone;
    private final ClaimType claimType;
    private final long firstDay;
    private final long lastDay;

    public CompiledRule(Rule rule, int version) {
        Conditions when = rule.when();
        this.rule = rule;
        this.ruleId = "CUSTOM:" + rule.id() + "@v" + version;
        this.codes = when.codes();
        this.withCodes = when.withCodes();
        this.minUnits = when.minUnits();
        this.maxUnits = when.maxUnits();
        this.modifiersAny = pack(when.modifiersAny());
        this.modifiersNone = pack(when.modifiersNone());
        this.claimType = when.claimType();
        this.firstDay = when.firstDay().toEpochDay();
        this.lastDay = when.lastDay().toEpochDay();
    }

    private static int[] pack(Set<String> modifiers) {
        return modifiers.stream().mapToInt(Modifiers::packOne).toArray();
    }

    public Rule rule() {
        return rule;
    }

    /** Such as {@code CUSTOM:R-101@v2}. */
    public String ruleId() {
        return ruleId;
    }

    /** @param group all lines with the same claim, provider and date of service, including this one */
    public boolean matches(LineResult result, List<LineResult> group) {
        ClaimLine line = result.line();
        return (codes == null || codes.contains(line.hcpcs()))
                && line.units() >= minUnits && line.units() <= maxUnits
                && line.dosDay() >= firstDay && line.dosDay() <= lastDay
                && (claimType == null || claimType == result.claim().type())
                && (modifiersAny.length == 0 || hasAny(line.modifiers(), modifiersAny))
                && !hasAny(line.modifiers(), modifiersNone)
                && (withCodes == null || hasCompanion(result, group));
    }

    private static boolean hasAny(long modifiers, int[] wanted) {
        for (int i = 0; modifiers != 0 && i < Modifiers.MAX; i++) {
            int modifier = Modifiers.at(modifiers, i);
            for (int candidate : wanted) {
                if (modifier == candidate) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean hasCompanion(LineResult result, List<LineResult> group) {
        for (LineResult other : group) {
            if (other != result && withCodes.contains(other.line().hcpcs())) {
                return true;
            }
        }
        return false;
    }
}
