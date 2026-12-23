package htre.model;

/** MUE adjudication indicator: how units are compared with the MUE value. */
public enum Mai {
    /** 1: each line on its own. */
    LINE,
    /** 2: all lines of the code on one date of service, set by policy. */
    DATE_OF_SERVICE_POLICY,
    /** 3: all lines of the code on one date of service, set by clinical benchmarks. */
    DATE_OF_SERVICE_CLINICAL;

    /** The number CMS uses, 1 to 3. */
    public int code() {
        return ordinal() + 1;
    }

    public static Mai ofCode(int code) {
        if (code < 1 || code > 3) {
            throw new IllegalArgumentException("MUE adjudication indicator must be 1 to 3, not " + code);
        }
        return values()[code - 1];
    }
}
