package htre.rules.draft;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import htre.rules.draft.LanguageModel.ModelException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;

/** Sends JSON to a language model, and turns every failure into a reason that names the model. */
final class ModelHttp {

    static final ObjectMapper JSON = new ObjectMapper();

    private final String name;
    private final String unreachable;
    private final Duration timeout;
    private final HttpClient http;

    /** @param unreachable the reason to give if nothing answers at the address */
    ModelHttp(String name, String unreachable, int connectSeconds, int timeoutSeconds) {
        this.name = name;
        this.unreachable = unreachable;
        this.timeout = Duration.ofSeconds(timeoutSeconds);
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(connectSeconds)).build();
    }

    JsonNode post(String url, Map<String, String> headers, JsonNode body) throws ModelException {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
            headers.forEach(request::header);
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new ModelException(name + " answered " + response.statusCode() + ": " + reason(response.body()));
            }
            return parse(response.body());
        } catch (ModelException e) {
            throw e;
        } catch (ConnectException e) {
            throw new ModelException(unreachable, e);
        } catch (HttpTimeoutException e) {
            throw new ModelException(name + " took too long", e);
        } catch (IllegalArgumentException e) {
            // Not e.getMessage(), which can hold a header value and so the key.
            throw new ModelException("the address or key of " + name + " is not valid");
        } catch (IOException e) {
            throw new ModelException("the connection to " + name + " failed", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ModelException("interrupted while waiting for " + name, e);
        }
    }

    JsonNode parse(String text) throws ModelException {
        try {
            return JSON.readTree(text);
        } catch (JsonProcessingException e) {
            throw new ModelException(name + " did not return JSON", e);
        }
    }

    /** Ollama sends {"error": "text"}, Gemini sends {"error": {"message": "text"}}. */
    private static String reason(String body) {
        try {
            JsonNode error = JSON.readTree(body).path("error");
            String text = error.path("message").asText(error.asText());
            return text.isEmpty() ? body.strip() : text.strip().replaceFirst("\\.$", "");
        } catch (JsonProcessingException e) {
            return body.strip();
        }
    }
}
