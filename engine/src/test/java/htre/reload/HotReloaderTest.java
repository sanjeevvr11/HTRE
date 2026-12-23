package htre.reload;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.MiniTables;
import htre.config.EngineConfig;
import htre.engine.ClaimProcessor;
import htre.model.ClaimType;
import htre.model.Quarter;
import htre.model.TablesKey;
import htre.store.RegistryHolder;
import htre.store.TableLoader;
import htre.store.VersionRegistry;
import htre.stream.ClaimReader;
import htre.stream.Pipeline;
import htre.stream.RunCounts;
import htre.stream.RunListener;
import htre.tables.RawTables;
import htre.tables.Snapshots;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

@Timeout(60)
class HotReloaderTest {

    private static final Quarter Q1 = Quarter.parse("2026Q1");
    private static final Quarter Q2 = Quarter.parse("2026Q2");
    private static final int CLAIMS = 60_000;

    @TempDir
    static Path folder;
    private static TableLoader loader;
    private static ClaimProcessor processor;
    private static Path claims;

    private final List<String> log = Collections.synchronizedList(new ArrayList<>());
    private RegistryHolder registry;
    private HotReloader reloader;

    @BeforeAll
    static void prepare() throws IOException {
        RawTables raw = new RawTables(MiniTables.FOLDER);
        Snapshots snapshots = new Snapshots(folder);
        for (ClaimType claimType : ClaimType.values()) {
            for (Quarter quarter : List.of(Q1, Q2)) {
                snapshots.write(raw.readPtp(claimType, quarter));
                snapshots.write(raw.readMue(claimType, quarter));
            }
        }
        loader = new TableLoader(snapshots);
        processor = new ClaimProcessor(EngineConfig.read(Path.of("..").resolve(EngineConfig.DEFAULT_FILE)), false);

        // X4001 has a limit of 2 in Q1 and 3 in Q2, so a wrong version would show.
        StringBuilder text = new StringBuilder(
                "claim_id\tline_no\tbene_id\tprovider_id\tclaim_type\tdos\thcpcs\tmodifiers\tunits\tpaid_amount\n");
        for (int i = 0; i < CLAIMS; i++) {
            String type = i % 3 == 0 ? "OPH" : "PRA";
            text.append("C%d\t1\tB\tP\t%s\t2026-03-31\tX4001\t\t3\t1.00\n".formatted(i, type));
            text.append("C%d\t2\tB\tP\t%s\t2026-04-01\tX1001\t\t9\t1.00\n".formatted(i, type));
        }
        claims = Files.writeString(folder.resolve("claims.tsv"), text);
    }

    @BeforeEach
    void start() throws IOException {
        registry = new RegistryHolder(loader.loadAll(List.of(Q1)));
        reloader = new HotReloader(loader, registry, log::add);
    }

    @AfterEach
    void stop() {
        reloader.close();
    }

    private static List<String> check(Pipeline pipeline, RunListener listener, RunCounts[] counts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ClaimReader reader = new ClaimReader(claims)) {
            counts[0] = pipeline.run(reader, out, listener);
        }
        return out.toString(UTF_8).lines().toList();
    }

    private static List<String> checkWith(VersionRegistry tables) throws IOException {
        return check(new Pipeline(processor, () -> tables, 4), RunListener.NONE, new RunCounts[1]);
    }

    @Test
    void aLoadedQuarterComesIntoUseForBothClaimTypes() throws Exception {
        VersionRegistry before = registry.get();
        HotReloader.Loaded loaded = reloader.load(Q2).get();
        assertThat(loaded.quarter()).isEqualTo(Q2);
        for (ClaimType claimType : ClaimType.values()) {
            assertThat(registry.get().find(claimType, Q2.firstDay())).isNotNull();
            assertThat(registry.get().find(claimType, Q1.firstDay())).isSameAs(before.find(claimType, Q1.firstDay()));
            assertThat(before.find(claimType, Q2.firstDay())).as("the old registry never changes").isNull();
        }
        assertThat(log).hasSize(2);
        assertThat(log.get(1)).startsWith("loaded 2026Q2").endsWith("now in use: [2026Q1, 2026Q2]");
    }

    @Test
    void aFailedLoadChangesNothingAndTheNextOneWorks() throws Exception {
        VersionRegistry before = registry.get();
        assertThatThrownBy(() -> reloader.load(Quarter.parse("2026Q3")).get())
                .isInstanceOf(ExecutionException.class).hasRootCauseInstanceOf(IOException.class);
        assertThat(registry.get()).isSameAs(before);
        assertThat(log.getLast()).startsWith("could not load 2026Q3, still in use: [2026Q1]");
        reloader.load(Q2).get();
        assertThat(registry.get().all()).hasSize(4);
    }

    @Test
    void readersSeeAllTablesOfAQuarterOrNone() throws Exception {
        AtomicBoolean done = new AtomicBoolean();
        CompletableFuture<Boolean> reader = CompletableFuture.supplyAsync(() -> {
            boolean consistent = true;
            while (!done.get()) {
                VersionRegistry seen = registry.get();
                consistent &= (seen.find(ClaimType.PRA, Q2.firstDay()) == null)
                        == (seen.find(ClaimType.OPH, Q2.firstDay()) == null);
            }
            return consistent;
        });
        for (int i = 0; i < 200; i++) {
            reloader.load(Q2).get();
        }
        done.set(true);
        assertThat(reader.get()).isTrue();
    }

    @Test
    void manyReloadsDuringARunLoseNothingAndKeepOldVersions() throws Exception {
        List<String> onlyQ1 = checkWith(registry.get());
        List<String> bothQuarters = checkWith(loader.loadAll(List.of(Q1, Q2)));

        // Q1 is replaced again and again. Q2 joins in the middle, and is then replaced too.
        List<CompletableFuture<HotReloader.Loaded>> loads = new ArrayList<>();
        RunListener reloading = new RunListener() {
            @Override
            public boolean beforeRead(RunCounts soFar) {
                loads.add(reloader.load(Q1));
                if (soFar.linesOut() >= CLAIMS / 2) {
                    loads.add(reloader.load(Q2));
                    loads.getLast().join();
                }
                return true;
            }
        };
        RunCounts[] counts = new RunCounts[1];
        List<String> results = check(new Pipeline(processor, registry, 4), reloading, counts);

        assertThat(loads).hasSizeGreaterThan(20);
        CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new)).get();
        assertThat(counts[0].balanced()).isTrue();
        assertThat(counts[0].linesOut()).isEqualTo(2L * CLAIMS);

        assertThat(results).hasSameSizeAs(onlyQ1);
        long before = 0;
        long after = 0;
        for (int i = 0; i < results.size(); i++) {
            String result = results.get(i);
            if (i % 2 == 0) {
                assertThat(result).as("a Q1 line").isEqualTo(onlyQ1.get(i)).isEqualTo(bothQuarters.get(i));
            } else if (result.equals(onlyQ1.get(i))) {
                assertThat(result).contains("NO_TABLE_VERSION");
                before++;
            } else {
                assertThat(result).as("a Q2 line").isEqualTo(bothQuarters.get(i)).contains("-2026Q2");
                after++;
            }
        }
        assertThat(before).isPositive();
        assertThat(after).isPositive();
        RunCounts.Lines pra = counts[0].byTables().get(new TablesKey(Q2, ClaimType.PRA));
        RunCounts.Lines oph = counts[0].byTables().get(new TablesKey(Q2, ClaimType.OPH));
        assertThat(pra.withoutTable() + oph.withoutTable()).isEqualTo(before);
        assertThat(pra.checked() + oph.checked()).isEqualTo(after);
    }
}
