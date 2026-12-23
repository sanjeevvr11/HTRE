package htre.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import htre.config.EngineConfig;
import htre.engine.ClaimProcessor;
import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.Hcpcs;
import htre.model.Modifiers;
import htre.rules.CompiledRule;
import htre.rules.ImpactSimulator;
import htre.rules.Rule;
import htre.rules.RuleAnalyzer;
import htre.rules.RuleAnalyzer.Finding;
import htre.rules.RuleFormatException;
import htre.rules.RuleJson;
import htre.rules.RuleStore;
import htre.rules.RuleStore.History;
import htre.rules.RuleStore.Version;
import htre.rules.draft.RuleDrafter;
import htre.stream.ClaimReader;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Set;

/** {@code htre rules}: write, check, try out and publish custom rules. */
final class RulesCommand {

    static final String USAGE = """
              rules draft "TEXT" [--id ID]              turn plain language into a draft rule and save it
              rules save FILE                           save a rule from a JSON file as a new draft version
              rules list                                all rules
              rules show ID                             every version and change of a rule
              rules check [ID]                          find conflicts, duplicates and rules that never fire
              rules simulate ID --in FILE [--version N] what a rule would do to these claims
              rules publish ID [--version N]            make a version active, the latest by default
              rules retire ID                           switch a rule off
                  all: [--rules DIR] [--config FILE]
            """;

    private final PrintStream out;

    RulesCommand(PrintStream out) {
        this.out = out;
    }

    /** @param args what follows "rules" */
    void run(List<String> args) throws IOException {
        if (args.isEmpty()) {
            throw new UsageException("rules needs a subcommand");
        }
        List<String> rest = new ArrayList<>(args.subList(1, args.size()));
        String subject = rest.isEmpty() || rest.getFirst().startsWith("--") ? null : rest.removeFirst();
        Set<String> known = switch (args.getFirst()) {
            case "draft" -> Set.of("--rules", "--config", "--id");
            case "simulate" -> Set.of("--rules", "--config", "--version", "--in");
            case "publish" -> Set.of("--rules", "--config", "--version");
            default -> Set.of("--rules", "--config");
        };
        Options options = Options.parse(rest, known, Set.of());
        EngineConfig config = options.config();
        RuleStore store = new RuleStore(options.path("--rules", config.rulesDir()));
        try {
            switch (args.getFirst()) {
                case "draft" -> draft(store, config, needed(subject, "a text"), options.get("--id"));
                case "save" -> save(store, needed(subject, "a file"));
                case "list" -> list(store);
                case "show" -> show(store.get(needed(subject, "a rule ID")));
                case "check" -> check(store, subject);
                case "simulate" -> simulate(version(store, subject, options), options, config);
                case "publish" -> publish(store, version(store, subject, options));
                case "retire" -> {
                    store.retire(needed(subject, "a rule ID"));
                    line("%s is no longer active", subject);
                }
                default -> throw new UsageException("unknown subcommand rules " + args.getFirst());
            }
        } catch (RuleFormatException | NoSuchElementException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static String needed(String subject, String what) {
        if (subject == null) {
            throw new UsageException(what + " is missing");
        }
        return subject;
    }

    private static Version version(RuleStore store, String subject, Options options) throws IOException {
        History rule = store.get(needed(subject, "a rule ID"));
        return rule.version(options.positive("--version", rule.versions().size()));
    }

    private void draft(RuleStore store, EngineConfig config, String text, String id)
            throws IOException, RuleFormatException {
        RuleDrafter.Draft draft = new RuleDrafter(config.gemini(), config.ollama())
                .draft(id == null ? store.nextId() : id, text);
        if (draft.note() != null) {
            line("%s", draft.note());
        }
        line("drafted by %s. Check it before you publish it:", switch (draft.source()) {
            case GEMINI -> "Gemini";
            case OLLAMA -> "the local Ollama model";
            case TEMPLATE -> "fixed phrases";
        });
        saved(store, store.save(draft.rule(), text));
    }

    private void save(RuleStore store, String file) throws IOException, RuleFormatException {
        saved(store, store.save(RuleJson.parse(Files.readString(Path.of(file))), null));
    }

    private void saved(RuleStore store, Version version) throws IOException {
        out.println(json(version.rule()));
        line("saved as %s v%d, %s", version.rule().id(), version.number(), version.status());
        check(store, version.rule().id());
    }

    private void list(RuleStore store) throws IOException {
        List<History> rules = store.all();
        for (History rule : rules) {
            Version active = rule.active();
            line("%-10s %-10s latest v%d %-7s  %s", rule.id(), active == null ? "not active" : "active v"
                    + active.number(), rule.latest().number(), rule.latest().status(),
                    (active == null ? rule.latest() : active).rule().message());
        }
        line("%d rules", rules.size());
    }

    private void show(History rule) throws IOException {
        for (Version v : rule.versions()) {
            line("%s v%d, %s, saved %s%s", rule.id(), v.number(), v.status(), v.savedAt(),
                    v.text() == null ? "" : ", from: " + v.text());
            out.println(json(v.rule()));
        }
        rule.events().forEach(e -> line("%s  %s v%d", e.at(), e.change(), e.version()));
    }

    /** Compares the newest version of one rule, or of all rules, with the other rules as they would run. */
    private void check(RuleStore store, String id) throws IOException {
        List<Rule> others = new ArrayList<>();
        for (History rule : store.all()) {
            if (!rule.id().equals(id)) {
                others.add((rule.active() == null ? rule.latest() : rule.active()).rule());
            }
        }
        List<Finding> findings = id == null ? RuleAnalyzer.checkAll(others)
                : RuleAnalyzer.check(store.get(id).latest().rule(), others);
        for (Finding finding : findings) {
            line("%s: %s", finding.kind(), finding.explanation());
            if (finding.witness() != null) {
                line("  smallest claim that shows it, on line 1:");
                finding.witness().lines().forEach(l -> claimLine(finding.witness(), l));
            }
        }
        line(findings.isEmpty() ? "no conflicts found" : "%d findings", findings.size());
    }

    private void simulate(Version version, Options options, EngineConfig config) throws IOException {
        CompiledRule rule = new CompiledRule(version.rule(), version.number());
        try (ClaimReader reader = new ClaimReader(options.required("--in"))) {
            ImpactSimulator.Impact impact = ImpactSimulator.simulate(rule, reader, new ClaimProcessor(config, false));
            line("%s (%s) on %,d lines of %,d claims", rule.ruleId(), version.status(), impact.lines(),
                    impact.claims());
            line("lines hit:  %,d (%.2f%%)", impact.linesHit(), percent(impact.linesHit(), impact.lines()));
            line("claims hit: %,d (%.2f%%)", impact.claimsHit(), percent(impact.claimsHit(), impact.claims()));
            line("paid for the lines hit: $%,.2f", impact.paidCents() / 100.0);
            if (!impact.examples().isEmpty()) {
                line("examples:");
            }
            impact.examples().forEach(example -> claimLine(example.claim(), example.line()));
        }
    }

    private void publish(RuleStore store, Version version) throws IOException {
        Version active = store.publish(version.rule().id(), version.number());
        line("%s v%d is active", active.rule().id(), active.number());
        check(store, active.rule().id());
    }

    private void claimLine(Claim claim, ClaimLine l) {
        String modifiers = Modifiers.format(l.modifiers());
        line("    %s line %d: %s, %s, %s%s, units %d, paid $%.2f", claim.id(), l.lineNo(), claim.type(),
                LocalDate.ofEpochDay(l.dosDay()), Hcpcs.decode(l.hcpcs()),
                modifiers.isEmpty() ? "" : " modifiers " + modifiers, l.units(), l.paidCents() / 100.0);
    }

    private static double percent(long part, long whole) {
        return whole == 0 ? 0 : 100.0 * part / whole;
    }

    private static String json(Rule rule) throws IOException {
        return new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(RuleJson.write(rule));
    }

    private void line(String format, Object... values) {
        out.printf(Locale.ROOT, format + "%n", values);
    }
}
