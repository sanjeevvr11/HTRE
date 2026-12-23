package htre.model;

/**
 * One line of a claim.
 *
 * @param dosDay date of service as an epoch day
 * @param hcpcs code packed by {@link Hcpcs}
 * @param modifiers packed by {@link Modifiers}
 */
public record ClaimLine(int lineNo, String providerId, int dosDay, int hcpcs, long modifiers, int units,
        long paidCents) {
}
