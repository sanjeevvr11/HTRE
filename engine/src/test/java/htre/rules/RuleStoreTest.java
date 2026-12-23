package htre.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.rules.RuleStore.Change;
import htre.rules.RuleStore.Event;
import htre.rules.RuleStore.Status;
import htre.rules.RuleStore.Version;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.NoSuchElementException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RuleStoreTest {

    private static final Instant NOW = Instant.parse("2026-12-23T09:00:00Z");

    @TempDir
    Path folder;
    private RuleStore store;

    @BeforeEach
    void open() {
        store = reopen();
    }

    private RuleStore reopen() {
        return new RuleStore(folder.resolve("rules"), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static Rule rule(String id, int units) throws RuleFormatException {
        return RuleJson.parse("{\"id\":\"%s\",\"action\":\"FLAG\",\"message\":\"m\",\"when\":{\"units_gt\":%d}}"
                .formatted(id, units));
    }

    @Test
    void everySaveAddsADraftVersion() throws Exception {
        assertThat(store.all()).isEmpty();
        Version first = store.save(rule("R-101", 4), "flag above 4 units");
        store.save(rule("R-101", 5), null);
        RuleStore.History history = reopen().get("R-101");
        assertThat(history.versions()).extracting(Version::number).containsExactly(1, 2);
        assertThat(history.versions()).extracting(Version::status).containsOnly(Status.DRAFT);
        assertThat(history.versions().getFirst()).isEqualTo(first);
        assertThat(first.text()).isEqualTo("flag above 4 units");
        assertThat(first.savedAt()).isEqualTo(NOW);
        assertThat(store.compileActive()).as("drafts never run").isEmpty();
    }

    @Test
    void onlyOneVersionIsActive() throws Exception {
        store.save(rule("R-101", 4), null);
        store.save(rule("R-101", 5), null);
        store.publish("R-101", 1);
        assertThat(store.compileActive()).extracting(CompiledRule::ruleId).containsExactly("CUSTOM:R-101@v1");
        store.publish("R-101", 2);
        assertThat(store.compileActive()).extracting(CompiledRule::ruleId).containsExactly("CUSTOM:R-101@v2");
        assertThat(store.get("R-101").version(1).status()).isEqualTo(Status.RETIRED);

        store.publish("R-101", 1);
        assertThat(store.get("R-101").active().number()).as("going back is possible").isEqualTo(1);
        store.retire("R-101");
        assertThat(store.compileActive()).isEmpty();
        assertThat(store.get("R-101").versions()).extracting(v -> v.rule().when().unitsGt()).containsExactly(4, 5);
        assertThat(store.get("R-101").events()).containsExactly(new Event(NOW, Change.SAVED, 1),
                new Event(NOW, Change.SAVED, 2), new Event(NOW, Change.PUBLISHED, 1),
                new Event(NOW, Change.PUBLISHED, 2), new Event(NOW, Change.PUBLISHED, 1),
                new Event(NOW, Change.RETIRED, 1));
    }

    @Test
    void picksTheNextFreeId() throws Exception {
        assertThat(store.nextId()).isEqualTo("R-101");
        store.save(rule("R-107", 4), null);
        store.save(rule("other", 4), null);
        assertThat(store.nextId()).isEqualTo("R-108");
    }

    @Test
    void reportsWhatIsMissingOrBroken() throws Exception {
        assertThatThrownBy(() -> store.get("R-1")).isInstanceOf(NoSuchElementException.class);
        store.save(rule("R-101", 4), null);
        assertThatThrownBy(() -> store.publish("R-101", 2)).hasMessage("rule R-101 has no version 2");
        assertThatThrownBy(() -> store.retire("R-101")).hasMessage("rule R-101 is not active");
        assertThatThrownBy(() -> store.save(rule("r-101", 4), null)).isInstanceOf(IOException.class)
                .hasMessageContaining("upper and lower case");
        Files.writeString(folder.resolve("rules/R-102.json"), "{}");
        assertThatThrownBy(store::all).isInstanceOf(IOException.class).hasMessageContaining("R-102.json");
    }
}
