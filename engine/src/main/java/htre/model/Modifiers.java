package htre.model;

/** Packs up to four two-character modifiers into a long, 16 bits each, in claim order. 0 means none. */
public final class Modifiers {

    public static final int MAX = 4;
    /** Every packed single modifier is below this. */
    public static final int LIMIT = 36 * 36 + 1;
    private static final int BITS = 16;

    private Modifiers() {
    }

    /**
     * @param text modifiers joined with commas, such as {@code "59,LT"}, or empty
     * @throws IllegalArgumentException for a malformed modifier or more than four
     */
    public static long parse(String text) {
        if (text.isEmpty()) {
            return 0;
        }
        String[] parts = text.split(",", -1);
        if (parts.length > MAX) {
            throw new IllegalArgumentException("more than " + MAX + " modifiers: '" + text + "'");
        }
        long packed = 0;
        for (int i = 0; i < parts.length; i++) {
            packed |= (long) packOne(parts[i]) << (i * BITS);
        }
        return packed;
    }

    /** One modifier as a number from 1 to {@link #LIMIT} - 1. */
    public static int packOne(String modifier) {
        int first = modifier.length() == 2 ? Hcpcs.digit(modifier.charAt(0)) : -1;
        int second = modifier.length() == 2 ? Hcpcs.digit(modifier.charAt(1)) : -1;
        if (first < 0 || second < 0) {
            throw new IllegalArgumentException("not a modifier: '" + modifier + "'");
        }
        return first * 36 + second + 1;
    }

    /** The modifier at a position from 0 to 3, or 0 if there is none. */
    public static int at(long packed, int position) {
        return (int) (packed >>> (position * BITS)) & 0xFFFF;
    }
}
