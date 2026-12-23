package htre.cli;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import htre.MiniTables;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TablesCommandTest {

    @TempDir
    Path tables;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        return Main.run(args, new PrintStream(out, true, UTF_8), new PrintStream(err, true, UTF_8));
    }

    @Test
    void buildsSnapshotsAndThenReportsThem() {
        assertThat(run("tables", "build", "--raw", MiniTables.FOLDER.toString(), "--tables", tables.toString()))
                .isZero();
        assertThat(out.toString(UTF_8)).contains("8 snapshots written")
                .containsPattern("PTP-PRA-2026Q2 +10 +1 +5 +4 ");

        out.reset();
        assertThat(run("tables", "info", "--tables", tables.toString())).isZero();
        assertThat(out.toString(UTF_8)).contains("8 tables loaded")
                .containsPattern("PTP-PRA-2026Q2 +10 +4 .*2026-04-01 to 2026-06-30");
    }

    @Test
    void emptyFoldersAreReportedAsErrors() {
        assertThat(run("tables", "build", "--raw", tables.toString(), "--tables", tables.toString())).isEqualTo(1);
        assertThat(run("tables", "info", "--tables", tables.toString())).isEqualTo(1);
        assertThat(err.toString(UTF_8)).contains("tools/download.py").contains("no snapshots in");
    }

    @Test
    void aWrongCommandLineShowsTheUsage() {
        assertThat(run("tables")).isEqualTo(2);
        assertThat(run("tables", "drop")).isEqualTo(2);
        assertThat(run("tables", "info", "--raw", "x")).isEqualTo(2);
        assertThat(run("tables", "build", "--raw")).isEqualTo(2);
        assertThat(run("fly")).isEqualTo(2);
        assertThat(err.toString(UTF_8)).contains("unknown command fly").contains("tables build [--raw DIR]");
    }
}
