package htre.rules;

import htre.model.ClaimType;
import java.time.LocalDate;
import java.util.Set;

/**
 * What a claim line must look like for a rule to hit it. All given conditions must hold. A null or empty one is not
 * checked.
 *
 * @param codes the code of the line
 * @param withCodes another line with the same claim, provider and date of service must have one of these codes
 * @param unitsGt more than this many units on the line
 * @param unitsLt fewer than this many units on the line
 * @param modifiersAny the line has at least one of these
 * @param modifiersNone the line has none of these
 * @param from first date of service, included
 * @param to last date of service, included
 */
public record Conditions(CodeSet codes, CodeSet withCodes, Integer unitsGt, Integer unitsLt, Set<String> modifiersAny,
        Set<String> modifiersNone, ClaimType claimType, LocalDate from, LocalDate to) {

    public Conditions {
        modifiersAny = Set.copyOf(modifiersAny);
        modifiersNone = Set.copyOf(modifiersNone);
    }

    boolean isEmpty() {
        return codes == null && withCodes == null && unitsGt == null && unitsLt == null && modifiersAny.isEmpty()
                && modifiersNone.isEmpty() && claimType == null && from == null && to == null;
    }

    /** The fewest units a line needs. Long, because one more than the largest int must not overflow. */
    long minUnits() {
        return unitsGt == null ? 1 : unitsGt + 1L;
    }

    long maxUnits() {
        return unitsLt == null ? Integer.MAX_VALUE : unitsLt - 1L;
    }

    LocalDate firstDay() {
        return from == null ? LocalDate.MIN : from;
    }

    LocalDate lastDay() {
        return to == null ? LocalDate.MAX : to;
    }
}
