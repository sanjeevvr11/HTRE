package htre.model;

/** Decides which CMS tables a claim uses. The two sets are never mixed. */
public enum ClaimType {
    /** Practitioner claims. */
    PRA,
    /** Outpatient hospital claims. */
    OPH
}
