package htre.rules.draft;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import htre.config.OllamaSettings;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** Asks a local Ollama model for JSON that follows a schema. */
final class OllamaClient {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final OllamaSettings settings;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();

    OllamaClient(OllamaSettings settings) {
        this.settings = settings;
    }

    /** @throws IOException if Ollama is not running, has no such model, is too slow or does not return JSON */
    JsonNode generate(String system, String prompt, JsonNode schema) throws IOException {
        ObjectNode body = JSON.createObjectNode();
        body.put("model", settings.model()).put("system", system).put("prompt", prompt).put("stream", false);
        body.set("format", schema);
        body.putObject("options").put("temperature", 0);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(settings.url()).resolve("/api/generate"))
                    .timeout(Duration.ofSeconds(settings.timeoutSeconds()))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IOException("Ollama answered " + response.statusCode() + ": " + response.body().strip());
            }
            return JSON.readTree(JSON.readTree(response.body()).path("response").asText());
        } catch (JsonProcessingException e) {
            throw new IOException("Ollama did not return JSON", e);
        } catch (IllegalArgumentException e) {
            throw new IOException("not a valid Ollama address: " + settings.url(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting for Ollama", e);
        }
    }
}
