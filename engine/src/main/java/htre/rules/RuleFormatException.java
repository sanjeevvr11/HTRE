package htre.rules;

import java.util.List;

/** A rule that does not follow the format in docs/RULES.md. Lists every problem, not only the first. */
public final class RuleFormatException extends Exception {

    private static final long serialVersionUID = 1L;

    private final transient List<String> problems;

    public RuleFormatException(List<String> problems) {
        super(String.join("; ", problems));
        this.problems = List.copyOf(problems);
    }

    public List<String> problems() {
        return problems;
    }
}
