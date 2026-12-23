package htre.tables;

import java.io.IOException;

/** A table file or snapshot does not have the expected layout. The message says where. */
public class TableFormatException extends IOException {

    private static final long serialVersionUID = 1L;

    public TableFormatException(String message) {
        super(message);
    }

    public TableFormatException(String message, Throwable cause) {
        super(message, cause);
    }
}
