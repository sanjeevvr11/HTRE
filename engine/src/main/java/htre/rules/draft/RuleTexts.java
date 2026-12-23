package htre.rules.draft;

import htre.rules.CodeSet;
import htre.rules.Rule;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What can be read from a plain-language request without understanding it. */
final class RuleTexts {

    /** Four digits or more in a row cannot be a word. Ends of a range are found one by one. */
    static final String CODE = "[A-Z]\\d{4}|\\d{4}[A-Z]|\\d{5}";
    private static final Pattern CODES = Pattern.compile("(?i)\\b(?:" + CODE + ")\\b");

    private RuleTexts() {
    }

    static Set<String> codesIn(String text) {
        Set<String> codes = new TreeSet<>();
        for (Matcher m = CODES.matcher(text); m.find(); ) {
            codes.add(m.group().toUpperCase(Locale.ROOT));
        }
        return codes;
    }

    /**
     * Compares a drafted rule with the request, because a language model can drop or invent things.
     *
     * @return what is wrong, empty if nothing was found
     */
    static List<String> differences(Rule rule, String text) {
        List<String> problems = new ArrayList<>();
        Set<String> asked = codesIn(text);
        Set<String> drafted = new TreeSet<>();
        addCodes(drafted, rule.when().codes());
        addCodes(drafted, rule.when().withCodes());
        if (!asked.equals(drafted)) {
            problems.add("the request names the codes " + asked + ", the draft has " + drafted);
        }
        Set<String> modifiers = new TreeSet<>(rule.when().modifiersAny());
        modifiers.addAll(rule.when().modifiersNone());
        for (String modifier : modifiers) {
            if (!Pattern.compile("(?i)\\b" + Pattern.quote(modifier) + "\\b").matcher(text).find()) {
                problems.add("the request does not name modifier " + modifier);
            }
        }
        checkNumber(problems, text, "units_gt", rule.when().unitsGt(), 1);
        checkNumber(problems, text, "units_lt", rule.when().unitsLt(), -1);
        checkYear(problems, text, "dos_from", rule.when().from());
        checkYear(problems, text, "dos_to", rule.when().to());
        return problems;
    }

    private static void addCodes(Set<String> all, CodeSet codes) {
        if (codes != null) {
            codes.texts().forEach(entry -> all.addAll(List.of(entry.split("-"))));
        }
    }

    /** "at least 5" is units_gt 4, so the number next to the limit is fine too. */
    private static void checkNumber(List<String> problems, String text, String field, Integer limit, int step) {
        if (limit != null && !hasNumber(text, limit) && !hasNumber(text, limit + (long) step)) {
            problems.add("the request does not name the number in " + field + ", " + limit);
        }
    }

    private static void checkYear(List<String> problems, String text, String field, LocalDate date) {
        if (date != null && !hasNumber(text, date.getYear())) {
            problems.add("the request does not name the year in " + field + ", " + date);
        }
    }

    private static boolean hasNumber(String text, long number) {
        return Pattern.compile("(?<!\\d)" + number + "(?!\\d)").matcher(text).find();
    }
}
