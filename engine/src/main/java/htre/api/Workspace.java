package htre.api;

import htre.config.EngineConfig;
import htre.engine.ClaimProcessor;
import htre.model.Claim;
import htre.model.ClaimType;
import htre.model.Quarter;
import htre.reload.HotReloader;
import htre.rules.RuleStore;
import htre.rules.draft.RuleDrafter;
import htre.store.RegistryHolder;
import htre.store.TableLoader;
import htre.store.TableSet;
import htre.store.VersionRegistry;
import htre.stream.ClaimReader;
import htre.tables.Snapshots;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.stream.Stream;

/** Everything the web page works on: the claim files, the tables in use, the custom rules and the running stream. */
final class Workspace implements AutoCloseable {

    private static final int LOG_LINES = 50;

    /**
     * @param demo whether the tables and claims are made up
     * @param quarters loaded at the start, and again after a reset
     */
    record Folders(boolean demo, Path tables, Path claims, Path rules, List<Quarter> quarters) {
    }

    final EngineConfig config;
    final Folders folders;
    final RegistryHolder registry;
    final RuleStore rules;
    final RuleDrafter drafter;
    /** Records why each rule fired or not, for the claim inspector. */
    final ClaimProcessor tracing;
    final ClaimProcessor processor;
    private final TableLoader loader;
    private final Snapshots snapshots;
    private final VersionRegistry atStart;
    private final HotReloader reloader;
    private final Deque<String> log = new ArrayDeque<>();
    private StreamRun stream;
    /** The tables of the last comparison. Kept apart, so that a comparison never changes the tables in use. */
    private VersionRegistry compared = VersionRegistry.empty();

    Workspace(EngineConfig config, Folders folders) throws IOException {
        this.config = config;
        this.folders = folders;
        this.snapshots = new Snapshots(folders.tables());
        this.loader = new TableLoader(snapshots);
        this.atStart = loader.loadAll(folders.quarters());
        this.rules = new RuleStore(folders.rules());
        this.registry = new RegistryHolder(atStart.withCustomRules(rules.compileActive()));
        this.reloader = new HotReloader(loader, registry, this::log);
        this.drafter = new RuleDrafter(config.gemini(), config.ollama());
        this.tracing = new ClaimProcessor(config, true);
        this.processor = new ClaimProcessor(config, false);
        log("loaded " + folders.quarters());
    }

    void log(String message) {
        synchronized (log) {
            log.addLast(LocalTime.now().truncatedTo(ChronoUnit.SECONDS) + "  " + message);
            if (log.size() > LOG_LINES) {
                log.removeFirst();
            }
        }
    }

    /** Newest first. */
    List<String> logLines() {
        synchronized (log) {
            return List.copyOf(log.reversed());
        }
    }

    // --- Claim files

    /** Names of the claim files, smallest first. */
    List<String> claimFiles() throws IOException {
        if (!Files.isDirectory(folders.claims())) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(folders.claims())) {
            return files.filter(f -> f.toString().endsWith(".tsv"))
                    .sorted((a, b) -> Long.compare(a.toFile().length(), b.toFile().length()))
                    .map(f -> f.getFileName().toString()).toList();
        }
    }

    /** Opens a file by its listed name, so that a request cannot reach any other file. */
    ClaimReader open(String name) throws IOException {
        if (name == null || !claimFiles().contains(name)) {
            throw new ApiException("there is no claim file " + name);
        }
        return new ClaimReader(folders.claims().resolve(name));
    }

    /** @return null if the file has no such claim */
    Claim findClaim(String file, String claimId) throws IOException {
        try (ClaimReader reader = open(file)) {
            for (List<Claim> next = reader.nextClaims(); !next.isEmpty(); next = reader.nextClaims()) {
                for (Claim claim : next) {
                    if (claim.id().equals(claimId)) {
                        return claim;
                    }
                }
            }
        }
        return null;
    }

    // --- Tables

    List<Quarter> inUse() {
        return registry.get().all().stream().map(TableSet::quarter).distinct().sorted().toList();
    }

    List<Quarter> available() throws IOException {
        return snapshots.quarters(ClaimType.PRA);
    }

    void load(Quarter quarter) throws IOException {
        if (!available().contains(quarter)) {
            throw new ApiException("there are no tables for " + quarter);
        }
        reloader.load(quarter);
    }

    synchronized void resetTables() {
        if (stream != null && stream.running()) {
            throw new ApiException("stop the stream before you reset the tables");
        }
        registry.setTables(atStart);
        log("back to " + inUse());
    }

    /** Both quarters, from the tables in use or else from disk. */
    synchronized VersionRegistry tablesFor(Quarter from, Quarter to) throws IOException {
        VersionRegistry result = VersionRegistry.empty();
        for (Quarter quarter : List.of(from, to)) {
            if (!available().contains(quarter)) {
                throw new ApiException("there are no tables for " + quarter);
            }
            for (ClaimType type : ClaimType.values()) {
                TableSet tables = registry.get().find(type, quarter.firstDay());
                if (tables == null) {
                    tables = compared.find(type, quarter.firstDay());
                }
                result = result.with(tables == null ? loader.load(type, quarter) : tables);
            }
        }
        compared = result;
        return result;
    }

    // --- Stream

    synchronized StreamRun stream() {
        return stream;
    }

    /** @param rate lines per second, or 0 for as fast as possible */
    synchronized void startStream(String file, int rate) throws IOException {
        if (stream != null && stream.running()) {
            throw new ApiException("a stream is already running");
        }
        if (rate < 0) {
            throw new ApiException("the rate must not be negative");
        }
        stream = new StreamRun(file, rate, open(file), processor, registry, config.threads());
        stream.start();
        log("stream of " + file + " started");
    }

    synchronized void stopStream() {
        if (stream != null) {
            stream.stop();
        }
    }

    // --- Rules

    /** Puts the active versions into use for the next claim. */
    synchronized void useActiveRules() throws IOException {
        registry.setCustomRules(rules.compileActive());
        log("active custom rules: " + registry.get().customRules().stream().map(r -> r.ruleId()).toList());
    }

    @Override
    public void close() {
        stopStream();
        reloader.close();
    }
}
