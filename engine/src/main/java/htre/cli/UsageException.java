package htre.cli;

/** The command line is wrong. Main prints the message and the usage text. */
final class UsageException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    UsageException(String message) {
        super(message);
    }
}
