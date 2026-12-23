package htre.cli;

import htre.config.EngineConfig;
import htre.engine.ClaimProcessor;
import htre.model.Claim;
import htre.model.Quarter;
import htre.store.TableLoader;
import htre.store.VersionRegistry;
import htre.stream.ClaimReader;
import htre.stream.Pipeline;
import htre.stream.RunCounts;
import htre.tables.Snapshots;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/** {@code htre bench}: times whole runs and the checks alone. Both do the real PTP and MUE checks. */
final class BenchCommand {

    static final String USAGE = """
              bench --in FILE [--runs 5]                time whole runs, and the checks alone
                  [--quarters 2026Q1,2026Q2] [--threads N] [--tables DIR] [--config FILE]
              bench --made-up [--runs 5]                the same without CMS files: made-up tables and claims
                  [--quarters 2026Q1,2026Q2] [--threads N] [--config FILE]            of the same size
            """;

    private static final int DEFAULT_RUNS = 5;

    private final PrintStream out;
    private final MadeUpData.Size size;

    BenchCommand(PrintStream out) {
        this(out, MadeUpData.Size.LIKE_CMS);
    }

    BenchCommand(PrintStream out, MadeUpData.Size size) {
        this.out = out;
        this.size = size;
    }

    /** @param args what follows "bench" */
    void run(List<String> args) throws IOException {
        Options options = Options.parse(args,
                Set.of("--in", "--runs", "--quarters", "--threads", "--tables", "--config"), Set.of("--made-up"));
        if (!options.has("--made-up")) {
            EngineConfig config = options.config();
            measure(options, config, options.required("--in"), options.path("--tables", config.tablesDir()));
            return;
        }
        if (options.has("--in") || options.has("--tables")) {
            throw new UsageException("--made-up brings its own claims and tables, so leave out --in and --tables");
        }
        EngineConfig config = options.config();
        Path folder = Files.createTempDirectory("htre-bench");
        try {
            line("MADE-UP DATA: tables and claims of the same size as the CMS ones, with random codes and edits");
            line("writing them to a temporary folder ...");
            Path claims = folder.resolve("claims_made_up.tsv");
            new MadeUpData(size).write(folder, claims, options.quarters("--quarters", config.preloadQuarters()));
            measure(options, config, claims, folder);
        } finally {
            deleteFolder(folder);
        }
    }

    private void measure(Options options, EngineConfig config, Path input, Path tables) throws IOException {
        int runs = options.positive("--runs", DEFAULT_RUNS);
        int threads = options.positive("--threads", config.threads());
        List<Quarter> quarters = options.quarters("--quarters", config.preloadQuarters());

        line("machine: %s", machine());
        line("input:   %s, %.1f MB, on %d threads", input, Files.size(input) / 1e6, threads);
        long start = System.nanoTime();
        VersionRegistry registry = new TableLoader(new Snapshots(tables))
                .loadAll(quarters);
        line("tables:  %s, %d tables loaded in %.2f s", quarters, registry.all().size() * 2, seconds(start));
        Pipeline pipeline = new Pipeline(new ClaimProcessor(config, false), () -> registry, threads);

        Path output = Files.createTempFile("htre-bench", ".jsonl");
        try {
            wholeRuns(pipeline, input, output, runs, !options.has("--made-up"));
        } finally {
            Files.delete(output);
        }
        checksOnly(pipeline, input, runs);
    }

    private void wholeRuns(Pipeline pipeline, Path input, Path output, int runs, boolean sinceStartToo)
            throws IOException {
        line("%nend to end: read the file, check every line, write every result to disk");
        List<Double> times = new ArrayList<>();
        RunCounts counts = null;
        String firstHash = null;
        for (int run = 1; run <= runs; run++) {
            long start = System.nanoTime();
            try (ClaimReader reader = new ClaimReader(input);
                    OutputStream results = new BufferedOutputStream(Files.newOutputStream(output))) {
                counts = pipeline.run(reader, results);
            }
            times.add(seconds(start));
            timed(run, times.getLast(), counts);
            if (run == 1 && sinceStartToo) {
                double sinceStart = (System.currentTimeMillis()
                        - ManagementFactory.getRuntimeMXBean().getStartTime()) / 1e3;
                line("         %.2f s since the program started, with Java startup and table loading", sinceStart);
            }
            String hash = sha256(output);
            if (!counts.balanced() || (firstHash != null && !firstHash.equals(hash))) {
                throw new IOException("run " + run + " lost lines or gave other results than run 1");
            }
            firstHash = hash;
        }
        summary(times, counts);
        line("  lines in %,d, out %,d; PTP edits %,d, MUE edits %,d, bypassed %,d", counts.linesIn(), counts.linesOut(),
                counts.ptpEdits(), counts.mueEdits(), counts.bypasses());
        line("  every run wrote the same results: sha256 %s", firstHash);
    }

    private void checksOnly(Pipeline pipeline, Path input, int runs) throws IOException {
        line("%nchecks only: claims already in memory, results counted but not written");
        List<List<Claim>> claims;
        try (ClaimReader reader = new ClaimReader(input)) {
            claims = Pipeline.readAll(reader);
        }
        List<Double> times = new ArrayList<>();
        RunCounts counts = null;
        for (int run = 1; run <= runs; run++) {
            long start = System.nanoTime();
            counts = pipeline.checkOnly(claims);
            times.add(seconds(start));
            timed(run, times.getLast(), counts);
        }
        summary(times, counts);
    }

    private void timed(int run, double seconds, RunCounts counts) {
        line("  run %d  %.2f s  %,.0f lines/s", run, seconds, counts.linesOut() / seconds);
    }

    private void summary(List<Double> times, RunCounts counts) {
        List<Double> sorted = times.stream().sorted().toList();
        double median = sorted.get(sorted.size() / 2);
        line("  median %.2f s  %,.0f lines/s", median, counts.linesOut() / median);
    }

    private static String machine() throws IOException {
        Runtime runtime = Runtime.getRuntime();
        return String.format(Locale.ROOT, "%s, %d logical cores, %s %s, Java %s, max heap %.1f GB", processorName(),
                runtime.availableProcessors(), System.getProperty("os.name"), System.getProperty("os.arch"),
                Runtime.version(), runtime.maxMemory() / 1e9);
    }

    /** Java does not know the processor's name, so this asks the system and does without if that fails. */
    private static String processorName() throws IOException {
        Path cpuInfo = Path.of("/proc/cpuinfo");
        if (Files.exists(cpuInfo)) {
            for (String line : Files.readAllLines(cpuInfo)) {
                if (line.startsWith("model name")) {
                    return line.substring(line.indexOf(':') + 1).strip();
                }
            }
        } else if (System.getProperty("os.name").startsWith("Mac")) {
            Process sysctl = new ProcessBuilder("sysctl", "-n", "machdep.cpu.brand_string").start();
            String name = new String(sysctl.getInputStream().readAllBytes()).strip();
            if (!name.isEmpty()) {
                return name;
            }
        }
        String windowsName = System.getenv("PROCESSOR_IDENTIFIER");
        return windowsName != null ? windowsName : "unknown processor";
    }

    /** The folder is flat. */
    private static void deleteFolder(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.toList()) {
                Files.delete(file);
            }
        }
        Files.delete(folder);
    }

    private static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new DigestInputStream(Files.newInputStream(file), digest)) {
                in.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // Every Java has SHA-256.
        }
    }

    private void line(String format, Object... values) {
        out.printf(Locale.ROOT, format + "%n", values);
    }

    private static double seconds(long startNanos) {
        return (System.nanoTime() - startNanos) / 1e9;
    }
}
