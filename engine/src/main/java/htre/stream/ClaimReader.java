package htre.stream;

import static java.nio.charset.StandardCharsets.UTF_8;

import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.Modifiers;
import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Reads the tab-separated claim files that tools/gen_claims.py writes, one claim at a time. */
public final class ClaimReader implements Closeable {

    static final String HEADER = String.join("\t", "claim_id", "line_no", "bene_id", "provider_id", "claim_type",
            "dos", "hcpcs", "modifiers", "units", "paid_amount");
    private static final int COLUMNS = 10;

    private final BufferedReader in;
    private final String source;
    private int lineNumber = 1;
    /** The first row of the next claim, already read. */
    private String[] pending;

    public ClaimReader(Path file) throws IOException {
        this(Files.newBufferedReader(file, UTF_8), file.toString());
    }

    ClaimReader(BufferedReader in, String source) throws IOException {
        this.in = in;
        this.source = source;
        String header = in.readLine();
        if (!HEADER.equals(header)) {
            in.close();
            throw new ClaimFormatException(source + ": the first line must be the header " + HEADER);
        }
        pending = readRow();
    }

    /** @return the next claim, or null at the end of the file */
    public Claim next() throws IOException {
        if (pending == null) {
            return null;
        }
        String[] first = pending;
        ClaimType type = claimType(first[4]);
        List<ClaimLine> lines = new ArrayList<>();
        do {
            if (!pending[2].equals(first[2]) || !pending[4].equals(first[4])) {
                throw error("claim " + first[0] + " has more than one beneficiary or claim type");
            }
            ClaimLine line = line(pending);
            if (!lines.isEmpty() && line.lineNo() <= lines.getLast().lineNo()) {
                throw error("line numbers of claim " + first[0] + " must increase");
            }
            lines.add(line);
            pending = readRow();
        } while (pending != null && pending[0].equals(first[0]));
        return new Claim(first[0], first[2], type, lines);
    }

    private String[] readRow() throws IOException {
        String text = in.readLine();
        if (text == null) {
            return null;
        }
        lineNumber++;
        String[] fields = text.split("\t", -1);
        if (fields.length != COLUMNS) {
            throw error("expected " + COLUMNS + " columns, found " + fields.length);
        }
        if (fields[0].isEmpty() || fields[2].isEmpty() || fields[3].isEmpty()) {
            throw error("claim_id, bene_id and provider_id must not be empty");
        }
        return fields;
    }

    private ClaimLine line(String[] fields) throws ClaimFormatException {
        try {
            int lineNo = positive("line_no", fields[1]);
            int units = positive("units", fields[8]);
            return new ClaimLine(lineNo, fields[3], (int) LocalDate.parse(fields[5]).toEpochDay(),
                    Hcpcs.encode(fields[6]), Modifiers.parse(fields[7]), units,
                    new BigDecimal(fields[9]).movePointRight(2).longValueExact());
        } catch (IllegalArgumentException | DateTimeException | ArithmeticException e) {
            throw error(e.getMessage());
        }
    }

    private ClaimType claimType(String text) throws ClaimFormatException {
        for (ClaimType type : ClaimType.values()) {
            if (type.name().equals(text)) {
                return type;
            }
        }
        throw error("claim_type must be PRA or OPH, not '" + text + "'");
    }

    private static int positive(String column, String text) {
        int value = Integer.parseInt(text);
        if (value < 1) {
            throw new IllegalArgumentException(column + " must be 1 or more, not " + text);
        }
        return value;
    }

    private ClaimFormatException error(String message) {
        return new ClaimFormatException(source + ":" + lineNumber + ": " + message);
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
