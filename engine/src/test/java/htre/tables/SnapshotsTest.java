package htre.tables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.MiniTables;
import htre.model.ClaimType;
import htre.model.Quarter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SnapshotsTest {

    private static final Quarter Q1 = Quarter.parse("2026Q1");
    private static final Quarter Q2 = Quarter.parse("2026Q2");

    @TempDir
    Path folder;
    private Snapshots snapshots;
    private PtpTable ptp;
    private MueTable mue;
    private Path ptpFile;

    @BeforeEach
    void writeSnapshots() throws IOException {
        RawTables raw = new RawTables(MiniTables.FOLDER);
        ptp = raw.readPtp(ClaimType.PRA, Q1);
        mue = raw.readMue(ClaimType.PRA, Q1);
        snapshots = new Snapshots(folder);
        snapshots.write(ptp);
        snapshots.write(mue);
        ptpFile = snapshots.file(ptp.version());
    }

    @Test
    void ptpSurvivesTheRoundTrip() throws IOException {
        PtpTable read = snapshots.readPtp(ClaimType.PRA, Q1);
        assertThat(read.version()).isEqualTo(ptp.version());
        assertThat(read.counts()).isEqualTo(ptp.counts());
        assertThat(read.size()).isEqualTo(ptp.size()).isPositive();
        for (int row = 0; row < ptp.size(); row++) {
            assertThat(read.pair(row)).isEqualTo(ptp.pair(row));
            assertThat(read.effectiveDay(row)).isEqualTo(ptp.effectiveDay(row));
            assertThat(read.deletionDay(row)).isEqualTo(ptp.deletionDay(row));
            assertThat(read.modifierIndicator(row)).isEqualTo(ptp.modifierIndicator(row));
            assertThat(read.rationale(row)).isEqualTo(ptp.rationale(row));
        }
    }

    @Test
    void mueSurvivesTheRoundTrip() throws IOException {
        MueTable read = snapshots.readMue(ClaimType.PRA, Q1);
        assertThat(read.version()).isEqualTo(mue.version());
        assertThat(read.edits()).isEqualTo(mue.edits()).hasSize(4);
    }

    @Test
    void theSameTableGivesTheSameFileAndNoLeftovers() throws IOException {
        byte[] first = Files.readAllBytes(ptpFile);
        snapshots.write(ptp);
        assertThat(Files.readAllBytes(ptpFile)).isEqualTo(first);
        try (Stream<Path> files = Files.list(folder)) {
            assertThat(files.map(f -> f.getFileName().toString()))
                    .containsExactlyInAnyOrder("PTP-PRA-2026Q1.bin", "MUE-PRA-2026Q1.bin");
        }
    }

    @Test
    void listsQuartersPerClaimType() throws IOException {
        Files.createFile(folder.resolve("notes.txt"));
        assertThat(snapshots.quarters(ClaimType.PRA)).containsExactly(Q1);
        assertThat(snapshots.quarters(ClaimType.OPH)).isEmpty();
        assertThat(new Snapshots(folder.resolve("missing")).quarters(ClaimType.PRA)).isEmpty();
    }

    @Test
    void aMissingSnapshotSaysHowToMakeOne() {
        assertThatThrownBy(() -> snapshots.readPtp(ClaimType.PRA, Q2))
                .isInstanceOf(TableFormatException.class).hasMessageContaining("tables build");
    }

    @Test
    void aSnapshotCutOffAnywhereIsRejected() throws IOException {
        byte[] whole = Files.readAllBytes(ptpFile);
        for (int length = 0; length < whole.length; length++) {
            Files.write(ptpFile, Arrays.copyOf(whole, length));
            assertThatThrownBy(() -> snapshots.readPtp(ClaimType.PRA, Q1)).isInstanceOf(TableFormatException.class);
        }
    }

    @Test
    void aChangedByteAnywhereIsRejected() throws IOException {
        byte[] whole = Files.readAllBytes(ptpFile);
        for (int i = 0; i < whole.length; i++) {
            byte[] changed = whole.clone();
            changed[i] ^= 1;
            Files.write(ptpFile, changed);
            assertThatThrownBy(() -> snapshots.readPtp(ClaimType.PRA, Q1)).isInstanceOf(TableFormatException.class);
        }
    }

    @Test
    void aSnapshotOfAnotherVersionIsRejected() throws IOException {
        Files.move(ptpFile, folder.resolve("PTP-PRA-2026Q2.bin"));
        assertThatThrownBy(() -> snapshots.readPtp(ClaimType.PRA, Q2))
                .isInstanceOf(TableFormatException.class).hasMessageContaining("holds PTP-PRA-2026Q1");
    }
}
