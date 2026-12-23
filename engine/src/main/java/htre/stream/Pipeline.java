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
 * Checks a stream of claims on several threads. The calling thread cuts the file into chunks of whole claims and writes the
 * results back in input order, so the output does not depend on the number of threads.
 */
public final class Pipeline {

    /** Chunks in progress per thread. The limit keeps memory flat when writing is slower than reading. */
    private static final int CHUNKS_PER_THREAD = 4;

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
        return run(in, out, RunListener.NONE);
    }

    public RunCounts run(ClaimReader in, OutputStream out, RunListener listener) throws IOException {
        RunCounts total = new RunCounts();
        Queue<Future<Batch>> inProgress = new ArrayDeque<>();
        ExecutorService workers = Executors.newFixedThreadPool(threads);
        try {
            listener.beforeRead(total);
            for (ClaimChunk next = in.next(); next != null; next = in.next()) {
                ClaimChunk chunk = next;
                total.linesIn += chunk.rows();
                inProgress.add(workers.submit(() -> check(chunk)));
                while (inProgress.size() == threads * CHUNKS_PER_THREAD
                        || (!inProgress.isEmpty() && inProgress.peek().isDone())) {
                    write(inProgress.remove(), out, total);
                    listener.afterWrite(total);
                }
                listener.beforeRead(total);
            }
            while (!inProgress.isEmpty()) {
                write(inProgress.remove(), out, total);
                listener.afterWrite(total);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("the run was interrupted", e);
        } finally {
            workers.shutdownNow();
        }
        return total;
    }

    private Batch check(ClaimChunk chunk) throws IOException {
        List<Claim> claims = ClaimParser.parse(chunk);
        RunCounts counts = new RunCounts();
        counts.claimsIn = claims.size();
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

    /** Parses a whole file into memory, one list per chunk, for {@link #checkOnly}. */
    public static List<List<Claim>> readAll(ClaimReader in) throws IOException {
        List<List<Claim>> chunks = new ArrayList<>();
        for (List<Claim> claims = in.nextClaims(); !claims.isEmpty(); claims = in.nextClaims()) {
            chunks.add(claims);
        }
        return chunks;
    }

    /** Runs only the PTP and MUE checks: nothing is read, and results are counted but not written. For benchmarks. */
    public RunCounts checkOnly(List<List<Claim>> chunks) throws IOException {
        RunCounts total = new RunCounts();
        ExecutorService workers = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Batch>> results = new ArrayList<>();
            for (List<Claim> claims : chunks) {
                results.add(workers.submit(() -> {
                    RunCounts counts = new RunCounts();
                    for (Claim claim : claims) {
                        counts.claimsIn++;
                        counts.linesIn += claim.lines().size();
                        counts.addClaim(processor.process(claim, registry.get()));
                    }
                    return new Batch(new byte[0], counts);
                }));
            }
            for (Future<Batch> result : results) {
                write(result, OutputStream.nullOutputStream(), total);
            }
        } finally {
            workers.shutdownNow();
        }
        return total;
    }

    private static void write(Future<Batch> future, OutputStream out, RunCounts total) throws IOException {
        try {
            Batch batch = future.get();
            out.write(batch.output());
            total.add(batch.counts());
        } catch (ExecutionException e) {
            if (e.getCause() instanceof ClaimFormatException badInput) {
                throw badInput;
            }
            throw new IOException("checking a batch of claims failed: " + e.getCause(), e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("the run was interrupted", e);
        }
    }
}
