package htre.store;

import htre.model.ClaimType;
import htre.model.Quarter;
import htre.tables.Snapshots;
import java.io.IOException;
import java.util.Collection;

/** Loads snapshots into a registry. */
public final class TableLoader {

    private final Snapshots snapshots;

    public TableLoader(Snapshots snapshots) {
        this.snapshots = snapshots;
    }

    public TableSet load(ClaimType claimType, Quarter quarter) throws IOException {
        return new TableSet(snapshots.readPtp(claimType, quarter), snapshots.readMue(claimType, quarter));
    }

    /** Loads these quarters for both claim types. A missing snapshot is an error. */
    public VersionRegistry loadAll(Collection<Quarter> quarters) throws IOException {
        VersionRegistry registry = VersionRegistry.empty();
        for (Quarter quarter : quarters) {
            for (ClaimType claimType : ClaimType.values()) {
                registry = registry.with(load(claimType, quarter));
            }
        }
        return registry;
    }
}
