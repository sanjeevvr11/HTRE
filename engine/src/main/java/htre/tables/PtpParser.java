package htre.tables;

import htre.model.Hcpcs;
import java.io.BufferedReader;
import java.io.IOException;
import java.time.DateTimeException;
import java.time.LocalDate;

/**
 * Reads the tab-delimited PTP files from CMS (layout in docs/DATA.md).
 *
 * <p>After the header every line must be a valid row. A bad row stops the parse, because skipping it would
 * silently lose an edit.
 */
public final class PtpParser {

    private static final int COLUMNS = 7;
    /** Found on the last of the six header lines. */
    private static final String HEADER_END = "9=not applicable";

    /** Receives one row. Dates are epoch days; no deletion is {@link PtpTable#NO_DELETION}. */
    @FunctionalInterface
    public interface RowHandler {
        void row(int column1, int column2, int effectiveDay, int deletionDay, int modifierIndicator, String rationale)
                throws TableFormatException;
    }

    private PtpParser() {
    }

    /**
     * @param source name used in error messages
     * @return the number of rows, without the header
     */
    public static int parse(BufferedReader in, String source, RowHandler handler) throws IOException {
        String[] fields = new String[COLUMNS];
        boolean headerSeen = false;
        int rows = 0;
        int lineNumber = 0;
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            lineNumber++;
            if (!headerSeen) {
                headerSeen = line.contains(HEADER_END);
                continue;
            }
            if (line.isBlank()) {
                continue;
            }
            try {
                split(line, fields);
                handler.row(
                        Hcpcs.encode(fields[0]),
                        Hcpcs.encode(fields[1]),
                        epochDay(fields[3]),
                        fields[4].equals("*") ? PtpTable.NO_DELETION : epochDay(fields[4]),
                        modifierIndicator(fields[5]),
                        fields[6].strip());
            } catch (IllegalArgumentException | DateTimeException | TableFormatException e) {
                throw new TableFormatException(source + " line " + lineNumber + ": " + e.getMessage(), e);
            }
            rows++;
        }
        if (!headerSeen) {
            throw new TableFormatException(source + ": no header line with '" + HEADER_END + "'");
        }
        return rows;
    }

    private static void split(String line, String[] fields) {
        int start = 0;
        for (int i = 0; i < COLUMNS - 1; i++) {
            int tab = line.indexOf('\t', start);
            if (tab < 0) {
                throw new IllegalArgumentException("expected " + COLUMNS + " columns, found " + (i + 1));
            }
            fields[i] = line.substring(start, tab);
            start = tab + 1;
        }
        fields[COLUMNS - 1] = line.substring(start);
        if (fields[COLUMNS - 1].indexOf('\t') >= 0) {
            throw new IllegalArgumentException("more than " + COLUMNS + " columns");
        }
    }

    private static int epochDay(String yyyymmdd) {
        if (yyyymmdd.length() != 8) {
            throw new IllegalArgumentException("not a date like 20260101: '" + yyyymmdd + "'");
        }
        int number = Integer.parseInt(yyyymmdd);
        return (int) LocalDate.of(number / 10000, number / 100 % 100, number % 100).toEpochDay();
    }

    private static int modifierIndicator(String text) {
        return switch (text) {
            case "0" -> 0;
            case "1" -> 1;
            case "9" -> 9;
            default -> throw new IllegalArgumentException("modifier indicator must be 0, 1 or 9, not '" + text + "'");
        };
    }
}
