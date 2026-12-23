package htre.rules.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.config.OllamaSettings;
import htre.rules.Rule;
import htre.rules.RuleFormatException;
import htre.rules.RuleJson;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.ConnectException;
import java.net.http.HttpTimeoutException;
import java.util.List;

/**
 * Turns a plain-language request into a draft rule. A local language model does it if there is one, otherwise fixed
 * phrases. Either way the result is only a draft: a person has to look at it and publish it.
 */
public final class RuleDrafter {

    public enum Source {
        OLLAMA,
        TEMPLATE
    }

    /** @param note why the language model was not used, or null */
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

    private final OllamaClient ollama;

    public RuleDrafter(OllamaSettings settings) {
        this.ollama = new OllamaClient(settings);
    }

    /**
     * @param id the ID for the new rule. The model never picks it
     * @throws RuleFormatException if neither way gives a valid rule
     */
    public Draft draft(String id, String text) throws RuleFormatException {
        String note;
        try {
            return new Draft(askModel(id, text), Source.OLLAMA, null);
        } catch (RuleFormatException e) {
            note = "the draft of the language model was rejected: " + e.getMessage();
        } catch (ConnectException e) {
            note = "Ollama is not running";
        } catch (HttpTimeoutException e) {
            note = "Ollama took too long";
        } catch (IOException e) {
            note = e.getMessage();
        }
        try {
            return new Draft(TemplateDrafter.draft(id, text), Source.TEMPLATE, note);
        } catch (RuleFormatException e) {
            throw new RuleFormatException(List.of(note, "the fixed phrases did not fit either: " + e.getMessage()));
        }
    }

    private Rule askModel(String id, String text) throws IOException, RuleFormatException {
        JsonNode answer = ollama.generate(SYSTEM, "Request: " + text, SCHEMA);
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
