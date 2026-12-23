package htre.cli;

import htre.api.App;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** {@code htre demo-data}: small made-up tables and claims, to try every command without the CMS files. */
final class DemoDataCommand {

    static final String USAGE = """
              demo-data                                 write made-up tables and claims to data/demo
            """;

    private final PrintStream out;

    DemoDataCommand(PrintStream out) {
        this.out = out;
    }

    void run(List<String> args) throws IOException {
        Options.parse(args, Set.of(), Set.of());
        Path folder = App.writeDemoData();
        out.println("made-up tables for 2026Q1 and 2026Q2: " + folder.resolve("tables"));
        out.println("made-up claims: " + folder.resolve("claims").resolve("claims_demo.tsv"));
    }
}
