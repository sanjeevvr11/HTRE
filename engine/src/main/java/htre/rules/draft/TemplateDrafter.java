package htre.rules.draft;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.rules.Rule;
import htre.rules.RuleFormatException;
import htre.rules.RuleJson;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Drafts a rule from fixed phrases, without a language model. It takes the phrases it knows out of the text one by one,
 * and refuses the request if anything but filler words is left, so nothing is ever dropped silently.
 */
final class TemplateDrafter {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String CODE = "(?:" + RuleTexts.CODE + ")";
    private static final String CODES = "(" + CODE + "(?:\\s*(?:-|to|,|and|or|, and|, or)\\s*" + CODE + ")*)";
    private static final String MODIFIER = "\\b(?!(?:on|or|in|if|to|of|is|up|at|by|an|as|it)\\b)(?:\\d{2}|[A-Z]\\d|[A-Z]{2})\\b";
    private static final String MODIFIERS = "modifiers?\\s+(" + MODIFIER + "(?:\\s*(?:,|and|or|, or)\\s*" + MODIFIER
            + ")*)";
    private static final String DATE = "(\\d{4}-\\d{2}-\\d{2}|\\d{1,2} [A-Z]{3,9} \\d{4}|[A-Z]{3,9} \\d{1,2},? \\d{4})";
    private static final List<DateTimeFormatter> DATES = List.of(DateTimeFormatter.ISO_LOCAL_DATE, date("d MMM uuuu"),
            date("d MMMM uuuu"), date("MMM d uuuu"), date("MMMM d uuuu"));

    private static final Pattern ACTION = pattern("^(?:please )?(flag|deny)\\b");
    private static final Pattern EXCEPT_MODIFIER = pattern(
            "\\b(?:unless|except|without)(?: it has| there is)?(?: with)?(?: an?| the)? " + MODIFIERS);
    private static final Pattern WITH_MODIFIER = pattern("\\b(?:with|having|has)(?: an?| the)? " + MODIFIERS);
    private static final Pattern MORE_UNITS = pattern("\\b(?:with )?(?:above|over|more than|exceeding) (\\d{1,9})(?: units?)?\\b");
    private static final Pattern AT_LEAST = pattern("\\b(?:with )?at least (\\d{1,9})(?: units?)?\\b");
    private static final Pattern FEWER_UNITS = pattern(
            "\\b(?:with )?(?:below|under|less than|fewer than) (\\d{1,9})(?: units?)?\\b");
    private static final Pattern AT_MOST = pattern("\\b(?:with )?(?:at most|up to) (\\d{1,9})(?: units?)?\\b");
    private static final Pattern FROM = pattern("\\b(?:from|since|starting(?: on)?|on or after) " + DATE);
    private static final Pattern AFTER = pattern("\\bafter " + DATE);
    private static final Pattern TO = pattern("\\b(?:until|through|to|on or before) " + DATE);
    private static final Pattern BEFORE = pattern("\\bbefore " + DATE);
    private static final Pattern PRACTITIONER = pattern("\\b(?:practitioners?|physicians?|PRA)\\b");
    private static final Pattern HOSPITAL = pattern("\\b(?:outpatient hospitals?|outpatient|hospitals?|OPH)\\b");
    private static final Pattern WITH_CODES = pattern(
            "\\b(?:(?:billed |used )?(?:together )?with|alongside)(?: codes?)? " + CODES);
    private static final Pattern ALL_CODES = pattern("\\b" + CODES);
    private static final Pattern FILLER = pattern("\\b(?:codes?|claims?|lines?|units?|on|for|in|the|a|an|and|if|when|any|"
            + "is|are|billed|of|same day|only)\\b|[.,;:]");

    /** The text without the phrases that were understood. */
    private String rest;

    private TemplateDrafter(String text) {
        this.rest = text.strip().replaceAll("\\s+", " ");
    }

    /** @throws RuleFormatException if any part of the text is not understood */
    static Rule draft(String id, String text) throws RuleFormatException {
        return new TemplateDrafter(text).parse(id, text);
    }

    private Rule parse(String id, String text) throws RuleFormatException {
        ObjectNode json = JSON.createObjectNode();
        json.put("id", id);
        ObjectNode when = json.putObject("when");
        String action = take(ACTION);
        if (action == null) {
            throw new RuleFormatException(List.of("a request must start with 'flag' or 'deny'"));
        }
        json.put("action", action.toUpperCase(Locale.ROOT));
        json.put("message", text.strip());

        putModifiers(when, "modifiers_none", take(EXCEPT_MODIFIER));
        putModifiers(when, "modifiers_any", take(WITH_MODIFIER));
        putNumber(when, "units_gt", take(MORE_UNITS), 0);
        putNumber(when, "units_gt", take(AT_LEAST), -1);
        putNumber(when, "units_lt", take(FEWER_UNITS), 0);
        putNumber(when, "units_lt", take(AT_MOST), 1);
        putDate(when, "dos_from", take(FROM), 0);
        putDate(when, "dos_from", take(AFTER), 1);
        putDate(when, "dos_to", take(TO), 0);
        putDate(when, "dos_to", take(BEFORE), -1);
        if (take(PRACTITIONER) != null) {
            when.put("claim_type", "PRA");
        }
        if (take(HOSPITAL) != null) {
            if (when.has("claim_type")) {
                throw new RuleFormatException(List.of("the request names both claim types"));
            }
            when.put("claim_type", "OPH");
        }
        putCodes(when, "with_hcpcs_in", take(WITH_CODES));
        putCodes(when, "hcpcs_in", take(ALL_CODES));

        String unknown = FILLER.matcher(rest).replaceAll(" ").strip().replaceAll("\\s+", " ");
        if (!unknown.isEmpty()) {
            throw new RuleFormatException(List.of("could not understand: " + unknown));
        }
        return RuleJson.parse(json);
    }

    /** Removes the first match and returns its group, or the whole match if the pattern has no group. */
    private String take(Pattern pattern) {
        Matcher m = pattern.matcher(rest);
        if (!m.find()) {
            return null;
        }
        rest = rest.substring(0, m.start()) + " ; " + rest.substring(m.end());
        rest = rest.strip();
        return m.groupCount() == 0 ? m.group() : m.group(1);
    }

    private static void putModifiers(ObjectNode when, String field, String modifiers) {
        if (modifiers != null) {
            ArrayNode list = when.putArray(field);
            for (Matcher m = pattern(MODIFIER).matcher(modifiers); m.find(); ) {
                list.add(m.group().toUpperCase(Locale.ROOT));
            }
        }
    }

    private static void putCodes(ObjectNode when, String field, String codes) {
        if (codes != null) {
            ArrayNode list = when.putArray(field);
            for (String entry : codes.split("(?i)\\s*(?:,\\s*and|,\\s*or|,|\\band\\b|\\bor\\b)\\s*")) {
                list.add(entry.replaceAll("(?i)\\s*(?:-|\\bto\\b)\\s*", "-").toUpperCase(Locale.ROOT));
            }
        }
    }

    private static void putNumber(ObjectNode when, String field, String number, int shift) throws RuleFormatException {
        if (number != null) {
            putOnce(when, field);
            when.put(field, Integer.parseInt(number) + shift);
        }
    }

    private static void putDate(ObjectNode when, String field, String date, int shift) throws RuleFormatException {
        if (date != null) {
            putOnce(when, field);
            when.put(field, parseDate(date).plusDays(shift).toString());
        }
    }

    private static void putOnce(ObjectNode when, String field) throws RuleFormatException {
        if (when.has(field)) {
            throw new RuleFormatException(List.of("the request sets " + field + " twice"));
        }
    }

    private static LocalDate parseDate(String text) throws RuleFormatException {
        for (DateTimeFormatter format : DATES) {
            try {
                return LocalDate.parse(text.replace(",", ""), format);
            } catch (DateTimeException e) {
                // Try the next format.
            }
        }
        throw new RuleFormatException(List.of("not a date: " + text));
    }

    private static DateTimeFormatter date(String pattern) {
        return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern).toFormatter(Locale.ENGLISH)
                .withResolverStyle(ResolverStyle.STRICT);
    }

    private static Pattern pattern(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }
}
