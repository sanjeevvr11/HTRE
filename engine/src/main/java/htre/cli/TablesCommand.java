package htre.cli;

import htre.config.EngineConfig;
import htre.model.ClaimType;
import htre.model.Quarter;
import htre.store.TableLoader;
import htre.store.TableSet;
import htre.store.VersionRegistry;
import htre.tables.MueTable;
import htre.tables.PtpTable;
import htre.tables.RawTables;
import htre.tables.Snapshots;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/** {@code htre tables build} and {@code htre tables info}. */
final class TablesCommand {

    static final String USAGE = """
              tables build [--raw DIR] [--tables DIR]   turn raw CMS files into snapshots
              tables info  [--tables DIR]               load every snapshot, show row counts and memory
            """;

    private static final Path DEFAULT_RAW = Path.of("data", "raw");

    private final PrintStream out;

    TablesCommand(PrintStream out) {
        this.out = out;
    }

    /** @param args what follows "tables" */
    void run(List<String> args) throws IOException {
        String action = args.isEmpty() ? "" : args.getFirst();
        Path raw = DEFAULT_RAW;
        Path tables = null;
        for (int i = 1; i < args.size(); i += 2) {
            String option = args.get(i);
            if (i + 1 == args.size()) {
                throw new UsageException(option + " needs a value");
            }
            Path value = Path.of(args.get(i + 1));
            if (option.equals("--tables")) {
                tables = value;
            } else if (option.equals("--raw") && action.equals("build")) {
                raw = value;
            } else {
                throw new UsageException("unknown option " + option);
            }
        }
        switch (action) {
            case "build" -> build(new RawTables(raw), raw, tables != null ? tables : config().tablesDir());
            case "info" -> info(tables != null ? tables : config().tablesDir());
            default -> throw new UsageException("expected 'tables build' or 'tables info'");
        }
    }

    private static EngineConfig config() throws IOException {
        if (!Files.exists(EngineConfig.DEFAULT_FILE)) {
            throw new IOException("cannot find " + EngineConfig.DEFAULT_FILE + ". Run htre from the repo root");
        }
        return EngineConfig.read(EngineConfig.DEFAULT_FILE);
    }

    private void build(RawTables raw, Path rawFolder, Path tablesFolder) throws IOException {
        Snapshots snapshots = new Snapshots(tablesFolder);
        long start = System.nanoTime();
        int built = 0;
        row("%-16s %11s %11s %11s %11s %8s", "table", "source rows", "indicator 9", "not active", "kept", "seconds");
        for (ClaimType claimType : ClaimType.values()) {
            for (Quarter quarter : raw.quarters(claimType)) {
                long tableStart = System.nanoTime();
                PtpTable ptp = raw.readPtp(claimType, quarter);
                snapshots.write(ptp);
                PtpTable.Counts counts = ptp.counts();
                row("%-16s %,11d %,11d %,11d %,11d %8.1f", ptp.version(), counts.sourceRows(), counts.notApplicable(),
                        counts.outsideQuarter(), ptp.size(), seconds(tableStart));

                tableStart = System.nanoTime();
                MueTable mue = raw.readMue(claimType, quarter);
                snapshots.write(mue);
                row("%-16s %,11d %11s %11s %,11d %8.1f", mue.version(), mue.size(), "", "", mue.size(),
                        seconds(tableStart));
                built += 2;
            }
        }
        if (built == 0) {
            throw new IOException("no tables under " + rawFolder + ". Run 'python tools/download.py' first");
        }
        row("%n%d snapshots written to %s in %.1f s", built, tablesFolder, seconds(start));
        row("\"not active\" rows start after the quarter or were deleted before it, so they cannot fire in it.");
    }

    private void info(Path tablesFolder) throws IOException {
        Snapshots snapshots = new Snapshots(tablesFolder);
        TreeSet<Quarter> quarters = new TreeSet<>();
        for (ClaimType claimType : ClaimType.values()) {
            quarters.addAll(snapshots.quarters(claimType));
        }
        if (quarters.isEmpty()) {
            throw new IOException("no snapshots in " + tablesFolder + ". Run 'htre tables build' first");
        }
        long start = System.nanoTime();
        VersionRegistry registry = new TableLoader(snapshots).loadAll(quarters);
        double loadSeconds = seconds(start);

        long total = 0;
        row("%-16s %11s %11s %10s %10s  %s", "table", "source rows", "kept", "file MB", "memory MB", "valid for");
        for (TableSet tables : registry.all()) {
            PtpTable ptp = tables.ptp();
            MueTable mue = tables.mue();
            String validFor = tables.quarter().firstDay() + " to " + tables.quarter().lastDay();
            row("%-16s %,11d %,11d %10.1f %10.1f  %s", ptp.version(), ptp.counts().sourceRows(), ptp.size(),
                    megabytes(Files.size(snapshots.file(ptp.version()))), megabytes(ptp.memoryBytes()), validFor);
            row("%-16s %,11d %,11d %10.1f %10.1f  %s", mue.version(), mue.size(), mue.size(),
                    megabytes(Files.size(snapshots.file(mue.version()))), megabytes(mue.memoryBytes()), validFor);
            total += ptp.memoryBytes() + mue.memoryBytes();
        }
        row("%n%d tables loaded in %.1f s, about %.0f MB in memory", registry.all().size() * 2, loadSeconds,
                megabytes(total));
    }

    private void row(String format, Object... values) {
        out.printf(Locale.ROOT, format + "%n", values);
    }

    private static double seconds(long startNanos) {
        return (System.nanoTime() - startNanos) / 1e9;
    }

    private static double megabytes(long bytes) {
        return bytes / 1e6;
    }
}
