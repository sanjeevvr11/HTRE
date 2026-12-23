package htre.release;

import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.Quarter;
import java.util.Arrays;
import java.util.List;

/** Moves a claim into another quarter, so that the same services can be checked with that quarter's tables. */
final class ClaimDates {

    private ClaimDates() {
    }

    /**
     * The earliest date of the claim becomes the first day of the quarter, the next one the second day, and so on.
     * Lines on the same day stay on the same day, and lines on different days stay apart, which is all the rules look at.
     */
    static Claim moveTo(Claim claim, Quarter quarter) {
        int firstDay = (int) quarter.firstDay().toEpochDay();
        int[] days = claim.lines().stream().mapToInt(ClaimLine::dosDay).distinct().sorted().toArray();
        if (firstDay + days.length - 1 > quarter.lastDay().toEpochDay()) {
            throw new IllegalArgumentException("claim " + claim.id() + " has more dates than a quarter has days");
        }
        List<ClaimLine> lines = claim.lines().stream().map(line -> new ClaimLine(line.lineNo(), line.providerId(),
                firstDay + Arrays.binarySearch(days, line.dosDay()), line.hcpcs(), line.modifiers(),
                line.units(), line.paidCents())).toList();
        return new Claim(claim.id(), claim.beneId(), claim.type(), lines);
    }
}
