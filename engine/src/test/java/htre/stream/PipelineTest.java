package htre.stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.MiniTables;
import htre.config.EngineConfig;
import htre.engine.ClaimProcessor;
import htre.model.ClaimType;
import htre.model.Quarter;
import htre.store.TableSet;
import htre.store.VersionRegistry;
import htre.tables.RawTables;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(60)
class PipelineTest {

    private static final int CLAIMS = 30_000;
    private static final String CLAIM = """
            C%1$d\t1\tB1\tP1\tPRA\t2026-02-01\tX1001\t\t1\t1.00
            C%1$d\t2\tB1\tP1\tPRA\t2026-02-01\tX1002\t\t1\t1.00
            C%1$d\t3\tB1\tP1\tPRA\t2026-02-01\tX2002\t\t1\t1.00
            C%1$d\t4\tB1\tP1\tPRA\t2026-02-01\tX2001\t59\t1\t1.00
            C%1$d\t5\tB1\tP1\tPRA\t2030-01-01\tX4003\t\t1\t1.00
            """;

    private static VersionRegistry registry;
    private static ClaimProcessor processor;

    @BeforeAll
    static void load() throws IOException {
        RawTables raw = new RawTables(MiniTables.FOLDER);
        Quarter q1 = Quarter.parse("2026Q1");
        registry = VersionRegistry.empty().with(
                new TableSet(raw.readPtp(ClaimType.PRA, q1), raw.readMue(ClaimType.PRA, q1)));
        processor = new ClaimProcessor(EngineConfig.read(Path.of("..").resolve(EngineConfig.DEFAULT_FILE)), false);
    }

    private static ClaimReader claims(int count) throws IOException {
        StringBuilder text = new StringBuilder(ClaimReader.HEADER).append('\n');
        for (int i = 0; i < count; i++) {
            text.append(CLAIM.formatted(i));
        }
        return new ClaimReader(new ByteArrayInputStream(text.toString().getBytes(UTF_8)), "test", 5_000);
    }

    @Test
    void writesEveryLineInOrderOnAnyNumberOfThreads() throws IOException {
        ByteArrayOutputStream one = new ByteArrayOutputStream();
        ByteArrayOutputStream many = new ByteArrayOutputStream();
        new Pipeline(processor, () -> registry, 1).run(claims(CLAIMS), one);
        RunCounts counts = new Pipeline(processor, () -> registry, 8).run(claims(CLAIMS), many);
        assertThat(many.toByteArray()).isEqualTo(one.toByteArray());

        List<String> lines = many.toString(UTF_8).lines().toList();
        assertThat(lines).hasSize(CLAIMS * 5);
        for (int i = 0; i < lines.size(); i++) {
            assertThat(lines.get(i)).startsWith("{\"claim_id\":\"C" + i / 5 + "\",\"line_no\":" + (i % 5 + 1) + ",");
        }

        assertThat(counts.balanced()).isTrue();
        assertThat(counts.claimsIn()).isEqualTo(CLAIMS);
        assertThat(counts.linesOut()).isEqualTo(CLAIMS * 5L);
        assertThat(counts.linesPassed()).isEqualTo(CLAIMS * 3L);
        assertThat(counts.linesWithEdits()).isEqualTo(CLAIMS);
        assertThat(counts.linesWithoutTable()).isEqualTo(CLAIMS);
        assertThat(counts.ptpEdits()).isEqualTo(CLAIMS);
        assertThat(counts.mueEdits()).isZero();
        assertThat(counts.bypasses()).isEqualTo(CLAIMS);
    }

    @Test
    void theChecksAloneFindTheSame() throws IOException {
        Pipeline pipeline = new Pipeline(processor, () -> registry, 4);
        RunCounts whole = pipeline.run(claims(1000), new ByteArrayOutputStream());
        RunCounts checks = pipeline.checkOnly(Pipeline.readAll(claims(1000)));
        assertThat(checks).usingRecursiveComparison().isEqualTo(whole);
    }

    @Test
    void badInputStopsTheRunWithItsRow() {
        String text = ClaimReader.HEADER + "\n" + CLAIM.formatted(1) + "C2\toops\n";
        assertThatThrownBy(() -> new Pipeline(processor, () -> registry, 2).run(
                new ClaimReader(new ByteArrayInputStream(text.getBytes(UTF_8)), "test", 50),
                new ByteArrayOutputStream()))
                .isInstanceOf(ClaimFormatException.class).hasMessage("test:7: expected 10 columns, found 2");
    }

    @Test
    void anEmptyFileGivesAnEmptyResult() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        RunCounts counts = new Pipeline(processor, () -> registry, 2).run(claims(0), out);
        assertThat(out.size()).isZero();
        assertThat(counts.balanced()).isTrue();
    }

    @Test
    void asksForTheTablesOncePerClaim() throws IOException {
        AtomicInteger asked = new AtomicInteger();
        new Pipeline(processor, () -> {
            asked.incrementAndGet();
            return registry;
        }, 4).run(claims(500), new ByteArrayOutputStream());
        assertThat(asked).hasValue(500);
    }

    @Test
    void aFailureInAWorkerStopsTheRun() {
        Pipeline pipeline = new Pipeline(processor, () -> {
            throw new IllegalStateException("broken tables");
        }, 2);
        assertThatThrownBy(() -> pipeline.run(claims(10), new ByteArrayOutputStream()))
                .isInstanceOf(IOException.class).hasMessageContaining("broken tables");
    }
}
