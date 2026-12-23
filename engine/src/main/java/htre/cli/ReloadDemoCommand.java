package htre.cli;

import htre.config.EngineConfig;
import htre.engine.ClaimProcessor;
import htre.model.ClaimType;
import htre.model.Quarter;
import htre.reload.HotReloader;
import htre.store.RegistryHolder;
import htre.store.TableLoader;
import htre.store.VersionRegistry;
import htre.stream.ClaimReader;
import htre.stream.Pipeline;
import htre.stream.RunCounts;
import htre.stream.RunListener;
import htre.tables.Snapshots;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

/**
 * {@code htre reload-demo}: streams claims at a steady rate and loads a new quarter in the middle. Then it proves the
 * results: each line must equal a run with only the old tables or, for the new quarter, a run with all of them.
 */
final class ReloadDemoCommand {

    static final String USAGE = """
              reload-demo --in FILE [--load 2027Q1]     load a quarter while claims are streaming, then check the results
                  [--rate 100000] [--load-after SECONDS] [--quarters 2026Q1,2026Q2] [--threads N] [--tables DIR]
                  [--config FILE]
            """;

    private static final int DEFAULT_RATE = 100_000;
    private static final int DEFAULT_LOAD_AFTER_SECONDS = 3;

    private final PrintStream out;

    ReloadDemoCommand(PrintStream out) {
        this.out = out;
    }

    /** @param args what follows "reload-demo" */
    void run(List<String> args) throws IOException {
        Options options = Options.parse(args, Set.of("--in", "--load", "--rate", "--load-after", "--quarters",
                "--threads", "--tables", "--config"), Set.of());
        Path input = options.required("--in");
        int rate = options.positive("--rate", DEFAULT_RATE);
        int loadAfter = options.positive("--load-after", DEFAULT_LOAD_AFTER_SECONDS);
        EngineConfig config = options.config();
        int threads = options.positive("--threads", config.threads());
        List<Quarter> preload = options.quarters("--quarters", config.preloadQuarters());
        Snapshots snapshots = new Snapshots(options.path("--tables", config.tablesDir()));
        Quarter added = quarterToLoad(options, snapshots, preload);

        TableLoader loader = new TableLoader(snapshots);
        RegistryHolder registry = new RegistryHolder(loader.loadAll(preload));
        VersionRegistry before = registry.get();
        ClaimProcessor processor = new ClaimProcessor(config, false);
        line("tables in use: %s. %s will be loaded after %d s", preload, added, loadAfter);

        Path folder = Files.createTempDirectory("htre-reload");
        try {
            Path streamed = folder.resolve("streamed.jsonl");
            Demo demo;
            RunCounts counts;
            try (HotReloader reloader = new HotReloader(loader, registry, message -> line("        >> %s", message));
                    ClaimReader reader = new ClaimReader(input);
                    OutputStream results = new BufferedOutputStream(Files.newOutputStream(streamed))) {
                demo = new Demo(reloader, added, rate, loadAfter);
                line("%n  time    lines in   lines out    lines/s   %s checked   %s without table", added, added);
                counts = new Pipeline(processor, registry, threads).run(reader, results, demo);
                demo.finish(counts);
            }
            report(counts);

            Path onlyOld = folder.resolve("old.jsonl");
            Path all = folder.resolve("all.jsonl");
            write(new Pipeline(processor, () -> before, threads), input, onlyOld);
            write(new Pipeline(processor, registry, threads), input, all);
            boolean correct = compare(streamed, onlyOld, all, added);
            if (!counts.balanced() || !correct) {
                throw new IOException("the reload lost lines or changed results that it must not change");
            }
        } finally {
            for (String name : List.of("streamed.jsonl", "old.jsonl", "all.jsonl")) {
                Files.deleteIfExists(folder.resolve(name));
            }
            Files.delete(folder);
        }
    }

    /** The one given, or else the newest quarter that has snapshots and is not in use yet. */
    private static Quarter quarterToLoad(Options options, Snapshots snapshots, List<Quarter> preload)
            throws IOException {
        if (options.has("--load")) {
            List<Quarter> given = options.quarters("--load", List.of());
            if (given.size() != 1 || preload.contains(given.getFirst())) {
                throw new UsageException("--load needs one quarter that is not in use yet");
            }
            return given.getFirst();
        }
        return snapshots.quarters(ClaimType.PRA).stream().filter(q -> !preload.contains(q))
                .reduce((older, newer) -> newer)
                .orElseThrow(() -> new IOException("there is no further quarter to load. Run 'htre tables build'"));
    }

    /** Holds the stream at the chosen rate, starts the load on time, and prints a row every second. */
    private final class Demo implements RunListener {

        private final HotReloader reloader;
        private final Quarter added;
        private final int rate;
        private final int loadAfter;
        private final long start = System.nanoTime();
        private CompletableFuture<HotReloader.Loaded> load;
        private int nextRow = 1;
        private double lastTime;
        private long lastLines;

        Demo(HotReloader reloader, Quarter added, int rate, int loadAfter) {
            this.reloader = reloader;
            this.added = added;
            this.rate = rate;
            this.loadAfter = loadAfter;
        }

        @Override
        public boolean beforeRead(RunCounts soFar) throws InterruptedException {
            if (load == null && time() >= loadAfter) {
                load = reloader.load(added);
            }
            double ahead = (double) soFar.linesIn() / rate - time();
            if (ahead > 0) {
                Thread.sleep((long) (ahead * 1000));
            }
            return true;
        }

        @Override
        public void afterWrite(RunCounts soFar) {
            if (time() >= nextRow) {
                nextRow = (int) time() + 1;
                row(soFar);
            }
        }

        void finish(RunCounts counts) throws IOException {
            row(counts);
            if (load == null) {
                throw new IOException("the claims ended before " + added + " was loaded. Use a lower --rate");
            }
            boolean inTime = load.isDone();
            try {
                load.get();
            } catch (ExecutionException e) {
                throw new IOException("could not load " + added, e.getCause());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("the demo was interrupted", e);
            }
            if (!inTime) {
                throw new IOException("the claims ended while " + added + " was loading. Use a lower --rate");
            }
        }

        private void row(RunCounts counts) {
            long checked = 0;
            long withoutTable = 0;
            for (var entry : counts.byTables().entrySet()) {
                if (entry.getKey().quarter().equals(added)) {
                    checked += entry.getValue().checked();
                    withoutTable += entry.getValue().withoutTable();
                }
            }
            double now = time();
            line("%5.1f s %,11d %,11d %,10.0f %,16d %,22d", now, counts.linesIn(), counts.linesOut(),
                    (counts.linesOut() - lastLines) / (now - lastTime), checked, withoutTable);
            lastTime = now;
            lastLines = counts.linesOut();
        }

        private double time() {
            return (System.nanoTime() - start) / 1e9;
        }
    }

    private void report(RunCounts counts) {
        line("%nclaims in %,d, out %,d", counts.claimsIn(), counts.claimsOut());
        line("lines  in %,d, out %,d%n", counts.linesIn(), counts.linesOut());
        line("%-14s %12s %15s", "tables", "checked", "without table");
        counts.byTables().forEach((tables, lines) ->
                line("%-14s %,12d %,15d", tables, lines.checked(), lines.withoutTable()));
    }

    private static void write(Pipeline pipeline, Path input, Path output) throws IOException {
        try (ClaimReader reader = new ClaimReader(input);
                OutputStream results = new BufferedOutputStream(Files.newOutputStream(output))) {
            pipeline.run(reader, results);
        }
    }

    /** Compares the streamed results, line by line, with a run on the old tables and a run on all tables. */
    private boolean compare(Path streamed, Path onlyOld, Path all, Quarter added) throws IOException {
        long unaffected = 0;
        long beforeSwap = 0;
        long afterSwap = 0;
        long wrong = 0;
        try (BufferedReader actual = Files.newBufferedReader(streamed);
                BufferedReader old = Files.newBufferedReader(onlyOld);
                BufferedReader latest = Files.newBufferedReader(all)) {
            for (String line = actual.readLine(); line != null; line = actual.readLine()) {
                String oldLine = old.readLine();
                String newLine = latest.readLine();
                boolean sameForBoth = oldLine != null && oldLine.equals(newLine);
                if (sameForBoth && line.equals(oldLine)) {
                    unaffected++;
                } else if (!sameForBoth && line.equals(oldLine) && line.contains("\"NO_TABLE_VERSION\"")) {
                    beforeSwap++;
                } else if (!sameForBoth && line.equals(newLine)) {
                    afterSwap++;
                } else {
                    wrong++;
                }
            }
            wrong += old.lines().count() + latest.lines().count();
        }
        line("%ncompared with a run on the old tables and a run on all tables:");
        line("  %,11d lines outside %s, the same in both runs and here", unaffected, added);
        line("  %,11d lines of %s checked before the swap: NO_TABLE_VERSION", beforeSwap, added);
        line("  %,11d lines of %s checked after the swap: real results", afterSwap, added);
        line("  %,11d wrong lines", wrong);
        return wrong == 0 && beforeSwap > 0 && afterSwap > 0;
    }

    private void line(String format, Object... values) {
        out.printf(Locale.ROOT, format + "%n", values);
    }
}
