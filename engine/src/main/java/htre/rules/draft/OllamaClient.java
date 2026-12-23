package htre.rules.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.config.OllamaSettings;
import java.util.Map;

/** Asks a local Ollama model. */
final class OllamaClient implements LanguageModel {

    private static final int CONNECT_SECONDS = 2;

    private final OllamaSettings settings;
    private final ModelHttp http;

    OllamaClient(OllamaSettings settings) {
        this.settings = settings;
        this.http = new ModelHttp("Ollama", "Ollama is not running", CONNECT_SECONDS, settings.timeoutSeconds());
    }

    @Override
    public JsonNode generate(String system, String prompt, JsonNode schema) throws ModelException {
        ObjectNode body = ModelHttp.JSON.createObjectNode();
        body.put("model", settings.model()).put("system", system).put("prompt", prompt).put("stream", false);
        body.set("format", schema);
        body.putObject("options").put("temperature", 0);
        return http.parse(http.post(settings.url() + "/api/generate", Map.of(), body).path("response").asText());
    }
}
