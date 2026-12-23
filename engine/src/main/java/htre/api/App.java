package htre.api;

import htre.config.EngineConfig;
import htre.model.ClaimType;
import htre.model.Quarter;
import htre.tables.Snapshots;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Starts the web page. */
public final class App {

    private static final Path CLAIMS = Path.of("data", "claims");
    private static final Path UI = Path.of("ui");

    private App() {
    }

    /**
     * @param port 0 for any free port
     * @param demo use made-up tables and claims even if the CMS tables are there
     * @return the running server
     */
    public static Server start(EngineConfig config, int port, boolean demo) throws IOException {
        if (!Files.exists(UI.resolve("index.html"))) {
            throw new IOException("cannot find the ui folder. Run htre from the repo root");
        }
        Workspace.Folders folders = demo || !isPrepared(config) ? DemoData.prepare()
                : new Workspace.Folders(false, config.tablesDir(), CLAIMS, config.rulesDir(), config.preloadQuarters());
        Server server = new Server(new Workspace(config, folders), UI);
        try {
            server.start(port);
        } catch (RuntimeException e) {
            server.close();
            throw new IOException("cannot start on port " + port + ": " + e.getMessage(), e);
        }
        return server;
    }

    /**
     * Writes the made-up tables and claims that the page uses without the CMS files.
     *
     * @return the folder that holds "tables" and "claims"
     */
    public static Path writeDemoData() throws IOException {
        return DemoData.prepare().tables().getParent();
    }

    /** Whether the CMS tables and at least one claim file are there. */
    private static boolean isPrepared(EngineConfig config) throws IOException {
        List<Quarter> quarters = new Snapshots(config.tablesDir()).quarters(ClaimType.PRA);
        return quarters.containsAll(config.preloadQuarters()) && Files.exists(CLAIMS.resolve("claims_small.tsv"));
    }
}
