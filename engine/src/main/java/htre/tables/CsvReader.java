package htre.tables;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;

/** Minimal CSV reader: comma-separated, with quoted fields that may hold commas, "" and line breaks. */
final class CsvReader {

    private final Reader in;
    private final StringBuilder field = new StringBuilder();
    private int line = 1;
    private int recordLine;

    /** @param in should be buffered, because it is read one character at a time */
    CsvReader(Reader in) {
        this.in = in;
    }

    /** The line on which the last record started. */
    int recordLine() {
        return recordLine;
    }

    /** @return the next record, or null at the end of the file. A blank line is a record with one empty field. */
    List<String> next() throws IOException {
        int c = in.read();
        if (c < 0) {
            return null;
        }
        recordLine = line;
        List<String> fields = new ArrayList<>(4);
        field.setLength(0);
        boolean quoted = false;
        while (true) {
            if (c < 0) {
                if (quoted) {
                    throw new TableFormatException("line " + recordLine + ": a quoted field is never closed");
                }
                break;
            }
            if (c == '\n') {
                line++;
            }
            if (quoted) {
                if (c != '"') {
                    field.append((char) c);
                } else {
                    c = in.read();
                    if (c != '"') {
                        quoted = false;
                        continue; // c is the character after the closing quote
                    }
                    field.append('"');
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                fields.add(field.toString());
                field.setLength(0);
            } else if (c == '\n') {
                break;
            } else if (c != '\r') {
                field.append((char) c);
            }
            c = in.read();
        }
        fields.add(field.toString());
        return fields;
    }
}
