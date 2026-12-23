package htre.cli;

import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Properties;

/** Command-line entry point. */
public final class Main {

    private static final String USAGE = "\n\nCommands:\n" + TablesCommand.USAGE + RunCommand.USAGE
            + BenchCommand.USAGE + ReloadDemoCommand.USAGE + RulesCommand.USAGE + DiffCommand.USAGE + ServeCommand.USAGE
            + DemoDataCommand.USAGE;

    private Main() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    /** @return the exit code: 0 for success, 1 for a failure, 2 for a wrong command line */
    static int run(String[] args, PrintStream out, PrintStream err) {
        List<String> all = List.of(args);
        try {
            switch (all.isEmpty() ? "" : all.getFirst()) {
                case "" -> out.print(versionLine() + USAGE);
                case "tables" -> new TablesCommand(out).run(all.subList(1, all.size()));
                case "run" -> new RunCommand(out).run(all.subList(1, all.size()));
                case "bench" -> new BenchCommand(out).run(all.subList(1, all.size()));
                case "reload-demo" -> new ReloadDemoCommand(out).run(all.subList(1, all.size()));
                case "rules" -> new RulesCommand(out).run(all.subList(1, all.size()));
                case "diff" -> new DiffCommand(out).run(all.subList(1, all.size()));
                case "serve" -> new ServeCommand(out).run(all.subList(1, all.size()));
                case "demo-data" -> new DemoDataCommand(out).run(all.subList(1, all.size()));
                default -> throw new UsageException("unknown command " + all.getFirst());
            }
            return 0;
        } catch (UsageException e) {
            err.print("error: " + e.getMessage() + USAGE);
            return 2;
        } catch (IOException e) {
            err.println("error: " + e.getMessage());
            return 1;
        }
    }

    static String versionLine() {
        return "htre " + version() + " (Java " + Runtime.version().feature() + ")";
    }

    static String version() {
        Properties props = new Properties();
        try (InputStream in = Main.class.getResourceAsStream("/htre/version.properties")) {
            if (in == null) {
                throw new IllegalStateException("version.properties is missing from the classpath");
            }
            props.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return props.getProperty("version");
    }
}
