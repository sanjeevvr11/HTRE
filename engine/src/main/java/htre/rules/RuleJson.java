package htre.rules;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.model.ClaimType;
import htre.model.Modifiers;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Reads and writes rules as JSON. Reading is strict: an unknown or misspelled field is an error, never ignored. */
public final class RuleJson {

    static final Set<String> RULE_FIELDS = Set.of("id", "when", "action", "message");
    static final Set<String> CONDITION_FIELDS = Set.of("hcpcs_in", "with_hcpcs_in", "units_gt", "units_lt",
            "modifiers_any", "modifiers_none", "claim_type", "dos_from", "dos_to");
    private static final Pattern ID = Pattern.compile("[A-Za-z][A-Za-z0-9-]{0,31}");
    private static final int MAX_MESSAGE = 500;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<String> problems = new ArrayList<>();

    private RuleJson() {
    }

    public static Rule parse(String text) throws RuleFormatException {
        try {
            return parse(JSON.readTree(text));
        } catch (JsonProcessingException e) {
            throw new RuleFormatException(List.of("not valid JSON: " + e.getOriginalMessage()));
        }
    }

    public static Rule parse(JsonNode json) throws RuleFormatException {
        return new RuleJson().rule(json);
    }

    private Rule rule(JsonNode json) throws RuleFormatException {
        if (json == null || !json.isObject()) {
            throw new RuleFormatException(List.of("a rule must be a JSON object"));
        }
        checkFields(json, RULE_FIELDS, "");
        String id = text(json, "id");
        if (id != null && !ID.matcher(id).matches()) {
            problems.add("id must start with a letter and have up to 32 letters, digits or hyphens");
        }
        String message = text(json, "message");
        if (message != null && (message.isBlank() || message.length() > MAX_MESSAGE)) {
            problems.add("message must have 1 to " + MAX_MESSAGE + " characters");
        }
        Rule.Action action = choice(json, "action", Rule.Action.values());
        for (String field : List.of("id", "action", "message", "when")) {
            if (!json.hasNonNull(field)) {
                problems.add(field + " is missing");
            }
        }
        Conditions when = json.hasNonNull("when") ? conditions(json.get("when")) : null;
        if (!problems.isEmpty()) {
            throw new RuleFormatException(problems);
        }
        return new Rule(id, when, action, message.strip());
    }

    private Conditions conditions(JsonNode json) {
        if (!json.isObject()) {
            problems.add("when must be an object");
            return null;
        }
        checkFields(json, CONDITION_FIELDS, "when.");
        Conditions conditions = new Conditions(codes(json, "hcpcs_in"), codes(json, "with_hcpcs_in"),
                number(json, "units_gt", 0), number(json, "units_lt", 1), modifiers(json, "modifiers_any"),
                modifiers(json, "modifiers_none"), choice(json, "claim_type", ClaimType.values()),
                date(json, "dos_from"), date(json, "dos_to"));
        if (problems.isEmpty() && conditions.isEmpty()) {
            problems.add("when needs at least one condition");
        }
        return conditions;
    }

    private void checkFields(JsonNode json, Set<String> known, String prefix) {
        for (Iterator<String> names = json.fieldNames(); names.hasNext(); ) {
            String name = names.next();
            if (!known.contains(name)) {
                problems.add("unknown field " + prefix + name);
            }
        }
    }

    private String text(JsonNode json, String field) {
        JsonNode value = json.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            problems.add(field + " must be text");
            return null;
        }
        return value.textValue();
    }

    private <E extends Enum<E>> E choice(JsonNode json, String field, E[] choices) {
        String text = text(json, field);
        if (text == null) {
            return null;
        }
        for (E choice : choices) {
            if (choice.name().equals(text)) {
                return choice;
            }
        }
        problems.add(field + " must be one of " + Arrays.toString(choices) + ", not " + text);
        return null;
    }

    private Integer number(JsonNode json, String field, int smallest) {
        JsonNode value = json.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < smallest) {
            problems.add(field + " must be a whole number of " + smallest + " or more");
            return null;
        }
        return value.intValue();
    }

    private LocalDate date(JsonNode json, String field) {
        String text = text(json, field);
        if (text == null) {
            return null;
        }
        try {
            return LocalDate.parse(text);
        } catch (DateTimeException e) {
            problems.add(field + " must be a date like 2026-04-01, not " + text);
            return null;
        }
    }

    private List<String> texts(JsonNode json, String field) {
        JsonNode value = json.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        List<String> texts = new ArrayList<>();
        for (JsonNode item : value) {
            if (item.isTextual()) {
                texts.add(item.textValue());
            }
        }
        if (!value.isArray() || value.isEmpty() || texts.size() != value.size()) {
            problems.add(field + " must be a list of texts with at least one entry");
            return null;
        }
        return texts;
    }

    private CodeSet codes(JsonNode json, String field) {
        List<String> texts = texts(json, field);
        try {
            return texts == null ? null : CodeSet.parse(texts);
        } catch (IllegalArgumentException e) {
            problems.add(field + ": " + e.getMessage());
            return null;
        }
    }

    private Set<String> modifiers(JsonNode json, String field) {
        List<String> texts = texts(json, field);
        Set<String> modifiers = new LinkedHashSet<>();
        if (texts != null) {
            for (String text : texts) {
                try {
                    Modifiers.packOne(text);
                    modifiers.add(text.toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    problems.add(field + ": " + e.getMessage());
                }
            }
        }
        return modifiers;
    }

    public static ObjectNode write(Rule rule) {
        ObjectNode json = JSON.createObjectNode();
        json.put("id", rule.id());
        Conditions when = rule.when();
        ObjectNode conditions = json.putObject("when");
        if (when.codes() != null) {
            addAll(conditions.putArray("hcpcs_in"), when.codes().texts());
        }
        if (when.withCodes() != null) {
            addAll(conditions.putArray("with_hcpcs_in"), when.withCodes().texts());
        }
        if (when.unitsGt() != null) {
            conditions.put("units_gt", when.unitsGt());
        }
        if (when.unitsLt() != null) {
            conditions.put("units_lt", when.unitsLt());
        }
        if (!when.modifiersAny().isEmpty()) {
            addAll(conditions.putArray("modifiers_any"), when.modifiersAny().stream().sorted().toList());
        }
        if (!when.modifiersNone().isEmpty()) {
            addAll(conditions.putArray("modifiers_none"), when.modifiersNone().stream().sorted().toList());
        }
        if (when.claimType() != null) {
            conditions.put("claim_type", when.claimType().name());
        }
        if (when.from() != null) {
            conditions.put("dos_from", when.from().toString());
        }
        if (when.to() != null) {
            conditions.put("dos_to", when.to().toString());
        }
        json.put("action", rule.action().name());
        json.put("message", rule.message());
        return json;
    }

    private static void addAll(ArrayNode array, Collection<String> texts) {
        texts.forEach(array::add);
    }
}
