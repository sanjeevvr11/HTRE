package htre.store;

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
}
