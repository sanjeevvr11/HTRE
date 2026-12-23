package htre.tables;

import htre.model.Hcpcs;
import htre.model.Mai;
import java.io.IOException;
import java.io.Reader;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the MUE .csv files from CMS (layout in docs/DATA.md). As in {@link PtpParser}, a bad row stops the parse.
 */
public final class MueParser {

    private static final int COLUMNS = 4;
    /** Such as "2 Date of Service Edit: Policy". Only the number matters. */
    private static final Pattern MAI = Pattern.compile("([123])(\\s.*)?");

    @FunctionalInterface
    public interface RowHandler {
        void row(int hcpcs, MueEdit edit) throws TableFormatException;
    }

    private MueParser() {
    }

    /**
     * @param source name used in error messages
     * @return the number of rows, without the header
     */
    public static int parse(Reader in, String source, RowHandler handler) throws IOException {
        CsvReader csv = new CsvReader(in);
        boolean headerSeen = false;
        int rows = 0;
        try {
            for (List<String> fields = csv.next(); fields != null; fields = csv.next()) {
                if (!headerSeen) {
                    // The header cell contains a line break: "HCPCS/\nCPT Code".
                    headerSeen = fields.size() == COLUMNS && fields.getFirst().startsWith("HCPCS");
                    continue;
                }
                if (fields.stream().allMatch(String::isBlank)) {
                    continue;
                }
                try {
                    row(fields, handler);
                } catch (IllegalArgumentException | TableFormatException e) {
                    throw new TableFormatException("line " + csv.recordLine() + ": " + e.getMessage(), e);
                }
                rows++;
            }
        } catch (TableFormatException e) {
            throw new TableFormatException(source + " " + e.getMessage(), e);
        }
        if (!headerSeen) {
            throw new TableFormatException(source + ": no header row starting with 'HCPCS'");
        }
        return rows;
    }

    private static void row(List<String> fields, RowHandler handler) throws TableFormatException {
        if (fields.size() != COLUMNS) {
            throw new IllegalArgumentException("expected " + COLUMNS + " columns, found " + fields.size());
        }
        int value = Integer.parseInt(fields.get(1).strip());
        if (value < 0) {
            throw new IllegalArgumentException("MUE value is negative: " + value);
        }
        Matcher mai = MAI.matcher(fields.get(2).strip());
        if (!mai.matches()) {
            throw new IllegalArgumentException(
                    "adjudication indicator must start with 1, 2 or 3, not '" + fields.get(2) + "'");
        }
        handler.row(Hcpcs.encode(fields.get(0).strip()),
                new MueEdit(value, Mai.ofCode(Integer.parseInt(mai.group(1))), fields.get(3).strip().intern()));
    }
}
