package htre.rules.draft;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.config.GeminiSettings;
import java.util.Map;

/**
 * Asks Google's Gemini API. It uses the generateContent method, because the newer Interactions API stores every request
 * unless told otherwise.
 *
 * @see <a href="https://ai.google.dev/gemini-api/docs/generate-content/structured-output">Structured outputs</a>
 */
final class GeminiClient implements LanguageModel {

    private static final int CONNECT_SECONDS = 5;

    private final GeminiSettings settings;
    private final ModelHttp http;

    GeminiClient(GeminiSettings settings) {
        this.settings = settings;
        this.http = new ModelHttp("Gemini", "Gemini cannot be reached", CONNECT_SECONDS, settings.timeoutSeconds());
    }

    @Override
    public JsonNode generate(String system, String prompt, JsonNode schema) throws ModelException {
        if (settings.apiKey() == null) {
            throw new ModelException("no Gemini key is set");
        }
        ObjectNode body = ModelHttp.JSON.createObjectNode();
        body.putObject("systemInstruction").putArray("parts").addObject().put("text", system);
        body.putArray("contents").addObject().put("role", "user").putArray("parts").addObject().put("text", prompt);
        body.putObject("generationConfig").putObject("responseFormat").putObject("text")
                .put("mimeType", "APPLICATION_JSON").set("schema", schema);
        // The key goes in a header, not in the address, because addresses end up in logs.
        JsonNode answer = http.post(settings.url() + "/v1beta/models/" + settings.model() + ":generateContent",
                Map.of("x-goog-api-key", settings.apiKey()), body);
        StringBuilder text = new StringBuilder();
        for (JsonNode part : answer.at("/candidates/0/content/parts")) {
            if (!part.path("thought").asBoolean()) {
                text.append(part.path("text").asText());
            }
        }
        if (text.isEmpty()) {
            throw new ModelException("Gemini gave no answer");
        }
        return http.parse(text.toString());
    }
}
