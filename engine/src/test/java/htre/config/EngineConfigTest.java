package htre.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.model.Quarter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EngineConfigTest {

    @Test
    void readsTheCommittedConfig() throws IOException {
        EngineConfig config = EngineConfig.read(Path.of("..").resolve(EngineConfig.DEFAULT_FILE));
        assertThat(config.tablesDir()).isEqualTo(Path.of("data", "tables"));
        assertThat(config.preloadQuarters()).startsWith(Quarter.parse("2026Q1")).hasSize(4);
        assertThat(config.threads()).isPositive();
        assertThat(config.ptp()).isEqualTo(PtpSettings.DEFAULT);
        assertThat(config.modifiers().anatomic()).contains("LT", "RI");
        assertThat(config.modifiers().globalSurgery()).contains("25");
        assertThat(config.modifiers().other()).contains("59", "XU");
    }

    @Test
    void rejectsAnUnknownModifierScope(@TempDir Path folder) throws IOException {
        Path file = Files.writeString(folder.resolve("engine.yaml"), """
                tables_dir: data/tables
                preload_quarters: [2026Q1]
                threads: 0
                ptp: {modifier_scope: column1}
                """);
        assertThatThrownBy(() -> EngineConfig.read(file)).hasMessageContaining("must be either or column2_only");
    }

    @Test
    void namesAMissingSetting(@TempDir Path folder) throws IOException {
        Path file = Files.writeString(folder.resolve("engine.yaml"), "tables_dir: data/tables\n");
        assertThatThrownBy(() -> EngineConfig.read(file)).hasMessageContaining("missing setting 'preload_quarters'");
    }
}
