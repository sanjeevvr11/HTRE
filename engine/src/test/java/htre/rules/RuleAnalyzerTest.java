package htre.rules;

import static org.assertj.core.api.Assertions.assertThat;

import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.LineResult;
import htre.model.Modifiers;
import htre.rules.RuleAnalyzer.Finding;
import htre.rules.RuleAnalyzer.Kind;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RuleAnalyzerTest {

    private static final LocalDate DAY = LocalDate.of(2026, 1, 1);

    private static Rule rule(String id, String action, String when) throws RuleFormatException {
        return RuleJson.parse("{\"id\": \"%s\", \"action\": \"%s\", \"message\": \"m\", \"when\": %s}".formatted(id,
                action, when));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            FLAG | {"hcpcs_in":["97110"],"units_gt":4} | DENY | {"hcpcs_in":["97100-97200"],"units_gt":2} | CONFLICT
            FLAG | {"hcpcs_in":["97110"],"units_gt":4} | DENY | {"hcpcs_in":["97110"],"units_gt":4}       | CONFLICT
            FLAG | {"hcpcs_in":["97110","97111"]}      | FLAG | {"hcpcs_in":["97110-97111"]}              | DUPLICATE
            FLAG | {"hcpcs_in":["97110"],"units_gt":4} | FLAG | {"hcpcs_in":["97110"],"units_gt":2}       | COVERED
            FLAG | {"hcpcs_in":["97110"],"units_gt":4} | FLAG | {"hcpcs_in":["97110"],"units_lt":9}       | OVERLAP
            FLAG | {"hcpcs_in":["97110"],"units_gt":4} | DENY | {"hcpcs_in":["97110"],"units_lt":5}       |
            FLAG | {"hcpcs_in":["97110"]}              | DENY | {"hcpcs_in":["97112"]}                    |
            FLAG | {"dos_to":"2026-03-31"}             | DENY | {"dos_from":"2026-04-01"}                 |
            FLAG | {"dos_to":"2026-04-01"}             | DENY | {"dos_from":"2026-04-01"}                 | CONFLICT
            FLAG | {"claim_type":"PRA"}                | DENY | {"claim_type":"OPH"}                      |
            FLAG | {"modifiers_any":["59"]}            | DENY | {"modifiers_none":["59"]}                 |
            FLAG | {"modifiers_any":["59","LT"]}       | DENY | {"modifiers_none":["59"]}                 | CONFLICT
            """)
    void comparesTwoRules(String action1, String when1, String action2, String when2, Kind expected)
            throws RuleFormatException {
        List<Finding> findings = RuleAnalyzer.checkAll(List.of(rule("A", action1, when1), rule("B", action2, when2)));
        assertThat(findings).extracting(Finding::kind).isEqualTo(expected == null ? List.of() : List.of(expected));
    }

    @Test
    void theWitnessIsTheSmallestClaim() throws RuleFormatException {
        Rule narrow = rule("A", "FLAG", "{\"hcpcs_in\":[\"97110\"],\"units_gt\":4,\"dos_from\":\"2026-04-01\"}");
        Rule wide = rule("B", "DENY", "{\"hcpcs_in\":[\"97100-97200\"],\"with_hcpcs_in\":[\"97530\"],"
                + "\"modifiers_any\":[\"LT\"]}");
        Finding finding = RuleAnalyzer.check(narrow, List.of(wide)).getFirst();
        assertThat(finding.explanation()).isEqualTo("A says FLAG and B says DENY for some lines");
        List<ClaimLine> lines = finding.witness().lines();
        assertThat(lines).hasSize(2);
        assertThat(Hcpcs.decode(lines.get(0).hcpcs())).isEqualTo("97110");
        assertThat(lines.get(0).units()).isEqualTo(5);
        assertThat(Modifiers.format(lines.get(0).modifiers())).isEqualTo("LT");
        assertThat(LocalDate.ofEpochDay(lines.get(0).dosDay())).isEqualTo("2026-04-01");
        assertThat(Hcpcs.decode(lines.get(1).hcpcs())).isEqualTo("97530");
    }

    @Test
    void aCoveredRuleIsTheNarrowOneWhicheverComesFirst() throws RuleFormatException {
        Rule narrow = rule("N", "FLAG", "{\"units_gt\":4}");
        Rule wide = rule("W", "FLAG", "{\"units_gt\":2}");
        for (List<Rule> order : List.of(List.of(narrow, wide), List.of(wide, narrow))) {
            Finding finding = RuleAnalyzer.checkAll(order).getFirst();
            assertThat(finding.kind()).isEqualTo(Kind.COVERED);
            assertThat(finding.ruleId()).isEqualTo("N");
            assertThat(finding.otherId()).isEqualTo("W");
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"units_gt":4,"units_lt":5}                         | units_gt, units_lt
            {"units_lt":1}                                      | units_gt, units_lt
            {"units_gt":2147483647}                             | units_gt, units_lt
            {"dos_from":"2026-04-02","dos_to":"2026-04-01"}     | dos_from, dos_to
            {"modifiers_any":["59"],"modifiers_none":["59"]}    | modifiers_any, modifiers_none
            """)
    void findsRulesThatNeverFire(String when, String clash) throws RuleFormatException {
        Finding finding = RuleAnalyzer.check(rule("A", "FLAG", when), List.of()).getFirst();
        assertThat(finding.kind()).isEqualTo(Kind.UNREACHABLE);
        assertThat(finding.explanation()).endsWith(clash);
        assertThat(finding.witness()).isNull();
    }

    // ---- Random rules, compared with trying every claim of a small world ----

    private static final List<String> CODES = List.of("00001", "00002", "00003", "00004", "00005");
    private static final List<String> MODIFIERS = List.of("26", "59", "LT");

    private record Line(ClaimType type, String code, int units, LocalDate day, Set<String> modifiers,
            Set<String> others) {

        int size() {
            return 1 + others.size();
        }

        boolean meets(Conditions when) {
            return (when.codes() == null || when.codes().contains(Hcpcs.encode(code)))
                    && (when.withCodes() == null
                            || others.stream().anyMatch(c -> when.withCodes().contains(Hcpcs.encode(c))))
                    && (when.unitsGt() == null || units > when.unitsGt())
                    && (when.unitsLt() == null || units < when.unitsLt())
                    && (when.modifiersAny().isEmpty() || modifiers.stream().anyMatch(when.modifiersAny()::contains))
                    && modifiers.stream().noneMatch(when.modifiersNone()::contains)
                    && (when.claimType() == null || when.claimType() == type)
                    && (when.from() == null || !day.isBefore(when.from()))
                    && (when.to() == null || !day.isAfter(when.to()));
        }
    }

    private static List<Set<String>> subsets(List<String> all) {
        List<Set<String>> subsets = new ArrayList<>();
        for (int bits = 0; bits < 1 << all.size(); bits++) {
            Set<String> subset = new TreeSet<>();
            for (int i = 0; i < all.size(); i++) {
                if ((bits >> i & 1) == 1) {
                    subset.add(all.get(i));
                }
            }
            subsets.add(subset);
        }
        return subsets;
    }

    /** Units, days and codes reach one step past everything that the random rules mention. */
    private static List<Line> world() {
        List<Line> world = new ArrayList<>();
        for (ClaimType type : ClaimType.values()) {
            for (String code : CODES) {
                for (int units = 1; units <= 4; units++) {
                    for (int day = -1; day <= 3; day++) {
                        for (Set<String> modifiers : subsets(MODIFIERS)) {
                            for (Set<String> others : subsets(CODES)) {
                                if (others.size() <= 2) {
                                    world.add(new Line(type, code, units, DAY.plusDays(day), modifiers, others));
                                }
                            }
                        }
                    }
                }
            }
        }
        return world;
    }

    private static CodeSet randomCodes(Random random) {
        if (random.nextInt(3) == 0) {
            return null;
        }
        List<String> texts = new ArrayList<>();
        for (int i = 0; i <= random.nextInt(2); i++) {
            int first = random.nextInt(4);
            int last = first + random.nextInt(4 - first);
            texts.add(CODES.get(first) + (first == last ? "" : "-" + CODES.get(last)));
        }
        return CodeSet.parse(texts);
    }

    private static Conditions randomConditions(Random random) {
        List<Set<String>> modifiers = subsets(MODIFIERS);
        return new Conditions(randomCodes(random), random.nextBoolean() ? null : randomCodes(random),
                random.nextBoolean() ? null : random.nextInt(3), random.nextBoolean() ? null : 2 + random.nextInt(3),
                random.nextBoolean() ? Set.of() : modifiers.get(random.nextInt(modifiers.size())),
                random.nextBoolean() ? Set.of() : modifiers.get(random.nextInt(modifiers.size())),
                random.nextInt(3) > 0 ? null : ClaimType.values()[random.nextInt(2)],
                random.nextBoolean() ? null : DAY.plusDays(random.nextInt(3)),
                random.nextBoolean() ? null : DAY.plusDays(random.nextInt(3)));
    }

    @Test
    void agreesWithTryingEveryClaim() {
        Random random = new Random(20261223);
        List<Line> world = world();
        int found = 0;
        int covering = 0;
        for (int i = 0; i < 400; i++) {
            Rule a = new Rule("A", randomConditions(random), Rule.Action.FLAG, "m");
            Rule b = new Rule("B", randomConditions(random), Rule.Action.DENY, "m");
            int smallest = Integer.MAX_VALUE;
            boolean covers = true;
            boolean reachable = false;
            for (Line line : world) {
                boolean hitsB = line.meets(b.when());
                boolean hitsA = line.meets(a.when());
                reachable |= hitsB;
                covers &= hitsA || !hitsB;
                if (hitsA && hitsB) {
                    smallest = Math.min(smallest, line.size());
                }
            }
            String rules = a + "\n" + b;
            Claim witness = WitnessFinder.find(a, b).witness();
            assertThat(witness != null).as(rules).isEqualTo(smallest < Integer.MAX_VALUE);
            if (witness != null) {
                found++;
                assertThat(witness.lines()).as(rules).hasSize(smallest);
            }
            if (reachable) {
                assertThat(RuleAnalyzer.covers(a.when(), b.when())).as(rules).isEqualTo(covers);
                covering += covers ? 1 : 0;
            }
        }
        assertThat(found).isBetween(50, 350);
        assertThat(covering).isPositive();
    }

    @Test
    void compiledRulesMeanTheSameAsTheirConditions() {
        Random random = new Random(7);
        List<Line> world = world();
        for (int i = 0; i < 300; i++) {
            Conditions when = randomConditions(random);
            CompiledRule rule = new CompiledRule(new Rule("A", when, Rule.Action.FLAG, "m"), 1);
            for (int j = 0; j < 500; j++) {
                Line line = world.get(random.nextInt(world.size()));
                List<LineResult> results = results(line);
                assertThat(rule.matches(results.getFirst(), results)).as("%s on %s", when, line)
                        .isEqualTo(line.meets(when));
            }
        }
    }

    private static List<LineResult> results(Line line) {
        int day = (int) line.day().toEpochDay();
        List<ClaimLine> lines = new ArrayList<>();
        lines.add(new ClaimLine(1, "P", day, Hcpcs.encode(line.code()),
                Modifiers.parse(String.join(",", line.modifiers())), line.units(), 0));
        for (String other : line.others()) {
            lines.add(new ClaimLine(lines.size() + 1, "P", day, Hcpcs.encode(other), 0, 1, 0));
        }
        Claim claim = new Claim("C", "B", line.type(), lines);
        return claim.lines().stream().map(l -> new LineResult(claim, l, false)).toList();
    }
}
