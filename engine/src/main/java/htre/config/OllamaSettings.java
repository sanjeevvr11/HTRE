package htre.config;

/** Where the local language model runs. Only the rule editor uses it, never the claim stream. */
public record OllamaSettings(String url, String model, int timeoutSeconds) {
}
