package htre.store;

import htre.rules.CompiledRule;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/** The registry in use right now. Readers never wait: they get the old or the new one, never a mix. */
public final class RegistryHolder implements Supplier<VersionRegistry> {

    private final AtomicReference<VersionRegistry> current;

    public RegistryHolder(VersionRegistry initial) {
        current = new AtomicReference<>(initial);
    }

    @Override
    public VersionRegistry get() {
        return current.get();
    }

    /** Adds table sets, or replaces the ones with the same claim type and quarter, all in one step. */
    public VersionRegistry add(TableSet... added) {
        return current.updateAndGet(registry -> registry.with(added));
    }

    /** Goes back to these tables in one step. The custom rules stay as they are. */
    public VersionRegistry setTables(VersionRegistry tables) {
        return current.updateAndGet(registry -> tables.withCustomRules(registry.customRules()));
    }

    /** Replaces the custom rules in one step. The tables stay as they are. */
    public VersionRegistry setCustomRules(List<CompiledRule> rules) {
        return current.updateAndGet(registry -> registry.withCustomRules(rules));
    }
}
