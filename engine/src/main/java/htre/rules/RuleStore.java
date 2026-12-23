package htre.rules;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Keeps every version of every custom rule, one JSON file per rule ID. Saving adds a version and never changes an old
 * one. A new version is a draft until it is published. At most one version of a rule is active.
 */
public final class RuleStore {

    private static final Pattern NUMBERED_ID = Pattern.compile("R-(\\d{1,8})");
    private static final int FIRST_NUMBER = 101;
    private static final ObjectMapper JSON = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    public enum Status {
        /** Never published. */
        DRAFT,
        ACTIVE,
        /** Was active once. */
        RETIRED
    }

    public enum Change {
        SAVED,
        PUBLISHED,
        RETIRED
    }

    /** @param text the plain-language request it was drafted from, or null */
    public record Version(int number, Instant savedAt, Rule rule, String text, Status status) {
    }

    public record Event(Instant at, Change change, int version) {
    }

    /** One rule with all its versions, oldest first. */
    public record History(String id, List<Version> versions, List<Event> events) {

        public Version latest() {
            return versions.getLast();
        }

        /** @return null if no version is active */
        public Version active() {
            return versions.stream().filter(v -> v.status() == Status.ACTIVE).findFirst().orElse(null);
        }

        /** @throws NoSuchElementException if there is no such version */
        public Version version(int number) {
            if (number < 1 || number > versions.size()) {
                throw new NoSuchElementException("rule " + id + " has no version " + number);
            }
            return versions.get(number - 1);
        }
    }

    private final Path folder;
    private final Clock clock;

    public RuleStore(Path folder) {
        this(folder, Clock.systemUTC());
    }

    RuleStore(Path folder, Clock clock) {
        this.folder = folder;
        this.clock = clock;
    }

    /** Adds the rule as a new draft version. */
    public synchronized Version save(Rule rule, String text) throws IOException {
        List<Version> versions = new ArrayList<>();
        List<Event> events = new ArrayList<>();
        if (exists(rule.id())) {
            History old = get(rule.id());
            versions.addAll(old.versions());
            events.addAll(old.events());
        }
        Version added = new Version(versions.size() + 1, now(), rule, text, Status.DRAFT);
        versions.add(added);
        events.add(new Event(added.savedAt(), Change.SAVED, added.number()));
        write(new History(rule.id(), versions, events));
        return added;
    }

    /** Makes one version active. The version that was active before is retired. */
    public synchronized Version publish(String id, int number) throws IOException {
        History old = get(id);
        old.version(number);
        return change(old, number, Change.PUBLISHED).version(number);
    }

    /** Switches the active version off. */
    public synchronized void retire(String id) throws IOException {
        History old = get(id);
        if (old.active() == null) {
            throw new NoSuchElementException("rule " + id + " is not active");
        }
        change(old, old.active().number(), Change.RETIRED);
    }

    private History change(History old, int number, Change change) throws IOException {
        List<Version> versions = new ArrayList<>();
        for (Version v : old.versions()) {
            Status status = v.status();
            if (v.number() == number) {
                status = change == Change.PUBLISHED ? Status.ACTIVE : Status.RETIRED;
            } else if (status == Status.ACTIVE) {
                status = Status.RETIRED;
            }
            versions.add(new Version(v.number(), v.savedAt(), v.rule(), v.text(), status));
        }
        List<Event> events = new ArrayList<>(old.events());
        events.add(new Event(now(), change, number));
        History changed = new History(old.id(), versions, events);
        write(changed);
        return changed;
    }

    /** All rules, by ID. */
    public synchronized List<History> all() throws IOException {
        if (!Files.isDirectory(folder)) {
            return List.of();
        }
        List<History> rules = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".json")).sorted().toList()) {
                rules.add(read(file));
            }
        }
        return rules;
    }

    /** @throws NoSuchElementException if there is no such rule */
    public synchronized History get(String id) throws IOException {
        if (!exists(id)) {
            throw new NoSuchElementException("there is no rule " + id);
        }
        return read(file(id));
    }

    /** The active version of every rule, ready for the claim stream, by ID. */
    public List<CompiledRule> compileActive() throws IOException {
        return all().stream().map(History::active).filter(v -> v != null)
                .map(v -> new CompiledRule(v.rule(), v.number())).toList();
    }

    /** An unused ID such as R-104. */
    public String nextId() throws IOException {
        int next = FIRST_NUMBER;
        for (History rule : all()) {
            Matcher m = NUMBERED_ID.matcher(rule.id());
            if (m.matches()) {
                next = Math.max(next, Integer.parseInt(m.group(1)) + 1);
            }
        }
        return "R-" + next;
    }

    /** Compares names exactly: some file systems would find r-101 when asked for R-101. */
    private boolean exists(String id) throws IOException {
        if (!Files.isDirectory(folder)) {
            return false;
        }
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                if (name.equals(id + ".json")) {
                    return true;
                }
                if (name.equalsIgnoreCase(id + ".json")) {
                    throw new IOException("rule " + id + " differs only in upper and lower case from " + name);
                }
            }
        }
        return false;
    }

    private Path file(String id) {
        return folder.resolve(id + ".json");
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private void write(History rule) throws IOException {
        ObjectNode json = JSON.createObjectNode();
        json.put("id", rule.id());
        ArrayNode versions = json.putArray("versions");
        for (Version v : rule.versions()) {
            ObjectNode version = versions.addObject();
            version.put("version", v.number()).put("status", v.status().name()).put("saved_at", v.savedAt().toString());
            if (v.text() != null) {
                version.put("text", v.text());
            }
            version.set("rule", RuleJson.write(v.rule()));
        }
        ArrayNode events = json.putArray("history");
        for (Event e : rule.events()) {
            events.addObject().put("at", e.at().toString()).put("change", e.change().name()).put("version", e.version());
        }
        Files.createDirectories(folder);
        Path part = Files.createTempFile(folder, rule.id(), ".part");
        try {
            JSON.writeValue(part.toFile(), json);
            Files.move(part, file(rule.id()), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    private static History read(Path file) throws IOException {
        try {
            JsonNode json = JSON.readTree(file.toFile());
            List<Version> versions = new ArrayList<>();
            for (JsonNode v : json.required("versions")) {
                versions.add(new Version(v.required("version").intValue(), Instant.parse(v.required("saved_at").asText()),
                        RuleJson.parse(v.required("rule")), v.path("text").textValue(),
                        Status.valueOf(v.required("status").asText())));
            }
            List<Event> events = new ArrayList<>();
            for (JsonNode e : json.required("history")) {
                events.add(new Event(Instant.parse(e.required("at").asText()),
                        Change.valueOf(e.required("change").asText()), e.required("version").intValue()));
            }
            return new History(json.required("id").asText(), List.copyOf(versions), List.copyOf(events));
        } catch (RuleFormatException | RuntimeException e) {
            throw new IOException(file + " is not a valid rule file: " + e.getMessage(), e);
        }
    }
}
