package htre.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.Edit;
import htre.model.Hcpcs;
import htre.model.LineResult;
import htre.model.Modifiers;
import htre.model.TraceEntry;
import htre.rules.ImpactSimulator;
import htre.rules.RuleAnalyzer;
import htre.rules.RuleJson;
import htre.rules.RuleStore;
import java.time.LocalDate;
import java.util.List;

/** Turns results into JSON for the web page. */
final class Json {

    static final ObjectMapper MAPPER = new ObjectMapper();

    private Json() {
    }

    static ObjectNode object() {
        return MAPPER.createObjectNode();
    }

    static ArrayNode array(List<? extends JsonNode> nodes) {
        return MAPPER.createArrayNode().addAll(nodes);
    }

    static ArrayNode texts(List<?> values) {
        ArrayNode array = MAPPER.createArrayNode();
        values.forEach(value -> array.add(value.toString()));
        return array;
    }

    static ObjectNode line(ClaimLine line) {
        return object().put("line_no", line.lineNo()).put("provider_id", line.providerId())
                .put("dos", LocalDate.ofEpochDay(line.dosDay()).toString()).put("hcpcs", Hcpcs.decode(line.hcpcs()))
                .put("modifiers", Modifiers.format(line.modifiers())).put("units", line.units())
                .put("paid", line.paidCents() / 100.0);
    }

    static ObjectNode claim(Claim claim) {
        ObjectNode json = object().put("claim_id", claim.id()).put("claim_type", claim.type().name())
                .put("bene_id", claim.beneId());
        json.set("lines", array(claim.lines().stream().map(Json::line).toList()));
        return json;
    }

    /** The claim with the result, edits and trace of every line. */
    static ObjectNode results(Claim claim, List<LineResult> results) {
        ObjectNode json = claim(claim);
        json.set("lines", array(results.stream().map(Json::result).toList()));
        return json;
    }

    static ObjectNode result(LineResult result) {
        ObjectNode json = line(result.line()).put("result", result.status().name());
        ArrayNode edits = json.putArray("edits");
        for (Edit edit : result.edits()) {
            edits.addObject().put("edit_type", edit.type().name()).put("rule_id", edit.ruleId())
                    .put("table_version", edit.version() == null ? null : edit.version().toString())
                    .put("detail", edit.detail()).put("group_id", edit.groupId());
        }
        ArrayNode trace = json.putArray("trace");
        for (TraceEntry entry : result.trace()) {
            trace.addObject().put("rule_id", entry.ruleId())
                    .put("table_version", entry.version() == null ? null : entry.version().toString())
                    .put("outcome", entry.outcome().name()).put("reason", entry.reason());
        }
        return json;
    }

    static ObjectNode history(RuleStore.History rule) {
        ObjectNode json = object().put("id", rule.id());
        json.put("active", rule.active() == null ? null : rule.active().number());
        json.set("versions", array(rule.versions().stream().map(Json::version).toList()));
        json.set("events", array(rule.events().stream().map(e -> object().put("at", e.at().toString())
                .put("change", e.change().name()).put("version", e.version())).toList()));
        return json;
    }

    static ObjectNode version(RuleStore.Version version) {
        ObjectNode json = object().put("version", version.number()).put("status", version.status().name())
                .put("saved_at", version.savedAt().toString()).put("text", version.text());
        json.set("rule", RuleJson.write(version.rule()));
        return json;
    }

    static ObjectNode finding(RuleAnalyzer.Finding finding) {
        ObjectNode json = object().put("kind", finding.kind().name()).put("rule_id", finding.ruleId())
                .put("other_id", finding.otherId()).put("explanation", finding.explanation());
        json.set("witness", finding.witness() == null ? null : claim(finding.witness()));
        return json;
    }

    static ObjectNode impact(ImpactSimulator.Impact impact) {
        ObjectNode json = object().put("claims", impact.claims()).put("lines", impact.lines())
                .put("claims_hit", impact.claimsHit()).put("lines_hit", impact.linesHit())
                .put("paid", impact.paidCents() / 100.0);
        json.set("examples", array(impact.examples().stream().map(e -> line(e.line())
                .put("claim_id", e.claim().id()).put("claim_type", e.claim().type().name())).toList()));
        return json;
    }
}
