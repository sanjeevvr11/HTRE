package htre.rules;

import htre.engine.ClaimProcessor;
import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.LineResult;
import htre.store.VersionRegistry;
import htre.stream.ClaimReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Runs one rule over a claim file to show what it would do, before it goes live. */
public final class ImpactSimulator {

    private static final int EXAMPLES = 5;

    /** @param paidCents what was paid for the lines that the rule hits */
    public record Impact(long claims, long lines, long claimsHit, long linesHit, long paidCents,
            List<Example> examples) {
    }

    /** One of the first claims the rule hits. */
    public record Example(Claim claim, ClaimLine line) {
    }

    private ImpactSimulator() {
    }

    /** Uses the same code as the claim stream, with no CMS tables and only this rule. */
    public static Impact simulate(CompiledRule rule, ClaimReader claims, ClaimProcessor processor) throws IOException {
        VersionRegistry onlyThisRule = VersionRegistry.empty().withCustomRules(List.of(rule));
        long claimCount = 0;
        long lineCount = 0;
        long claimsHit = 0;
        long linesHit = 0;
        long paidCents = 0;
        List<Example> examples = new ArrayList<>();
        for (List<Claim> next = claims.nextClaims(); !next.isEmpty(); next = claims.nextClaims()) {
            for (Claim claim : next) {
                claimCount++;
                lineCount += claim.lines().size();
                boolean hit = false;
                for (LineResult result : processor.process(claim, onlyThisRule)) {
                    if (!result.edits().isEmpty()) {
                        linesHit++;
                        paidCents += result.line().paidCents();
                        if (!hit && examples.size() < EXAMPLES) {
                            examples.add(new Example(claim, result.line()));
                        }
                        hit = true;
                    }
                }
                claimsHit += hit ? 1 : 0;
            }
        }
        return new Impact(claimCount, lineCount, claimsHit, linesHit, paidCents, List.copyOf(examples));
    }
}
