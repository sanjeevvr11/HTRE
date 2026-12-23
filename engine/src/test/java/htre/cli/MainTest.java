package htre.cli;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MainTest {

    @Test
    void versionIsFilledInByTheBuild() {
        assertThat(Main.version()).matches("\\d+\\.\\d+\\.\\d+");
    }

    @Test
    void versionLineNamesTheAppAndJavaRelease() {
        assertThat(Main.versionLine()).startsWith("htre ").contains("Java 21");
    }
}
