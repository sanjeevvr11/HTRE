package htre.reload;

import htre.model.ClaimType;
import htre.model.Quarter;
import htre.store.RegistryHolder;
import htre.store.TableLoader;
import htre.store.TableSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Loads a quarter's tables while claims are being checked. A background thread reads the snapshots. Then all four
 * tables of the quarter come into use at once. If anything fails, the tables in use stay as they were.
 */
public final class HotReloader implements AutoCloseable {

    private final TableLoader loader;
    private final RegistryHolder registry;
    private final Consumer<String> log;
    private final ExecutorService background = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "table-loader");
        thread.setDaemon(true);
        return thread;
    });

    /** @param loadSeconds how long the background thread needed. Claims kept flowing during that time */
    public record Loaded(Quarter quarter, double loadSeconds) {
    }

    /** @param log gets one line when a load starts, and one when it succeeds or fails */
    public HotReloader(TableLoader loader, RegistryHolder registry, Consumer<String> log) {
        this.loader = loader;
        this.registry = registry;
        this.log = log;
    }

    /** Starts loading a quarter and returns at once. A quarter that is already loaded is replaced. */
    public CompletableFuture<Loaded> load(Quarter quarter) {
        return CompletableFuture.supplyAsync(() -> loadNow(quarter), background);
    }

    private Loaded loadNow(Quarter quarter) {
        log.accept("loading " + quarter + " in the background, in use: " + inUse());
        long start = System.nanoTime();
        try {
            TableSet[] tables = new TableSet[ClaimType.values().length];
            for (ClaimType claimType : ClaimType.values()) {
                tables[claimType.ordinal()] = loader.load(claimType, quarter);
            }
            registry.add(tables);
        } catch (Exception | OutOfMemoryError e) {
            log.accept("could not load " + quarter + ", still in use: " + inUse() + ". " + e.getMessage());
            throw new CompletionException(e);
        }
        double seconds = (System.nanoTime() - start) / 1e9;
        log.accept(String.format("loaded %s in %.2f s, now in use: %s", quarter, seconds, inUse()));
        return new Loaded(quarter, seconds);
    }

    private List<Quarter> inUse() {
        return registry.get().all().stream().map(TableSet::quarter).distinct().sorted().toList();
    }

    @Override
    public void close() {
        background.shutdownNow();
    }
}
