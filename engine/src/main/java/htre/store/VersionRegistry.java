package htre.store;

import htre.model.ClaimType;
import htre.rules.CompiledRule;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Every loaded table version, side by side, and the active custom rules. Immutable: {@link #with} returns a new
 * registry, so a claim that holds one keeps seeing the same tables and rules.
 */
public final class VersionRegistry {

    private static final VersionRegistry EMPTY = new VersionRegistry(List.of(), List.of());

    /** Per claim type, table sets by the first day of their quarter. */
    private final Map<ClaimType, TreeMap<Integer, Entry>> versions = new EnumMap<>(ClaimType.class);

    private final List<CompiledRule> customRules;

    private record Entry(TableSet tables, int lastDay) {
    }

    private VersionRegistry(Collection<TableSet> tableSets, List<CompiledRule> customRules) {
        this.customRules = List.copyOf(customRules);
        for (ClaimType claimType : ClaimType.values()) {
            versions.put(claimType, new TreeMap<>());
        }
        for (TableSet tables : tableSets) {
            versions.get(tables.claimType()).put(
                    (int) tables.quarter().firstDay().toEpochDay(),
                    new Entry(tables, (int) tables.quarter().lastDay().toEpochDay()));
        }
    }

    public static VersionRegistry empty() {
        return EMPTY;
    }

    /** A copy that also holds these tables. They replace a set for the same claim type and quarter. */
    public VersionRegistry with(TableSet... added) {
        List<TableSet> all = new ArrayList<>(all());
        all.addAll(List.of(added));
        return new VersionRegistry(all, customRules);
    }

    /** A copy with the same tables and these custom rules instead of the current ones. */
    public VersionRegistry withCustomRules(List<CompiledRule> rules) {
        return new VersionRegistry(all(), rules);
    }

    public List<CompiledRule> customRules() {
        return customRules;
    }

    /**
     * Picks the tables whose quarter contains the date of service.
     *
     * @return null if that quarter is not loaded. The caller must report it, never treat it as a pass.
     */
    public TableSet find(ClaimType claimType, int epochDay) {
        Map.Entry<Integer, Entry> entry = versions.get(claimType).floorEntry(epochDay);
        return entry == null || epochDay > entry.getValue().lastDay() ? null : entry.getValue().tables();
    }

    public TableSet find(ClaimType claimType, LocalDate dateOfService) {
        return find(claimType, (int) dateOfService.toEpochDay());
    }

    /** All table sets, by claim type and then quarter. */
    public List<TableSet> all() {
        return versions.values().stream().flatMap(m -> m.values().stream()).map(Entry::tables).toList();
    }
}
