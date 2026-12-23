package htre.release;

import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.Quarter;
import htre.store.TableSet;
import htre.tables.MueEdit;
import htre.tables.MueTable;
import htre.tables.PtpTable;
import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Everything that differs between the tables of two quarters, for one claim type.
 *
 * <p>A pair counts as having an edit in a quarter if one is active on any day of it. In the CMS files, edits start and
 * end only at quarter edges (docs/DATA.md), so that is the same as every day. A changed rationale is not a change.
 *
 * @param ptp sorted by code pair
 * @param mue sorted by code
 */
public record QuarterDiff(ClaimType claimType, Quarter from, Quarter to, List<PtpChange> ptp, List<MueChange> mue) {

    public static QuarterDiff between(TableSet from, TableSet to) {
        if (from.claimType() != to.claimType()) {
            throw new IllegalArgumentException("cannot compare " + from.claimType() + " with " + to.claimType());
        }
        return new QuarterDiff(from.claimType(), from.quarter(), to.quarter(), ptpChanges(from.ptp(), to.ptp()),
                mueChanges(from.mue(), to.mue()));
    }

    /** Both tables are sorted by pair, so one pass over them side by side is enough. */
    private static List<PtpChange> ptpChanges(PtpTable from, PtpTable to) {
        List<PtpChange> changes = new ArrayList<>();
        int a = lastRowOfPair(from, 0);
        int b = lastRowOfPair(to, 0);
        while (a < from.size() || b < to.size()) {
            int order = a == from.size() ? 1 : b == to.size() ? -1 : Long.compare(from.pair(a), to.pair(b));
            long pair = order <= 0 ? from.pair(a) : to.pair(b);
            Integer before = order <= 0 ? from.modifierIndicator(a) : null;
            Integer after = order >= 0 ? to.modifierIndicator(b) : null;
            if (!Objects.equals(before, after)) {
                changes.add(new PtpChange(Hcpcs.column1(pair), Hcpcs.column2(pair), before, after));
            }
            if (order <= 0) {
                a = lastRowOfPair(from, a + 1);
            }
            if (order >= 0) {
                b = lastRowOfPair(to, b + 1);
            }
        }
        return List.copyOf(changes);
    }

    /** A pair can have several rows, one after another in time. The last one counts. */
    private static int lastRowOfPair(PtpTable table, int row) {
        int last = row;
        while (last + 1 < table.size() && table.pair(last + 1) == table.pair(last)) {
            last++;
        }
        return last;
    }

    private static List<MueChange> mueChanges(MueTable from, MueTable to) {
        IntRBTreeSet codes = new IntRBTreeSet(from.edits().keySet());
        codes.addAll(to.edits().keySet());
        List<MueChange> changes = new ArrayList<>();
        for (int code : codes) {
            MueEdit before = from.find(code);
            MueEdit after = to.find(code);
            if (before == null || after == null || before.value() != after.value() || before.mai() != after.mai()) {
                changes.add(new MueChange(code, before, after));
            }
        }
        return List.copyOf(changes);
    }

    public long count(PtpChange.Kind kind) {
        return ptp.stream().filter(c -> c.kind() == kind).count();
    }

    /** Pairs that changed direction: A:B was deleted and B:A was added, so the other line is flagged now. */
    public long swapped() {
        Set<Long> deleted = ptp.stream().filter(c -> c.kind() == PtpChange.Kind.DELETED)
                .map(c -> Hcpcs.pairKey(c.column1(), c.column2())).collect(Collectors.toSet());
        return ptp.stream().filter(c -> c.kind() == PtpChange.Kind.ADDED)
                .filter(c -> deleted.contains(Hcpcs.pairKey(c.column2(), c.column1()))).count();
    }

    public long count(MueChange.Kind kind) {
        return mue.stream().filter(c -> c.kind() == kind).count();
    }
}
