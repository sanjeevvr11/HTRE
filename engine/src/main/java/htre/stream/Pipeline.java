package htre.stream;

import htre.engine.ClaimProcessor;
import htre.model.Claim;
import htre.model.LineResult;
import htre.store.VersionRegistry;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;

/**
 * Checks a stream of claims on several threads. The calling thread reads batches of whole claims and writes the results
 * back in input order, so the output does not depend on the number of threads.
 */
public final class Pipeline {

    private static final int BATCH_LINES = 2_000;
    /** Batches in progress per thread. The limit keeps memory flat when writing is slower than reading. */
    private static final int BATCHES_PER_THREAD = 4;

    private final ClaimProcessor processor;
    private final Supplier<VersionRegistry> registry;
    private final int threads;

    private record Batch(byte[] output, RunCounts counts) {
    }

    /** @param registry asked once per claim, so a claim never sees two sets of tables */
    public Pipeline(ClaimProcessor processor, Supplier<VersionRegistry> registry, int threads) {
        this.processor = processor;
        this.registry = registry;
        this.threads = threads;
    }

    public RunCounts run(ClaimReader in, OutputStream out) throws IOException {
        RunCounts total = new RunCounts();
        Queue<Future<Batch>> inProgress = new ArrayDeque<>();
        ExecutorService workers = Executors.newFixedThreadPool(threads);
        try {
            for (List<Claim> claims = readBatch(in, total); !claims.isEmpty(); claims = readBatch(in, total)) {
                List<Claim> batch = claims;
                inProgress.add(workers.submit(() -> check(batch)));
                if (inProgress.size() == threads * BATCHES_PER_THREAD) {
                    write(inProgress.remove(), out, total);
                }
            }
            while (!inProgress.isEmpty()) {
                write(inProgress.remove(), out, total);
            }
        } finally {
            workers.shutdownNow();
        }
        return total;
    }

    private static List<Claim> readBatch(ClaimReader in, RunCounts total) throws IOException {
        List<Claim> claims = new ArrayList<>();
        int lines = 0;
        while (lines < BATCH_LINES) {
            Claim claim = in.next();
            if (claim == null) {
                break;
            }
            claims.add(claim);
            lines += claim.lines().size();
        }
        total.claimsIn += claims.size();
        total.linesIn += lines;
        return claims;
    }

    private Batch check(List<Claim> claims) throws IOException {
        RunCounts counts = new RunCounts();
        try (ResultWriter writer = new ResultWriter()) {
            for (Claim claim : claims) {
                List<LineResult> results = processor.process(claim, registry.get());
                for (LineResult result : results) {
                    writer.write(result);
                }
                counts.addClaim(results);
            }
            return new Batch(writer.finish(), counts);
        }
    }

    private static void write(Future<Batch> future, OutputStream out, RunCounts total) throws IOException {
        try {
            Batch batch = future.get();
            out.write(batch.output());
            total.add(batch.counts());
        } catch (ExecutionException e) {
            throw new IOException("checking a batch of claims failed: " + e.getCause(), e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("the run was interrupted", e);
        }
    }
}
