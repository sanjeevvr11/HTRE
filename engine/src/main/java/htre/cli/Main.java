package htre.cli;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Properties;

/** Command-line entry point. Later phases add subcommands (tables, run, bench, reload-demo, diff). */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        System.out.println(versionLine());
    }

    static String versionLine() {
        return "htre " + version() + " (Java " + Runtime.version().feature() + ")";
    }

    static String version() {
        Properties props = new Properties();
        try (InputStream in = Main.class.getResourceAsStream("/htre/version.properties")) {
            if (in == null) {
                throw new IllegalStateException("version.properties is missing from the classpath");
            }
            props.load(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return props.getProperty("version");
    }
}
