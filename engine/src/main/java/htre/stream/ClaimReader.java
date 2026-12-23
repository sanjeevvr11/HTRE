package htre.stream;

import static java.nio.charset.StandardCharsets.UTF_8;

import htre.model.Claim;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * Cuts the tab-separated claim files that tools/gen_claims.py writes into chunks of whole claims. Only this part must
 * run on one thread, so it does as little as possible.
 */
public final class ClaimReader implements Closeable {

    static final String HEADER = String.join("\t", "claim_id", "line_no", "bene_id", "provider_id", "claim_type",
            "dos", "hcpcs", "modifiers", "units", "paid_amount");
    private static final int CHUNK_BYTES = 1 << 18;

    private final InputStream in;
    private final String source;
    private final int chunkBytes;
    private long nextRow = 2;
    /** The start of the next chunk, already read. */
    private byte[] pending = new byte[0];

    public ClaimReader(Path file) throws IOException {
        this(Files.newInputStream(file), file.toString(), CHUNK_BYTES);
    }

    ClaimReader(InputStream in, String source, int chunkBytes) throws IOException {
        this.in = in;
        this.source = source;
        this.chunkBytes = chunkBytes;
        if (!HEADER.equals(readHeader())) {
            in.close();
            throw new ClaimFormatException(source + ": the first line must be the header " + HEADER);
        }
    }

    /** Reads the first line. A file without the right header is not read to its end. */
    private String readHeader() throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        byte[] block = in.readNBytes(HEADER.length() + 2);
        int end = 0;
        while (end < block.length && block[end] != '\n') {
            line.write(block[end++]);
        }
        pending = Arrays.copyOfRange(block, Math.min(end + 1, block.length), block.length);
        return line.toString(UTF_8).stripTrailing();
    }

    /** Reads and parses the next claims, for callers that do not need the {@link Pipeline}. Empty at the end. */
    public List<Claim> nextClaims() throws IOException {
        ClaimChunk chunk = next();
        return chunk == null ? List.of() : ClaimParser.parse(chunk);
    }

    /** @return the next chunk, or null at the end of the file. Its claims are never continued in another chunk */
    ClaimChunk next() throws IOException {
        byte[] bytes = Arrays.copyOf(pending, pending.length + chunkBytes);
        int length = pending.length;
        while (true) {
            length += in.readNBytes(bytes, length, bytes.length - length);
            if (length < bytes.length) {
                pending = new byte[0];
                return length == 0 ? null : chunk(bytes, length);
            }
            int end = startOfLastClaim(bytes, length);
            if (end > 0) {
                pending = Arrays.copyOfRange(bytes, end, length);
                return chunk(bytes, end);
            }
            bytes = Arrays.copyOf(bytes, bytes.length * 2); // One claim fills the chunk, so read more of it.
        }
    }

    private ClaimChunk chunk(byte[] bytes, int length) {
        int rows = 0;
        for (int i = 0; i < length; i++) {
            if (bytes[i] == '\n') {
                rows++;
            }
        }
        if (bytes[length - 1] != '\n') {
            rows++;
        }
        ClaimChunk chunk = new ClaimChunk(bytes, length, nextRow, rows, source);
        nextRow += rows;
        return chunk;
    }

    /**
     * Where the claim of the last complete row starts. The claim may go on after these bytes.
     *
     * @return 0 if there is no earlier claim
     */
    private static int startOfLastClaim(byte[] bytes, int length) {
        int end = startOfRow(bytes, length);
        if (end == 0) {
            return 0;
        }
        int start = startOfRow(bytes, end - 1);
        while (start > 0) {
            int previous = startOfRow(bytes, start - 1);
            if (!sameClaim(bytes, previous, start)) {
                break;
            }
            start = previous;
        }
        return start;
    }

    /** The start of the row that contains the byte before {@code end}. */
    private static int startOfRow(byte[] bytes, int end) {
        int i = end;
        while (i > 0 && bytes[i - 1] != '\n') {
            i--;
        }
        return i;
    }

    private static boolean sameClaim(byte[] bytes, int row, int otherRow) {
        for (int i = 0; ; i++) {
            if (bytes[row + i] != bytes[otherRow + i]) {
                return false;
            }
            if (bytes[row + i] == '\t' || bytes[row + i] == '\n') {
                return true;
            }
        }
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
