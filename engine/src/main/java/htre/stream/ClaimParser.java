package htre.stream;

import static java.nio.charset.StandardCharsets.UTF_8;

import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.Modifiers;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Parses the claims of one chunk. It works on the bytes directly, which is much faster than splitting strings. */
final class ClaimParser {

    private static final ClaimType[] CLAIM_TYPES = ClaimType.values();
    private static final int COLUMNS = 10;
    private static final int CLAIM_ID = 0;
    private static final int LINE_NO = 1;
    private static final int BENE_ID = 2;
    private static final int PROVIDER_ID = 3;
    private static final int CLAIM_TYPE = 4;
    private static final int DOS = 5;
    private static final int CODE = 6;
    private static final int MODIFIERS = 7;
    private static final int UNITS = 8;
    private static final int PAID = 9;
    /** Enough for any amount, and too few to overflow a long. */
    private static final int MAX_AMOUNT_DIGITS = 15;

    private final ClaimChunk chunk;
    private final byte[] bytes;
    /** Column c of the current row is from starts[c] to starts[c + 1] - 1. */
    private final int[] starts = new int[COLUMNS + 1];
    private int position;
    private long row;

    private ClaimParser(ClaimChunk chunk) {
        this.chunk = chunk;
        this.bytes = chunk.bytes();
        this.row = chunk.firstRow() - 1;
    }

    static List<Claim> parse(ClaimChunk chunk) throws ClaimFormatException {
        return new ClaimParser(chunk).claims();
    }

    private List<Claim> claims() throws ClaimFormatException {
        List<Claim> claims = new ArrayList<>(chunk.rows());
        boolean more = nextRow();
        while (more) {
            String id = text(CLAIM_ID);
            String beneId = text(BENE_ID);
            ClaimType type = claimType();
            int idStart = starts[CLAIM_ID];
            int beneStart = starts[BENE_ID];
            List<ClaimLine> lines = new ArrayList<>(4);
            String providerId = null;
            int providerStart = 0;
            do {
                if (!lines.isEmpty() && (!sameAs(BENE_ID, beneStart) || claimType() != type)) {
                    throw error("claim " + id + " has more than one beneficiary or claim type");
                }
                if (providerId == null || !sameAs(PROVIDER_ID, providerStart)) {
                    providerId = text(PROVIDER_ID);
                    providerStart = starts[PROVIDER_ID];
                }
                ClaimLine line = line(providerId);
                if (!lines.isEmpty() && line.lineNo() <= lines.getLast().lineNo()) {
                    throw error("line numbers of claim " + id + " must increase");
                }
                lines.add(line);
                more = nextRow();
            } while (more && sameAs(CLAIM_ID, idStart));
            claims.add(new Claim(id, beneId, type, lines));
        }
        return claims;
    }

    /** Finds the columns of the next row. Returns false at the end of the chunk. */
    private boolean nextRow() throws ClaimFormatException {
        if (position == chunk.length()) {
            return false;
        }
        row++;
        int column = 0;
        starts[0] = position;
        int i = position;
        for (; i < chunk.length() && bytes[i] != '\n'; i++) {
            if (bytes[i] == '\t' && ++column < COLUMNS) {
                starts[column] = i + 1;
            }
        }
        position = Math.min(i + 1, chunk.length());
        if (column != COLUMNS - 1) {
            throw error("expected " + COLUMNS + " columns, found " + (column + 1));
        }
        boolean windowsLineEnd = i > starts[PAID] && bytes[i - 1] == '\r';
        starts[COLUMNS] = windowsLineEnd ? i : i + 1;
        if (length(CLAIM_ID) == 0 || length(BENE_ID) == 0 || length(PROVIDER_ID) == 0) {
            throw error("claim_id, bene_id and provider_id must not be empty");
        }
        return true;
    }

    private ClaimLine line(String providerId) throws ClaimFormatException {
        try {
            int lineNo = positive(LINE_NO, "line_no");
            int units = positive(UNITS, "units");
            return new ClaimLine(lineNo, providerId, date(), code(),
                    length(MODIFIERS) == 0 ? 0 : Modifiers.parse(text(MODIFIERS)), units, cents());
        } catch (IllegalArgumentException | DateTimeException e) {
            throw error(e.getMessage());
        }
    }

    private int length(int column) {
        return starts[column + 1] - 1 - starts[column];
    }

    private String text(int column) {
        return new String(bytes, starts[column], length(column), UTF_8);
    }

    /** Whether a column has the same text as the one that starts at another place, in an earlier row. */
    private boolean sameAs(int column, int otherStart) {
        int length = length(column);
        return bytes[otherStart + length] == '\t'
                && Arrays.equals(bytes, starts[column], starts[column] + length, bytes, otherStart, otherStart + length);
    }

    private ClaimType claimType() throws ClaimFormatException {
        for (ClaimType type : CLAIM_TYPES) {
            if (isClaimType(type)) {
                return type;
            }
        }
        throw error("claim_type must be PRA or OPH, not '" + text(CLAIM_TYPE) + "'");
    }

    private boolean isClaimType(ClaimType type) {
        String name = type.name();
        if (length(CLAIM_TYPE) != name.length()) {
            return false;
        }
        for (int i = 0; i < name.length(); i++) {
            if (bytes[starts[CLAIM_TYPE] + i] != name.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private int code() {
        int code = length(CODE) == Hcpcs.LENGTH ? Hcpcs.tryEncode(bytes, starts[CODE]) : -1;
        return code >= 0 ? code : Hcpcs.encode(text(CODE)); // The second call reports what is wrong.
    }

    private int date() {
        int start = starts[DOS];
        if (length(DOS) != 10 || bytes[start + 4] != '-' || bytes[start + 7] != '-') {
            throw new IllegalArgumentException("not a date like 2026-01-31: '" + text(DOS) + "'");
        }
        int year = digits(DOS, start, start + 4);
        int month = digits(DOS, start + 5, start + 7);
        int day = digits(DOS, start + 8, start + 10);
        try {
            return (int) LocalDate.of(year, month, day).toEpochDay();
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("not a date: '" + text(DOS) + "'", e);
        }
    }

    private int positive(int column, String name) {
        int length = length(column);
        if (length == 0 || length > 10) {
            throw new IllegalArgumentException(name + " is not a whole number: '" + text(column) + "'");
        }
        long value = 0;
        for (int i = starts[column]; i < starts[column] + length; i++) {
            value = value * 10 + digits(column, i, i + 1);
        }
        if (value < 1 || value > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(name + " must be 1 or more, and fit an int, not " + value);
        }
        return (int) value;
    }

    /** The paid amount, such as {@code 12.34} or {@code -0.5}. Fractions of a cent are an error. */
    private long cents() {
        int start = starts[PAID];
        int end = start + length(PAID);
        boolean negative = start < end && bytes[start] == '-';
        int point = negative ? start + 1 : start;
        long cents = 0;
        int firstDigit = point;
        while (point < end && bytes[point] != '.') {
            cents = cents * 10 + digits(PAID, point, point + 1);
            point++;
        }
        int decimals = Math.max(0, end - point - 1);
        if (point == firstDigit || point - firstDigit > MAX_AMOUNT_DIGITS || decimals > 2 || point == end - 1) {
            throw new IllegalArgumentException("paid_amount is not an amount like 12.34: '" + text(PAID) + "'");
        }
        for (int i = 0; i < 2; i++) {
            cents = cents * 10 + (i < decimals ? digits(PAID, point + 1 + i, point + 2 + i) : 0);
        }
        return negative ? -cents : cents;
    }

    /** The number written from {@code start} to {@code end} - 1. At most 9 digits. */
    private int digits(int column, int start, int end) {
        int value = 0;
        for (int i = start; i < end; i++) {
            int digit = bytes[i] - '0';
            if (digit < 0 || digit > 9) {
                throw new IllegalArgumentException("not a number: '" + text(column) + "'");
            }
            value = value * 10 + digit;
        }
        return value;
    }

    private ClaimFormatException error(String message) {
        return new ClaimFormatException(chunk.source() + ":" + row + ": " + message);
    }
}
