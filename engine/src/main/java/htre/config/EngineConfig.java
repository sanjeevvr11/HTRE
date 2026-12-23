package htre.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import htre.model.Quarter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The settings from config/engine.yaml, and the modifier list next to it.
 *
 * @param threads worker threads, already resolved to at least 1
 */
public record EngineConfig(Path tablesDir, List<Quarter> preloadQuarters, int threads, PtpSettings ptp,
        NcciModifiers modifiers, Path rulesDir, GeminiSettings gemini, OllamaSettings ollama) {

    public static final Path DEFAULT_FILE = Path.of("config", "engine.yaml");
    private static final String MODIFIERS_FILE = "ncci_modifiers.yaml";

    public static EngineConfig read(Path file) throws IOException {
        JsonNode root = new YAMLMapper().readTree(file.toFile());
        List<Quarter> quarters = new ArrayList<>();
        for (JsonNode quarter : required(root, "preload_quarters", file)) {
            quarters.add(Quarter.parse(quarter.asText()));
        }
        int threads = required(root, "threads", file).asInt(-1);
        if (threads < 0) {
            throw new IOException(file + ": threads must be 0 or more");
        }
        return new EngineConfig(
                Path.of(required(root, "tables_dir", file).asText()),
                List.copyOf(quarters),
                threads == 0 ? Runtime.getRuntime().availableProcessors() : threads,
                ptp(required(root, "ptp", file), file),
                modifiers(file.resolveSibling(MODIFIERS_FILE)),
                Path.of(required(root, "rules_dir", file).asText()),
                gemini(required(root, "gemini", file), file),
                ollama(required(root, "ollama", file), file));
    }

    private static PtpSettings ptp(JsonNode ptp, Path file) throws IOException {
        String scope = required(ptp, "modifier_scope", file).asText();
        if (!scope.equals("either") && !scope.equals("column2_only")) {
            throw new IOException(file + ": modifier_scope must be either or column2_only, not " + scope);
        }
        return new PtpSettings(
                scope.equals("column2_only"),
                flag(ptp, "deletion_date_inclusive", file),
                flag(ptp, "same_anatomic_modifier_blocks_bypass", file),
                flag(ptp, "ignore_59_x_on_em", file));
    }

    private static GeminiSettings gemini(JsonNode gemini, Path file) throws IOException {
        String key = System.getenv(GeminiSettings.KEY_VARIABLE);
        return new GeminiSettings(required(gemini, "url", file).asText(), required(gemini, "model", file).asText(),
                timeout(gemini, file), key == null || key.isBlank() ? null : key.strip());
    }

    private static OllamaSettings ollama(JsonNode ollama, Path file) throws IOException {
        return new OllamaSettings(required(ollama, "url", file).asText(), required(ollama, "model", file).asText(),
                timeout(ollama, file));
    }

    private static int timeout(JsonNode model, Path file) throws IOException {
        int timeout = required(model, "timeout_seconds", file).asInt();
        if (timeout < 1) {
            throw new IOException(file + ": timeout_seconds must be 1 or more");
        }
        return timeout;
    }

    private static NcciModifiers modifiers(Path file) throws IOException {
        JsonNode root = new YAMLMapper().readTree(file.toFile());
        return new NcciModifiers(texts(root, "anatomic", file), texts(root, "global_surgery", file),
                texts(root, "other", file));
    }

    private static List<String> texts(JsonNode root, String name, Path file) throws IOException {
        List<String> texts = new ArrayList<>();
        for (JsonNode text : required(root, name, file)) {
            texts.add(text.asText());
        }
        return List.copyOf(texts);
    }

    private static boolean flag(JsonNode root, String name, Path file) throws IOException {
        JsonNode value = required(root, name, file);
        if (!value.isBoolean()) {
            throw new IOException(file + ": " + name + " must be true or false");
        }
        return value.booleanValue();
    }

    private static JsonNode required(JsonNode root, String name, Path file) throws IOException {
        JsonNode value = root.get(name);
        if (value == null || value.isNull()) {
            throw new IOException(file + ": missing setting '" + name + "'");
        }
        return value;
    }
}
