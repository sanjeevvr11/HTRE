package htre.stream;

/**
 * Whole claims cut out of a claim file, still as text. {@link ClaimParser} reads it on a worker thread.
 *
 * @param bytes the first {@code length} of them are used
 * @param firstRow row number in the file, for error messages
 * @param rows how many claim lines it has
 */
record ClaimChunk(byte[] bytes, int length, long firstRow, int rows, String source) {
}
