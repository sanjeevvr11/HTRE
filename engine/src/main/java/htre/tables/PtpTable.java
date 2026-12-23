package htre.tables;

import htre.model.Hcpcs;
import htre.model.TableType;
import htre.model.TableVersion;
import it.unimi.dsi.fastutil.Arrays;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * The PTP edits of one version, held in parallel arrays sorted by code pair and effective date. Immutable.
 *
 * <p>It keeps only the edits that can fire in the version's quarter: rows with modifier indicator 9 never fire
 * (A-03), and rows whose dates miss the quarter cannot match, because a version only serves dates in its quarter.
 * {@link Counts} says how many source rows were left out.
 */
public final class PtpTable {

    public static final int NOT_FOUND = -1;
    /** Deletion day of an edit that has not been deleted. */
    public static final int NO_DELETION = Integer.MAX_VALUE;

    /** What happened to the rows of the source files. */
    public record Counts(int sourceRows, int notApplicable, int outsideQuarter) {
        public int kept() {
            return sourceRows - notApplicable - outsideQuarter;
        }
    }

    private final TableVersion version;
    private final Counts counts;
    final long[] pairs;
    final int[] effectiveDays;
    final int[] deletionDays;
    final byte[] modifierIndicators;
    final byte[] rationaleIds;
    final List<String> rationales;
    /** Pair to its first row. Further rows of the same pair follow it directly. */
    private final Long2IntOpenHashMap firstRows;

    PtpTable(TableVersion version, Counts counts, long[] pairs, int[] effectiveDays, int[] deletionDays,
            byte[] modifierIndicators, byte[] rationaleIds, List<String> rationales) {
        if (version.tableType() != TableType.PTP) {
            throw new IllegalArgumentException("not a PTP version: " + version);
        }
        this.version = version;
        this.counts = counts;
        this.pairs = pairs;
        this.effectiveDays = effectiveDays;
        this.deletionDays = deletionDays;
        this.modifierIndicators = modifierIndicators;
        this.rationaleIds = rationaleIds;
        this.rationales = List.copyOf(rationales);
        firstRows = new Long2IntOpenHashMap(pairs.length);
        firstRows.defaultReturnValue(NOT_FOUND);
        for (int row = 0; row < pairs.length; row++) {
            firstRows.putIfAbsent(pairs[row], row);
        }
    }

    /**
     * Finds the edit for an ordered code pair on a date.
     *
     * @param deletionDateInclusive whether an edit still applies on its deletion date (A-02)
     * @return a row number for the accessors below, or {@link #NOT_FOUND}
     */
    public int find(int column1, int column2, int epochDay, boolean deletionDateInclusive) {
        long pair = Hcpcs.pairKey(column1, column2);
        int row = firstRows.get(pair);
        if (row == NOT_FOUND) {
            return NOT_FOUND;
        }
        for (; row < pairs.length && pairs[row] == pair; row++) {
            int deletionDay = deletionDays[row];
            if (effectiveDays[row] <= epochDay
                    && (epochDay < deletionDay || (deletionDateInclusive && epochDay == deletionDay))) {
                return row;
            }
        }
        return NOT_FOUND;
    }

    public TableVersion version() {
        return version;
    }

    public Counts counts() {
        return counts;
    }

    public int size() {
        return pairs.length;
    }

    public long pair(int row) {
        return pairs[row];
    }

    public int effectiveDay(int row) {
        return effectiveDays[row];
    }

    public int deletionDay(int row) {
        return deletionDays[row];
    }

    /** 0 = never bypassed, 1 = bypassed by an NCCI-associated modifier. */
    public int modifierIndicator(int row) {
        return modifierIndicators[row];
    }

    public String rationale(int row) {
        return rationales.get(rationaleIds[row] & 0xFF);
    }

    /** Estimated heap use of the arrays and the hash index. */
    public long memoryBytes() {
        long rowBytes = Long.BYTES + 2 * Integer.BYTES + 2 * Byte.BYTES;
        long slots = HashCommon.arraySize(Math.max(1, firstRows.size()), Long2IntOpenHashMap.DEFAULT_LOAD_FACTOR) + 1L;
        return pairs.length * rowBytes + slots * (Long.BYTES + Integer.BYTES);
    }

    /** Collects parsed rows, from one or more files, into a table. */
    public static final class Builder {

        private final TableVersion version;
        private final int quarterStart;
        private final int quarterEnd;
        private final LongArrayList pairs = new LongArrayList();
        private final IntArrayList effectiveDays = new IntArrayList();
        private final IntArrayList deletionDays = new IntArrayList();
        private final ByteArrayList modifierIndicators = new ByteArrayList();
        private final ByteArrayList rationaleIds = new ByteArrayList();
        private final List<String> rationales = new ArrayList<>();
        private int sourceRows;
        private int notApplicable;
        private int outsideQuarter;

        public Builder(TableVersion version) {
            this.version = version;
            this.quarterStart = (int) version.quarter().firstDay().toEpochDay();
            this.quarterEnd = (int) version.quarter().lastDay().toEpochDay();
        }

        /** Matches {@link PtpParser.RowHandler}. */
        public void add(int column1, int column2, int effectiveDay, int deletionDay, int modifierIndicator,
                String rationale) throws TableFormatException {
            sourceRows++;
            if (deletionDay < effectiveDay) {
                throw new TableFormatException("deletion date is before the effective date");
            }
            if (modifierIndicator == 9) {
                notApplicable++;
                return;
            }
            // The deletion date counts as active here. find() decides whether it really is.
            if (effectiveDay > quarterEnd || deletionDay < quarterStart) {
                outsideQuarter++;
                return;
            }
            pairs.add(Hcpcs.pairKey(column1, column2));
            effectiveDays.add(effectiveDay);
            deletionDays.add(deletionDay);
            modifierIndicators.add((byte) modifierIndicator);
            rationaleIds.add(rationaleId(rationale));
        }

        public PtpTable build() throws TableFormatException {
            long[] pair = pairs.toLongArray();
            int[] effective = effectiveDays.toIntArray();
            int[] deletion = deletionDays.toIntArray();
            byte[] indicator = modifierIndicators.toByteArray();
            byte[] rationale = rationaleIds.toByteArray();
            Arrays.quickSort(0, pair.length,
                    (a, b) -> pair[a] != pair[b]
                            ? Long.compare(pair[a], pair[b])
                            : Integer.compare(effective[a], effective[b]),
                    (a, b) -> {
                        swap(pair, a, b);
                        swap(effective, a, b);
                        swap(deletion, a, b);
                        swap(indicator, a, b);
                        swap(rationale, a, b);
                    });
            for (int i = 1; i < pair.length; i++) {
                if (pair[i] == pair[i - 1] && effective[i] <= deletion[i - 1]) {
                    throw new TableFormatException(version + ": two edits for " + Hcpcs.decode(Hcpcs.column1(pair[i]))
                            + "/" + Hcpcs.decode(Hcpcs.column2(pair[i])) + " are both active on "
                            + LocalDate.ofEpochDay(effective[i]));
                }
            }
            return new PtpTable(version, new Counts(sourceRows, notApplicable, outsideQuarter),
                    pair, effective, deletion, indicator, rationale, rationales);
        }

        /** CMS uses about a dozen different texts, so each row stores a one-byte number. */
        private byte rationaleId(String rationale) throws TableFormatException {
            int id = rationales.indexOf(rationale);
            if (id < 0) {
                if (rationales.size() == 256) {
                    throw new TableFormatException("more than 256 different rationales");
                }
                id = rationales.size();
                rationales.add(rationale);
            }
            return (byte) id;
        }

        private static void swap(long[] array, int a, int b) {
            long t = array[a];
            array[a] = array[b];
            array[b] = t;
        }

        private static void swap(int[] array, int a, int b) {
            int t = array[a];
            array[a] = array[b];
            array[b] = t;
        }

        private static void swap(byte[] array, int a, int b) {
            byte t = array[a];
            array[a] = array[b];
            array[b] = t;
        }
    }
}
