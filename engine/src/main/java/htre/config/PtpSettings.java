package htre.config;

/**
 * The {@code ptp} section of config/engine.yaml.
 *
 * @param column2Only whether only the column 2 code can carry a bypassing modifier (A-04)
 * @param deletionDateInclusive whether an edit still applies on its deletion date (A-02)
 * @param sameAnatomicModifierBlocksBypass whether the same anatomic modifier on both codes counts for nothing (A-07)
 * @param ignoreDistinctServiceOnEm whether 59 and X{EPSU} count for nothing on E&M codes and 77427 (A-08)
 */
public record PtpSettings(boolean column2Only, boolean deletionDateInclusive, boolean sameAnatomicModifierBlocksBypass,
        boolean ignoreDistinctServiceOnEm) {

    public static final PtpSettings DEFAULT = new PtpSettings(false, true, true, true);
}
