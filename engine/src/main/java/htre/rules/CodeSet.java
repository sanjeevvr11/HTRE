package htre.rules;

import htre.model.Hcpcs;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** HCPCS codes given one by one or as ranges such as {@code 99202-99499}, in alphanumeric order. Immutable. */
public final class CodeSet {

    private record Range(int first, int last) {
    }

    private final List<String> texts;
    /** Sorted, and merged so that no two ranges touch. */
    private final List<Range> ranges;

    private CodeSet(List<String> texts, List<Range> ranges) {
        this.texts = texts;
        this.ranges = ranges;
    }

    /** @throws IllegalArgumentException for an empty list, a malformed code or a range that runs backwards */
    public static CodeSet parse(List<String> texts) {
        if (texts.isEmpty()) {
            throw new IllegalArgumentException("the list of codes is empty");
        }
        List<String> upperCase = texts.stream().map(text -> text.strip().toUpperCase(Locale.ROOT)).toList();
        List<Range> sorted = new ArrayList<>();
        for (String text : upperCase) {
            String[] ends = text.split("-", -1);
            int first = Hcpcs.encode(ends[0]);
            int last = ends.length == 1 ? first : Hcpcs.encode(ends[1]);
            if (ends.length > 2 || last < first) {
                throw new IllegalArgumentException("not a range of codes: '" + text + "'");
            }
            sorted.add(new Range(first, last));
        }
        sorted.sort(Comparator.comparingInt(Range::first));
        List<Range> merged = new ArrayList<>();
        for (Range next : sorted) {
            Range previous = merged.isEmpty() ? null : merged.getLast();
            if (previous != null && next.first() <= previous.last() + 1) {
                merged.set(merged.size() - 1, new Range(previous.first(), Math.max(previous.last(), next.last())));
            } else {
                merged.add(next);
            }
        }
        return new CodeSet(upperCase, List.copyOf(merged));
    }

    public boolean contains(int code) {
        for (Range range : ranges) {
            if (code <= range.last()) {
                return code >= range.first();
            }
        }
        return false;
    }

    public boolean containsAll(CodeSet other) {
        return other.ranges.stream().allMatch(theirs ->
                ranges.stream().anyMatch(ours -> ours.first() <= theirs.first() && theirs.last() <= ours.last()));
    }

    /** The first code of every range. If two sets overlap, then one of these is in both. */
    List<Integer> starts() {
        return ranges.stream().map(Range::first).toList();
    }

    /** As it was written, in upper case. */
    public List<String> texts() {
        return texts;
    }

    /** Two sets are equal if they hold the same codes, however they are written. */
    @Override
    public boolean equals(Object other) {
        return other instanceof CodeSet that && ranges.equals(that.ranges);
    }

    @Override
    public int hashCode() {
        return ranges.hashCode();
    }

    @Override
    public String toString() {
        return String.join(", ", texts);
    }
}
