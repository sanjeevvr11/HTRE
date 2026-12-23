package htre.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.config.EngineConfig;
import htre.engine.ClaimProcessor;
import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.Quarter;
import htre.release.CmsChangeLists;
import htre.release.MueChange;
import htre.release.PtpChange;
import htre.release.QuarterDiff;
import htre.release.ReleaseJson;
import htre.release.Replay;
import htre.store.TableLoader;
import htre.store.VersionRegistry;
import htre.stream.ClaimReader;
import htre.tables.Snapshots;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** {@code htre diff}: what a new quarter changes, in the tables and on real claims. */
final class DiffCommand {

    static final String USAGE = """
              diff --from 2026Q4 --to 2027Q1            what changes from one quarter to the next
                  [--in FILE]                           check these claims with both and show what changes
                  [--out FILE]                          write every change as JSON
                  [--changes DIR] [--tables DIR] [--config FILE]
            """;

    private static final Path CHANGES = Path.of("data", "raw", "changes");
    private static final int TOP_RULES = 10;

    private final PrintStream out;

    DiffCommand(PrintStream out) {
        this.out = out;
    }

    /** @param args what follows "diff" */
    void run(List<String> args) throws IOException {
        Options options = Options.parse(args,
                Set.of("--from", "--to", "--in", "--out", "--changes", "--tables", "--config"), Set.of());
        Quarter from = quarter(options, "--from");
        Quarter to = quarter(options, "--to");
        if (from.compareTo(to) >= 0) {
            throw new UsageException("--from must be an earlier quarter than --to");
        }
        EngineConfig config = options.config();
        Path changes = options.path("--changes", CHANGES).resolve(to.toString());
        VersionRegistry tables = new TableLoader(new Snapshots(options.path("--tables", config.tablesDir())))
                .loadAll(List.of(from, to));

        ObjectNode report = new ObjectMapper().createObjectNode();
        ArrayNode reports = report.putArray("diffs");
        List<QuarterDiff> diffs = new ArrayList<>();
        for (ClaimType claimType : ClaimType.values()) {
            QuarterDiff diff = QuarterDiff.between(tables.find(claimType, from.firstDay()),
                    tables.find(claimType, to.firstDay()));
            diffs.add(diff);
            // CMS lists changes against the quarter just before.
            List<CmsChangeLists.Comparison> comparisons = Quarter.of(to.firstDay().minusDays(1)).equals(from)
                    ? CmsChangeLists.compare(diff, changes) : List.of();
            reports.add(ReleaseJson.write(diff, comparisons));
            print(diff, comparisons);
        }
        if (options.has("--in")) {
            try (ClaimReader reader = new ClaimReader(options.required("--in"))) {
                Replay.Impact impact = Replay.run(reader, new ClaimProcessor(config, false), tables, from, to);
                report.set("replay", ReleaseJson.write(impact));
                print(impact);
            }
        }
        if (options.has("--out")) {
            Path file = options.required("--out");
            Files.writeString(file, report.toPrettyString() + "\n");
            line("every change is in %s", file);
        }
    }

    private static Quarter quarter(Options options, String name) {
        if (!options.has(name)) {
            throw new UsageException(name + " is missing");
        }
        List<Quarter> quarters = options.quarters(name, List.of());
        if (quarters.size() != 1) {
            throw new UsageException(name + " takes one quarter");
        }
        return quarters.getFirst();
    }

    private void print(QuarterDiff diff, List<CmsChangeLists.Comparison> comparisons) {
        line("%s, %s to %s", diff.claimType(), diff.from(), diff.to());
        line("  PTP pairs: %,d added, %,d deleted, %,d with another modifier indicator",
                diff.count(PtpChange.Kind.ADDED), diff.count(PtpChange.Kind.DELETED),
                diff.count(PtpChange.Kind.INDICATOR));
        line("    %,d of the added pairs are a deleted pair with its columns swapped", diff.swapped());
        line("  MUE codes: %,d added, %,d deleted, %,d with another value, %,d with another MAI, %,d with both",
                diff.count(MueChange.Kind.ADDED), diff.count(MueChange.Kind.DELETED),
                diff.count(MueChange.Kind.VALUE), diff.count(MueChange.Kind.MAI),
                diff.count(MueChange.Kind.VALUE_AND_MAI));
        for (CmsChangeLists.Comparison c : comparisons) {
            line("  CMS list of %s: %s", c.list(), c.same() ? String.format(Locale.ROOT, "same %,d entries", c.cms())
                    : String.format(Locale.ROOT, "%,d entries, %,d are only ours and %,d only theirs", c.cms(),
                            c.onlyOurs(), c.onlyCms()));
        }
    }

    private void print(Replay.Impact impact) {
        line("%,d claims with %,d lines, checked as if they were in %s and in %s", impact.claims(), impact.lines(),
                impact.from(), impact.to());
        line("  claims with a changed line: %,d", impact.claimsChanged());
        impact.totals().forEach((kind, total) -> line("  %-18s %,8d lines, $%,.2f paid",
                kind.name().toLowerCase(Locale.ROOT).replace('_', ' ') + ":", total.lines(),
                total.paidCents() / 100.0));
        if (!impact.rules().isEmpty()) {
            line("rules that change the most lines:");
        }
        impact.rules().stream().limit(TOP_RULES).forEach(rule ->
                line("  %-16s starts on %,d, stops on %,d", rule.ruleId(), rule.started(), rule.stopped()));
        if (!impact.examples().isEmpty()) {
            line("examples:");
        }
        for (Replay.Example e : impact.examples()) {
            line("  %s line %d, %s %s, units %d, paid $%.2f: %s -> %s", e.claim().id(), e.line().lineNo(),
                    e.claim().type(), Hcpcs.decode(e.line().hcpcs()), e.line().units(), e.line().paidCents() / 100.0,
                    e.before(), e.after());
        }
    }

    private void line(String format, Object... values) {
        out.printf(Locale.ROOT, format + "%n", values);
    }
}
