package htre.config;

/**
 * Which Gemini model drafts rules. Only the rule editor uses it, never the claim stream.
 *
 * @param apiKey from the environment, because it must never be in a file of this repository. Null switches Gemini off
 */
public record GeminiSettings(String url, String model, int timeoutSeconds, String apiKey) {

    public static final String KEY_VARIABLE = "GEMINI_API_KEY";

    /** Leaves out the key, so that it cannot end up in a log. */
    @Override
    public String toString() {
        return "GeminiSettings[" + url + ", " + model + ", " + (apiKey == null ? "no key" : "key set") + "]";
    }
}
