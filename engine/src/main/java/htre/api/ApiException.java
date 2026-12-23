package htre.api;

/** A request that cannot be served as it is. The message goes to the user. */
final class ApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    ApiException(String message) {
        super(message);
    }
}
