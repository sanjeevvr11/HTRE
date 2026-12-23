package htre.cli;

import htre.api.App;
import htre.api.Server;
import java.io.IOException;
import java.io.PrintStream;
import java.util.List;
import java.util.Set;

/** {@code htre serve}: the web page. */
final class ServeCommand {

    static final String USAGE = """
              serve [--port 8080] [--demo]              the web page, with made-up data if there are no CMS tables
                  [--config FILE]
            """;

    private static final int DEFAULT_PORT = 8080;

    private final PrintStream out;

    ServeCommand(PrintStream out) {
        this.out = out;
    }

    /** Runs until the process is stopped. */
    void run(List<String> args) throws IOException {
        Options options = Options.parse(args, Set.of("--port", "--config"), Set.of("--demo"));
        int port = options.positive("--port", DEFAULT_PORT);
        out.println("loading tables ...");
        try (Server server = App.start(options.config(), port, options.has("--demo"))) {
            if (server.demo()) {
                out.println("showing made-up data, not CMS tables");
            }
            out.println("open http://localhost:" + server.port() + " (stop with Ctrl+C)");
            Thread.currentThread().join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
