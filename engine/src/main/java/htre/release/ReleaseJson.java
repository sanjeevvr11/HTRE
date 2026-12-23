package htre.release;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.model.Hcpcs;
import htre.model.Modifiers;
import htre.tables.MueEdit;
import java.util.List;

/** Release reports as JSON, for {@code htre diff --out} and the web page. */
public final class ReleaseJson {

    private static final ObjectMapper JSON = new ObjectMapper();

    private ReleaseJson() {
    }

    /** @param comparisons how the changes compare with the CMS lists, empty if there are none */
    public static ObjectNode write(QuarterDiff diff, List<CmsChangeLists.Comparison> comparisons) {
        ObjectNode json = JSON.createObjectNode();
        json.put("claim_type", diff.claimType().name()).put("from", diff.from().toString());
        json.put("to", diff.to().toString());
        ObjectNode counts = json.putObject("counts");
        for (PtpChange.Kind kind : PtpChange.Kind.values()) {
            counts.put("PTP_" + kind, diff.count(kind));
        }
        counts.put("PTP_SWAPPED", diff.swapped());
        for (MueChange.Kind kind : MueChange.Kind.values()) {
            counts.put("MUE_" + kind, diff.count(kind));
        }
        ArrayNode cms = json.putArray("cms_lists");
        for (CmsChangeLists.Comparison c : comparisons) {
            cms.addObject().put("list", c.list()).put("ours", c.ours()).put("cms", c.cms())
                    .put("only_ours", c.onlyOurs()).put("only_cms", c.onlyCms());
        }
        ArrayNode changes = json.putArray("changes");
        for (PtpChange c : diff.ptp()) {
            ObjectNode change = changes.addObject().put("rule_id", c.ruleId()).put("kind", "PTP_" + c.kind());
            change.set("before", c.before() == null ? null : JSON.createObjectNode().put("indicator", c.before()));
            change.set("after", c.after() == null ? null : JSON.createObjectNode().put("indicator", c.after()));
        }
        for (MueChange c : diff.mue()) {
            ObjectNode change = changes.addObject().put("rule_id", c.ruleId()).put("kind", "MUE_" + c.kind());
            change.set("before", limit(c.before()));
            change.set("after", limit(c.after()));
        }
        return json;
    }

    private static ObjectNode limit(MueEdit edit) {
        return edit == null ? null
                : JSON.createObjectNode().put("value", edit.value()).put("mai", edit.mai().code());
    }

    public static ObjectNode write(Replay.Impact impact) {
        ObjectNode json = JSON.createObjectNode();
        json.put("claims", impact.claims()).put("lines", impact.lines()).put("claims_changed", impact.claimsChanged());
        ObjectNode totals = json.putObject("lines_changed");
        impact.totals().forEach((kind, total) -> totals.putObject(kind.name()).put("lines", total.lines())
                .put("paid", total.paidCents() / 100.0));
        ArrayNode rules = json.putArray("rules");
        for (Replay.RuleImpact rule : impact.rules()) {
            rules.addObject().put("rule_id", rule.ruleId()).put("started", rule.started())
                    .put("stopped", rule.stopped());
        }
        ArrayNode examples = json.putArray("examples");
        for (Replay.Example e : impact.examples()) {
            ObjectNode example = examples.addObject().put("kind", e.kind().name()).put("claim_id", e.claim().id())
                    .put("claim_type", e.claim().type().name()).put("line_no", e.line().lineNo())
                    .put("hcpcs", Hcpcs.decode(e.line().hcpcs()))
                    .put("modifiers", Modifiers.format(e.line().modifiers())).put("units", e.line().units())
                    .put("paid", e.line().paidCents() / 100.0);
            e.before().forEach(example.putArray("before")::add);
            e.after().forEach(example.putArray("after")::add);
        }
        return json;
    }
}
