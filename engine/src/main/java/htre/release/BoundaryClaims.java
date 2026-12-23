package htre.release;

import htre.engine.ClaimProcessor;
import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.LineResult;
import htre.model.Modifiers;
import htre.model.Quarter;
import htre.store.VersionRegistry;
import htre.tables.MueEdit;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Shows one table change at work: small claims at the edge of the changed rule, checked with both quarters. This is for
 * people to look at. The expected results that test the engine come from tools/edge_cases.py.
 */
public final class BoundaryClaims {

    /** @param before results of the claim with the older tables, one per line */
    public record Case(String name, Claim claim, List<LineResult> before, List<LineResult> after) {
    }

    private final ClaimProcessor processor;
    private final VersionRegistry tables;
    private final QuarterDiff diff;
    private final List<Case> cases = new ArrayList<>();

    private BoundaryClaims(ClaimProcessor processor, VersionRegistry tables, QuarterDiff diff) {
        this.processor = processor;
        this.tables = tables.withCustomRules(List.of());
        this.diff = diff;
    }

    public static List<Case> of(PtpChange change, QuarterDiff diff, ClaimProcessor processor, VersionRegistry tables) {
        BoundaryClaims claims = new BoundaryClaims(processor, tables, diff);
        claims.pair("no modifier", change, "", "");
        claims.pair("59 on column 2", change, "", "59");
        claims.pair("25 on column 1", change, "25", "");
        claims.pair("LT on both codes", change, "LT", "LT");
        return claims.cases;
    }

    public static List<Case> of(MueChange change, QuarterDiff diff, ClaimProcessor processor, VersionRegistry tables) {
        BoundaryClaims claims = new BoundaryClaims(processor, tables, diff);
        TreeSet<Integer> values = new TreeSet<>();
        for (MueEdit limit : new MueEdit[] {change.before(), change.after()}) {
            if (limit != null) {
                values.add(limit.value());
            }
        }
        TreeSet<Integer> units = new TreeSet<>(values);
        values.forEach(value -> units.add(value + 1));
        units.remove(0); // a line has at least one unit
        for (int unit : units) {
            claims.add(unit + (unit == 1 ? " unit" : " units"), line(1, change.hcpcs(), "", unit));
        }
        for (int value : values) {
            if (value > 0) {
                claims.add(value + " + 1 units on two lines", line(1, change.hcpcs(), "", value),
                        line(2, change.hcpcs(), "", 1));
            }
        }
        return claims.cases;
    }

    private void pair(String name, PtpChange change, String modifiers1, String modifiers2) {
        add(name, line(1, change.column1(), modifiers1, 1), line(2, change.column2(), modifiers2, 1));
    }

    private static ClaimLine line(int number, int code, String modifiers, int units) {
        return new ClaimLine(number, "P1", 0, code, Modifiers.parse(modifiers), units, 0);
    }

    private void add(String name, ClaimLine... lines) {
        ClaimType type = diff.claimType();
        Claim claim = new Claim("EDGE-" + (cases.size() + 1), "B1", type, List.of(lines));
        cases.add(new Case(name, claim, check(claim, diff.from()), check(claim, diff.to())));
    }

    private List<LineResult> check(Claim claim, Quarter quarter) {
        return processor.process(ClaimDates.moveTo(claim, quarter), tables);
    }
}
