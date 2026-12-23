package htre.rules.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.config.GeminiSettings;
import htre.config.OllamaSettings;
import htre.rules.Rule;
import htre.rules.RuleFormatException;
import htre.rules.RuleJson;
import htre.rules.draft.LanguageModel.ModelException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Turns a plain-language request into a draft rule. It asks Gemini if a key is set, then a local Ollama model, and
 * uses fixed phrases if neither gives a valid rule. In every case the result is only a draft: a person has to look at it and publish it.
 */
public final class RuleDrafter {

    /** Who wrote a draft, in the order in which they are tried. */
    public enum Source {
        GEMINI,
        OLLAMA,
        TEMPLATE
    }

    /** @param note why the sources before this one were not used, or null for the first one */
    public record Draft(Rule rule, Source source, String note) {
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final JsonNode SCHEMA = schema();
    private static final String SYSTEM = """
            You turn one request about medical claim lines into one JSON rule. Use only what the request says and leave
            out every condition it does not mention.
            Fields of "when":
            - hcpcs_in: the codes of the line to flag or deny. A code has 5 characters. A range is "99202-99215".
            - with_hcpcs_in: codes that must be on another line of the same claim and day.
            - units_gt: more than this many units. "above 4 units" is 4, "at least 5 units" is 4.
            - units_lt: fewer than this many units. "at most 3 units" is 4.
            - modifiers_any: the line has at least one of these 2-character modifiers.
            - modifiers_none: the line has none of these modifiers. "unless modifier 59" is ["59"].
            - claim_type: PRA for practitioners, OPH for outpatient hospitals.
            - dos_from, dos_to: first and last date of service, like 2026-04-01.
            action is FLAG or DENY. message is one short sentence for the reviewer.
            Example request: deny 97140 with 97530 unless modifier 59 from April 1, 2026
            Example answer: {"when":{"hcpcs_in":["97140"],"with_hcpcs_in":["97530"],"modifiers_none":["59"],\
            "dos_from":"2026-04-01"},"action":"DENY","message":"97140 with 97530 on the same day needs modifier 59"}
            """;

    private final Map<Source, LanguageModel> models = new EnumMap<>(Source.class);

    public RuleDrafter(GeminiSettings gemini, OllamaSettings ollama) {
        models.put(Source.GEMINI, new GeminiClient(gemini));
        models.put(Source.OLLAMA, new OllamaClient(ollama));
    }

    /**
     * @param id the ID for the new rule. A model never picks it
     * @throws RuleFormatException if no source gives a valid rule
     */
    public Draft draft(String id, String text) throws RuleFormatException {
        List<String> reasons = new ArrayList<>();
        for (Map.Entry<Source, LanguageModel> model : models.entrySet()) {
            try {
                return new Draft(ask(model.getValue(), id, text), model.getKey(), note(reasons));
            } catch (RuleFormatException e) {
                String name = model.getKey() == Source.GEMINI ? "Gemini" : "Ollama";
                reasons.add("the draft from " + name + " was rejected (" + e.getMessage() + ")");
            } catch (ModelException e) {
                reasons.add(e.getMessage());
            }
        }
        try {
            return new Draft(TemplateDrafter.draft(id, text), Source.TEMPLATE, note(reasons));
        } catch (RuleFormatException e) {
            reasons.add("the fixed phrases did not fit either: " + e.getMessage());
            throw new RuleFormatException(reasons);
        }
    }

    private static String note(List<String> reasons) {
        return reasons.isEmpty() ? null : String.join(", and ", reasons);
    }

    private static Rule ask(LanguageModel model, String id, String text) throws ModelException, RuleFormatException {
        JsonNode answer = model.generate(SYSTEM, "Request: " + text, SCHEMA);
        if (answer instanceof ObjectNode rule) {
            rule.put("id", id);
        }
        Rule rule = RuleJson.parse(answer);
        List<String> differences = RuleTexts.differences(rule, text);
        if (!differences.isEmpty()) {
            throw new RuleFormatException(differences);
        }
        return rule;
    }

    private static JsonNode schema() {
        try (InputStream in = RuleDrafter.class.getResourceAsStream("/htre/rule-schema.json")) {
            return JSON.readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
