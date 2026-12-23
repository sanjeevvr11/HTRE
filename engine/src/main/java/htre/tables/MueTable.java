package htre.tables;

import htre.model.Hcpcs;
import htre.model.TableType;
import htre.model.TableVersion;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

/** The MUE limits of one version. MUE rows have no dates: they hold for the whole quarter. Immutable. */
public final class MueTable {

    private final TableVersion version;
    private final Int2ObjectOpenHashMap<MueEdit> edits;

    MueTable(TableVersion version, Int2ObjectOpenHashMap<MueEdit> edits) {
        if (version.tableType() != TableType.MUE) {
            throw new IllegalArgumentException("not an MUE version: " + version);
        }
        this.version = version;
        this.edits = edits;
    }

    /** @return the limit for a code from {@link Hcpcs#encode}, or null if the code has none */
    public MueEdit find(int hcpcs) {
        return edits.get(hcpcs);
    }

    public TableVersion version() {
        return version;
    }

    public int size() {
        return edits.size();
    }

    /** All limits by packed code, in no particular order. */
    public Int2ObjectMap<MueEdit> edits() {
        return Int2ObjectMaps.unmodifiable(edits);
    }

    /** Estimated heap use. The rationale texts are shared, so they are not counted. */
    public long memoryBytes() {
        long slots = HashCommon.arraySize(Math.max(1, edits.size()), Int2ObjectOpenHashMap.DEFAULT_LOAD_FACTOR) + 1L;
        long editBytes = 24;
        return slots * (Integer.BYTES + 4) + edits.size() * editBytes;
    }

    public static final class Builder {

        private final TableVersion version;
        private final Int2ObjectOpenHashMap<MueEdit> edits = new Int2ObjectOpenHashMap<>();

        public Builder(TableVersion version) {
            this.version = version;
        }

        /** Matches {@link MueParser.RowHandler}. */
        public void add(int hcpcs, MueEdit edit) throws TableFormatException {
            if (edits.putIfAbsent(hcpcs, edit) != null) {
                throw new TableFormatException("code " + Hcpcs.decode(hcpcs) + " appears twice");
            }
        }

        public MueTable build() {
            return new MueTable(version, edits);
        }
    }
}
