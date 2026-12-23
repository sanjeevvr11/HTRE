package htre.cli;

import htre.config.EngineConfig;
import htre.engine.ClaimProcessor;
import htre.model.Quarter;
import htre.store.TableLoader;
import htre.store.VersionRegistry;
import htre.stream.ClaimReader;
import htre.stream.Pipeline;
import htre.stream.RunCounts;
import htre.tables.Snapshots;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** {@code htre run}: checks a claim file and writes one JSON result per claim line. */
final class RunCommand {

    static final String USAGE = """
              run --in FILE --out FILE [--trace]        check a claim file, write one JSON result per line
                  [--quarters 2026Q1,2026Q2] [--threads N] [--tables DIR] [--config FILE]
            """;

    private final PrintStream out;

    RunCommand(PrintStream out) {
        this.out = out;
    }

    /** @param args what follows "run" */
    void run(List<String> args) throws IOException {
        Options options = Options.parse(args,
                Set.of("--in", "--out", "--quarters", "--threads", "--tables", "--config"), Set.of("--trace"));
        Path input = options.required("--in");
        Path output = options.required("--out");
        EngineConfig config = config(options.path("--config", EngineConfig.DEFAULT_FILE));
        int threads = options.has("--threads") ? threads(options.get("--threads")) : config.threads();
        List<Quarter> quarters = options.has("--quarters") ? quarters(options.get("--quarters"))
                : config.preloadQuarters();

        try (ClaimReader reader = new ClaimReader(input)) {
            long start = System.nanoTime();
            Snapshots snapshots = new Snapshots(options.path("--tables", config.tablesDir()));
            VersionRegistry registry = new TableLoader(snapshots).loadAll(quarters);
            line("%d tables loaded in %.1f s: %s", registry.all().size() * 2, seconds(start), quarters);

            start = System.nanoTime();
            Pipeline pipeline = new Pipeline(new ClaimProcessor(config, options.has("--trace")), () -> registry,
                    threads);
            RunCounts counts;
            try (OutputStream results = new BufferedOutputStream(Files.newOutputStream(output))) {
                counts = pipeline.run(reader, results);
            }
            report(counts, seconds(start), threads);
            if (!counts.balanced()) {
                throw new IOException("lines in and out differ, so " + output + " is incomplete");
            }
        }
    }

    static EngineConfig config(Path file) throws IOException {
        if (!Files.exists(file)) {
            throw new IOException("cannot find " + file + ". Run htre from the repo root");
        }
        return EngineConfig.read(file);
    }

    private static int threads(String text) {
        try {
            int threads = Integer.parseInt(text);
            if (threads > 0) {
                return threads;
            }
        } catch (NumberFormatException e) {
            // Reported below.
        }
        throw new UsageException("--threads must be 1 or more");
    }

    private static List<Quarter> quarters(String text) {
        List<Quarter> quarters = new ArrayList<>();
        for (String quarter : text.split(",")) {
            try {
                quarters.add(Quarter.parse(quarter));
            } catch (IllegalArgumentException e) {
                throw new UsageException(e.getMessage());
            }
        }
        return quarters;
    }

    private void report(RunCounts counts, double seconds, int threads) {
        line("claims in %,d, out %,d", counts.claimsIn(), counts.claimsOut());
        line("lines  in %,d, out %,d", counts.linesIn(), counts.linesOut());
        line("  PASS %,d, EDIT %,d, NO_TABLE_VERSION %,d", counts.linesPassed(), counts.linesWithEdits(),
                counts.linesWithoutTable());
        line("edits: PTP %,d, MUE %,d; PTP edits bypassed by a modifier: %,d", counts.ptpEdits(), counts.mueEdits(),
                counts.bypasses());
        line("read, checked and written in %.2f s on %d threads", seconds, threads);
    }

    private void line(String format, Object... values) {
        out.printf(Locale.ROOT, format + "%n", values);
    }

    private static double seconds(long startNanos) {
        return (System.nanoTime() - startNanos) / 1e9;
    }
}
