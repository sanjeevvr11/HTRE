package htre.rules;

import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.LineResult;
import htre.model.Modifiers;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Finds the smallest claim on which several rules hit the same line.
 *
 * <p>It tries the boundary values of each condition: the first code of every range, one unit above and below each limit,
 * the first and last day, and one modifier per rule. If any claim exists, one of these combinations is one: whatever
 * all rules accept also contains the lower end of one of their ranges.
 */
public final class WitnessFinder {

    /** Used where no rule says anything about the code or the date. */
    static final String ANY_CODE = "99213";
    static final LocalDate ANY_DAY = LocalDate.of(2026, 1, 1);
    private static final String SOMEONE = "WITNESS";

    /** Either a claim, or the names of the conditions that no line can meet for all rules at once. */
    public record Search(Claim witness, String clash) {
    }

    private WitnessFinder() {
    }

    public static Search find(Rule... rules) {
        List<Conditions> all = Stream.of(rules).map(Rule::when).toList();

        Integer code = first(all, starts(all, Conditions::codes, ANY_CODE),
                (when, value) -> when.codes() == null || when.codes().contains(value));
        if (code == null) {
            return new Search(null, "hcpcs_in");
        }
        Long units = first(all, Stream.concat(Stream.of(1L), all.stream().map(Conditions::minUnits)).sorted().toList(),
                (when, value) -> value >= when.minUnits() && value <= when.maxUnits());
        if (units == null) {
            return new Search(null, "units_gt, units_lt");
        }
        LocalDate day = first(all, days(all),
                (when, value) -> !value.isBefore(when.firstDay()) && !value.isAfter(when.lastDay()));
        if (day == null) {
            return new Search(null, "dos_from, dos_to");
        }
        ClaimType type = first(all, List.of(ClaimType.values()),
                (when, value) -> when.claimType() == null || when.claimType() == value);
        if (type == null) {
            return new Search(null, "claim_type");
        }
        Set<String> modifiers = first(all, combinations(modifierChoices(all)), WitnessFinder::acceptsModifiers);
        if (modifiers == null) {
            return new Search(null, "modifiers_any, modifiers_none");
        }
        // Another line never rules a hit out, so with_hcpcs_in can always be met.
        Set<Integer> others = first(all, combinations(companionChoices(all)),
                (when, value) -> when.withCodes() == null || value.stream().anyMatch(when.withCodes()::contains));

        Claim claim = claim(type, day, code, modifiers, units.intValue(), others);
        List<LineResult> results = claim.lines().stream().map(line -> new LineResult(claim, line, false)).toList();
        for (Rule rule : rules) {
            if (!new CompiledRule(rule, 1).matches(results.getFirst(), results)) {
                throw new IllegalStateException("the witness claim does not trigger rule " + rule.id());
            }
        }
        return new Search(claim, null);
    }

    /** The first value that every rule accepts, or null. */
    private static <T> T first(List<Conditions> all, List<T> values, BiPredicate<Conditions, T> accepts) {
        return values.stream().filter(value -> all.stream().allMatch(when -> accepts.test(when, value)))
                .findFirst().orElse(null);
    }

    private static List<Integer> starts(List<Conditions> all, Function<Conditions, CodeSet> field, String otherwise) {
        List<Integer> starts = all.stream().map(field).filter(Objects::nonNull)
                .flatMap(codes -> codes.starts().stream()).distinct().sorted().toList();
        return starts.isEmpty() ? List.of(Hcpcs.encode(otherwise)) : starts;
    }

    private static List<LocalDate> days(List<Conditions> all) {
        Stream<LocalDate> limits = all.stream().flatMap(when -> Stream.of(when.from(), when.to()))
                .filter(Objects::nonNull).sorted();
        return Stream.concat(Stream.of(ANY_DAY), limits).toList();
    }

    private static boolean acceptsModifiers(Conditions when, Set<String> modifiers) {
        return (when.modifiersAny().isEmpty() || modifiers.stream().anyMatch(when.modifiersAny()::contains))
                && modifiers.stream().noneMatch(when.modifiersNone()::contains);
    }

    private static List<List<String>> modifierChoices(List<Conditions> all) {
        return all.stream().map(Conditions::modifiersAny).filter(any -> !any.isEmpty())
                .map(any -> any.stream().sorted().toList()).toList();
    }

    private static List<List<Integer>> companionChoices(List<Conditions> all) {
        // Any start may lie in several lists, which then share one line.
        List<Integer> starts = all.stream().map(Conditions::withCodes).filter(Objects::nonNull)
                .flatMap(codes -> codes.starts().stream()).distinct().sorted().toList();
        return all.stream().map(Conditions::withCodes).filter(Objects::nonNull).map(codes -> starts.stream()
                .filter(codes::contains).toList()).toList();
    }

    /** One value from each list, as sets, smallest first. An empty input gives one empty set. */
    private static <T> List<Set<T>> combinations(List<List<T>> choices) {
        List<Set<T>> sets = List.of(Set.of());
        for (List<T> choice : choices) {
            List<Set<T>> longer = new ArrayList<>();
            for (Set<T> set : sets) {
                for (T value : choice) {
                    longer.add(Stream.concat(set.stream(), Stream.of(value)).collect(
                            Collectors.toUnmodifiableSet()));
                }
            }
            sets = longer;
        }
        return sets.stream().sorted(Comparator.comparingInt(Set::size)).toList();
    }

    private static Claim claim(ClaimType type, LocalDate day, int code, Set<String> modifiers, int units,
            Set<Integer> others) {
        List<ClaimLine> lines = new ArrayList<>();
        int dosDay = Math.toIntExact(day.toEpochDay());
        String packed = String.join(",", modifiers.stream().sorted().toList());
        lines.add(new ClaimLine(1, SOMEONE, dosDay, code, Modifiers.parse(packed), units, 0));
        for (int other : others.stream().sorted().toList()) {
            lines.add(new ClaimLine(lines.size() + 1, SOMEONE, dosDay, other, Modifiers.parse(""), 1, 0));
        }
        return new Claim(SOMEONE, SOMEONE, type, lines);
    }
}
