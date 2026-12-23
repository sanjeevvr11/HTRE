package htre.cli;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The options of one command: {@code --name value}, or {@code --name} alone for a flag. */
final class Options {

    private final Map<String, String> values = new HashMap<>();

    /** @throws UsageException for an unknown or repeated option, or a missing value */
    static Options parse(List<String> args, Set<String> withValue, Set<String> flags) {
        Options options = new Options();
        for (int i = 0; i < args.size(); i++) {
            String name = args.get(i);
            String value = "";
            if (withValue.contains(name)) {
                if (++i == args.size()) {
                    throw new UsageException(name + " needs a value");
                }
                value = args.get(i);
            } else if (!flags.contains(name)) {
                throw new UsageException("unknown option " + name);
            }
            if (options.values.put(name, value) != null) {
                throw new UsageException(name + " is given twice");
            }
        }
        return options;
    }

    boolean has(String name) {
        return values.containsKey(name);
    }

    String get(String name) {
        return values.get(name);
    }

    Path required(String name) {
        if (!has(name)) {
            throw new UsageException(name + " is missing");
        }
        return Path.of(get(name));
    }

    Path path(String name, Path otherwise) {
        return has(name) ? Path.of(get(name)) : otherwise;
    }
}
