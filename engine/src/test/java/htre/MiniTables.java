package htre;

import java.nio.file.Path;

/** Location of the small synthetic tables in testdata/. Gradle runs tests from the engine folder. */
public final class MiniTables {

    public static final Path FOLDER = Path.of("..", "testdata", "mini_tables");

    private MiniTables() {
    }
}
