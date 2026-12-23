package htre.release;

import htre.engine.ClaimProcessor;
import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.Edit;
import htre.model.LineResult;
import htre.model.Quarter;
import htre.store.VersionRegistry;
import htre.stream.ClaimReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Checks the same claims with the tables of two quarters and reports every line whose edits differ. */
public final class Replay {

    private static final int EXAMPLES_PER_KIND = 5;

    public enum Kind {
        /** No edit before, at least one now. */
        NEWLY_FLAGGED,
        /** At least one edit before, none now. */
        NO_LONGER_FLAGGED,
        /** Flagged by both, but not by the same rules. */
        OTHER_EDITS
    }

    /** @param paidCents what was paid for these lines */
    public record Total(long lines, long paidCents) {

        private Total add(ClaimLine line) {
            return new Total(lines + 1, paidCents + line.paidCents());
        }
    }

    /** Rule IDs that fired on the line with the older and the newer tables. */
    public record Example(Kind kind, Claim claim, ClaimLine line, Set<String> before, Set<String> after) {
    }

    /** How many lines a rule started or stopped firing on. */
    public record RuleImpact(String ruleId, long started, long stopped) {
    }

    /**
     * @param claimsChanged claims with at least one changed line
     * @param rules most lines first
     */
    public record Impact(Quarter from, Quarter to, long claims, long lines, long claimsChanged,
            Map<Kind, Total> totals, List<RuleImpact> rules, List<Example> examples) {
    }

    private final ClaimProcessor processor;
    private final VersionRegistry tables;
    private final Quarter from;
    private final Quarter to;

    private long claims;
    private long lines;
    private long claimsChanged;
    private final Map<Kind, Total> totals = new TreeMap<>();
    private final Map<String, long[]> rules = new TreeMap<>();
    private final Map<Kind, List<Example>> examples = new TreeMap<>();

    private Replay(ClaimProcessor processor, VersionRegistry tables, Quarter from, Quarter to) {
        this.processor = processor;
        this.tables = tables.withCustomRules(List.of());
        this.from = from;
        this.to = to;
        for (Kind kind : Kind.values()) {
            totals.put(kind, new Total(0, 0));
            examples.put(kind, new ArrayList<>());
        }
    }

    /** @param tables must hold both quarters. Its custom rules are left out, because they are not part of a release */
    public static Impact run(ClaimReader reader, ClaimProcessor processor, VersionRegistry tables, Quarter from,
            Quarter to) throws IOException {
        Replay replay = new Replay(processor, tables, from, to);
        for (List<Claim> next = reader.nextClaims(); !next.isEmpty(); next = reader.nextClaims()) {
            next.forEach(replay::check);
        }
        return replay.impact();
    }

    private void check(Claim claim) {
        List<LineResult> before = processor.process(ClaimDates.moveTo(claim, from), tables);
        List<LineResult> after = processor.process(ClaimDates.moveTo(claim, to), tables);
        claims++;
        lines += before.size();
        boolean changed = false;
        for (int i = 0; i < before.size(); i++) {
            if (!before.get(i).edits().isEmpty() || !after.get(i).edits().isEmpty()) {
                changed |= compare(claim, claim.lines().get(i), ruleIds(before.get(i)), ruleIds(after.get(i)));
            }
        }
        claimsChanged += changed ? 1 : 0;
    }

    private static Set<String> ruleIds(LineResult result) {
        Set<String> ids = new TreeSet<>();
        for (Edit edit : result.edits()) {
            ids.add(edit.ruleId());
        }
        return ids;
    }

    private boolean compare(Claim claim, ClaimLine line, Set<String> before, Set<String> after) {
        if (before.equals(after)) {
            return false;
        }
        Kind kind = before.isEmpty() ? Kind.NEWLY_FLAGGED
                : after.isEmpty() ? Kind.NO_LONGER_FLAGGED : Kind.OTHER_EDITS;
        totals.put(kind, totals.get(kind).add(line));
        for (String rule : after) {
            if (!before.contains(rule)) {
                rules.computeIfAbsent(rule, r -> new long[2])[0]++;
            }
        }
        for (String rule : before) {
            if (!after.contains(rule)) {
                rules.computeIfAbsent(rule, r -> new long[2])[1]++;
            }
        }
        List<Example> found = examples.get(kind);
        // One line per claim, so that a long claim does not fill the list.
        if (found.size() < EXAMPLES_PER_KIND
                && (found.isEmpty() || !found.getLast().claim().id().equals(claim.id()))) {
            found.add(new Example(kind, claim, line, before, after));
        }
        return true;
    }

    private Impact impact() {
        List<RuleImpact> impacts = new ArrayList<>();
        rules.forEach((rule, counts) -> impacts.add(new RuleImpact(rule, counts[0], counts[1])));
        impacts.sort(Comparator.comparingLong((RuleImpact r) -> -(r.started() + r.stopped()))
                .thenComparing(RuleImpact::ruleId));
        return new Impact(from, to, claims, lines, claimsChanged, totals, List.copyOf(impacts),
                examples.values().stream().flatMap(List::stream).toList());
    }
}
