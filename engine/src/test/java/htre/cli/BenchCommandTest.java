package htre.cli;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.util.List;
import org.junit.jupiter.api.Test;

class BenchCommandTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final BenchCommand bench = new BenchCommand(new PrintStream(out, true, UTF_8),
            new MadeUpData.Size(2_000, 1_000, 200, 5_000));

    @Test
    void measuresMadeUpDataAndSaysSo() throws IOException {
        bench.run(List.of("--made-up", "--runs", "2", "--config", "../config/engine.yaml"));
        String text = out.toString(UTF_8);
        assertThat(text).startsWith("MADE-UP DATA").contains("every run wrote the same results")
                .containsPattern("lines in 5,0\\d\\d, out 5,0\\d\\d; PTP edits [1-9].*, MUE edits [1-9].*, bypassed [1-9]");
    }

    @Test
    void madeUpDataDoesNotMixWithAFile() {
        assertThatThrownBy(() -> bench.run(List.of("--made-up", "--in", "claims.tsv")))
                .isInstanceOf(UsageException.class);
    }
}
