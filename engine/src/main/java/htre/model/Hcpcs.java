package htre.model;

/** Packs five-character HCPCS/CPT codes into an int (base 36), and code pairs into a long. */
public final class Hcpcs {

    public static final int LENGTH = 5;
    private static final int RADIX = 36;

    private Hcpcs() {
    }

    /** @throws IllegalArgumentException unless the code is exactly five letters (either case) or digits */
    public static int encode(String code) {
        int packed = tryEncode(code);
        if (packed < 0) {
            throw new IllegalArgumentException("not a HCPCS code: '" + code + "'");
        }
        return packed;
    }

    /** Like {@link #encode}, but returns -1 for an invalid code. */
    public static int tryEncode(String code) {
        if (code.length() != LENGTH) {
            return -1;
        }
        int packed = 0;
        for (int i = 0; i < LENGTH; i++) {
            int digit = digit(code.charAt(i));
            if (digit < 0) {
                return -1;
            }
            packed = packed * RADIX + digit;
        }
        return packed;
    }

    /** Like {@link #tryEncode(String)}, for the five ASCII characters at {@code start}. */
    public static int tryEncode(byte[] text, int start) {
        int packed = 0;
        for (int i = start; i < start + LENGTH; i++) {
            int digit = digit((char) (text[i] & 0xFF));
            if (digit < 0) {
                return -1;
            }
            packed = packed * RADIX + digit;
        }
        return packed;
    }

    public static String decode(int packed) {
        char[] code = new char[LENGTH];
        for (int i = LENGTH - 1; i >= 0; i--) {
            code[i] = Character.toUpperCase(Character.forDigit(packed % RADIX, RADIX));
            packed /= RADIX;
        }
        return new String(code);
    }

    /** Key of a PTP edit. The order matters: column 2 is the code that gets denied. */
    public static long pairKey(int column1, int column2) {
        return ((long) column1 << 32) | column2;
    }

    public static int column1(long pairKey) {
        return (int) (pairKey >>> 32);
    }

    public static int column2(long pairKey) {
        return (int) pairKey;
    }

    // Character.digit would also accept non-ASCII digits.
    static int digit(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'A' && c <= 'Z') {
            return c - 'A' + 10;
        }
        if (c >= 'a' && c <= 'z') {
            return c - 'a' + 10;
        }
        return -1;
    }
}
