package htre.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.engine.ClaimProcessor;
import htre.store.RegistryHolder;
import htre.stream.ClaimReader;
import htre.stream.Pipeline;
import htre.stream.RunCounts;
import htre.stream.RunListener;
import java.io.ByteArrayInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

/** One run of a claim file in the background, with counters that can be read at any time. */
final class StreamRun implements RunListener {

    private static final int RECENT = 12;
    /** How often the counters are copied for the page. */
    private static final long SNAPSHOT_NANOS = 100_000_000;

    private final String file;
    private final int rate;
    private final ClaimReader reader;
    private final ClaimProcessor processor;
    private final RegistryHolder registry;
    private final int threads;
    private final LastBatch output = new LastBatch();
    private final Deque<JsonNode> recent = new ArrayDeque<>();

    private volatile boolean stopRequested;
    private volatile boolean running = true;
    private volatile ObjectNode snapshot = Json.object();
    private volatile String error;
    private long startNanos;
    private long lastSnapshot;

    /** @param reader closed at the end of the run */
    StreamRun(String file, int rate, ClaimReader reader, ClaimProcessor processor, RegistryHolder registry,
            int threads) {
        this.file = file;
        this.rate = rate;
        this.reader = reader;
        this.processor = processor;
        this.registry = registry;
        this.threads = threads;
    }

    void start() {
        startNanos = System.nanoTime();
        copy(new RunCounts());
        Thread thread = new Thread(this::run, "claim-stream");
        thread.setDaemon(true);
        thread.start();
    }

    private void run() {
        try (reader) {
            copy(new Pipeline(processor, registry, threads).run(reader, output, this));
        } catch (IOException | RuntimeException e) {
            error = e.getMessage();
        } finally {
            running = false;
        }
    }

    boolean running() {
        return running;
    }

    /** Stops reading. Claims that were read are still checked, so the counters stay equal. */
    void stop() {
        stopRequested = true;
    }

    @Override
    public boolean beforeRead(RunCounts soFar) throws InterruptedException {
        if (rate > 0) {
            // Short waits, so that a stop is noticed at once.
            while (!stopRequested && soFar.linesIn() > seconds() * rate) {
                Thread.sleep(5);
            }
        }
        return !stopRequested;
    }

    @Override
    public void afterWrite(RunCounts soFar) {
        if (System.nanoTime() - lastSnapshot >= SNAPSHOT_NANOS) {
            copy(soFar);
        }
    }

    private double seconds() {
        return (System.nanoTime() - startNanos) / 1e9;
    }

    private void copy(RunCounts counts) {
        lastSnapshot = System.nanoTime();
        ObjectNode json = Json.object().put("file", file).put("rate", rate).put("seconds", seconds())
                .put("claims_in", counts.claimsIn()).put("claims_out", counts.claimsOut())
                .put("lines_in", counts.linesIn()).put("lines_out", counts.linesOut())
                .put("passed", counts.linesPassed()).put("with_edits", counts.linesWithEdits())
                .put("without_table", counts.linesWithoutTable()).put("ptp", counts.ptpEdits())
                .put("mue", counts.mueEdits()).put("custom", counts.customEdits())
                .put("bypassed", counts.bypasses());
        ArrayNode tables = json.putArray("by_tables");
        counts.byTables().forEach((key, lines) -> tables.addObject().put("quarter", key.quarter().toString())
                .put("claim_type", key.claimType().name()).put("checked", lines.checked())
                .put("without_table", lines.withoutTable()));
        addRecentEdit();
        json.set("recent", Json.MAPPER.createArrayNode().addAll(recent));
        snapshot = json;
    }

    /** One line with an edit from the newest results. */
    private void addRecentEdit() {
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(
                new ByteArrayInputStream(output.bytes), StandardCharsets.UTF_8))) {
            for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                if (line.contains("\"result\":\"EDIT\"")) {
                    recent.addFirst(Json.MAPPER.readTree(line));
                    if (recent.size() > RECENT) {
                        recent.removeLast();
                    }
                    return;
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("the engine wrote a result that is not JSON", e);
        }
    }

    ObjectNode json() {
        boolean active = running; // before the snapshot, so that a finished run always shows its last counts
        return snapshot.deepCopy().put("running", active).put("error", error);
    }

    /** Keeps only the newest batch of results. */
    private static final class LastBatch extends OutputStream {

        private byte[] bytes = {};

        @Override
        public void write(int value) {
            throw new UnsupportedOperationException("results come in batches");
        }

        @Override
        public void write(byte[] batch, int offset, int length) {
            // The pipeline hands over a new array each time and never changes it.
            bytes = batch;
        }
    }
}
