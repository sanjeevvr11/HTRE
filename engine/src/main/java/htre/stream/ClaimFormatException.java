package htre.stream;

import java.io.IOException;

/** A claim file that does not follow the format in docs/DATA.md. The run stops: skipping lines would hide them. */
public final class ClaimFormatException extends IOException {

    private static final long serialVersionUID = 1L;

    public ClaimFormatException(String message) {
        super(message);
    }
}
