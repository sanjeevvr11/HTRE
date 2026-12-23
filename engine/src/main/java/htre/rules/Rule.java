package htre.rules;

/** A custom rule. Its versions are kept by {@link RuleStore}, not here. */
public record Rule(String id, Conditions when, Action action, String message) {

    public enum Action {
        /** The line needs a look. */
        FLAG,
        /** The line should not be paid. */
        DENY
    }
}
