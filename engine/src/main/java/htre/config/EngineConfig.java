package htre.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import htre.model.Quarter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** The settings from config/engine.yaml that the engine uses so far. */
public record EngineConfig(Path tablesDir, List<Quarter> preloadQuarters) {

    public static final Path DEFAULT_FILE = Path.of("config", "engine.yaml");

    public static EngineConfig read(Path file) throws IOException {
        JsonNode root = new YAMLMapper().readTree(file.toFile());
        List<Quarter> quarters = new ArrayList<>();
        for (JsonNode quarter : required(root, "preload_quarters", file)) {
            quarters.add(Quarter.parse(quarter.asText()));
        }
        return new EngineConfig(Path.of(required(root, "tables_dir", file).asText()), List.copyOf(quarters));
    }

    private static JsonNode required(JsonNode root, String name, Path file) throws IOException {
        JsonNode value = root.get(name);
        if (value == null || value.isNull()) {
            throw new IOException(file + ": missing setting '" + name + "'");
        }
        return value;
    }
}
