package htre.tables;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.MiniTables;
import htre.model.ClaimType;
import htre.model.Quarter;
import htre.model.TableType;
import htre.model.TableVersion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RawTablesTest {

    private static final Quarter Q1 = Quarter.parse("2026Q1");
    private static final Quarter Q2 = Quarter.parse("2026Q2");
    private static final String PTP_HEADER = "Column 1\tColumn 2\n\t\t\t\t\t9=not applicable\t\n";

    @TempDir
    Path root;

    /** Zips one table text the way CMS does, next to an .xlsx of the same table. */
    private void ptpZip(String zipName, String textName, String rows) throws IOException {
        Path folder = Files.createDirectories(root.resolve("ptp/PRA/2026Q1"));
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(folder.resolve(zipName)))) {
            zip.putNextEntry(new ZipEntry(textName.replaceAll("\\.\\w+$", ".xlsx")));
            zip.write(1);
            zip.putNextEntry(new ZipEntry(textName));
            zip.write((PTP_HEADER + rows).getBytes(ISO_8859_1));
        }
    }

    @Test
    void readsTheMiniTables() throws IOException {
        RawTables raw = new RawTables(MiniTables.FOLDER);
        for (ClaimType claimType : ClaimType.values()) {
            assertThat(raw.quarters(claimType)).containsExactly(Q1, Q2);
        }
        assertThat(raw.readPtp(ClaimType.PRA, Q1).counts()).isEqualTo(new PtpTable.Counts(8, 1, 2));
        assertThat(raw.readPtp(ClaimType.PRA, Q2).counts()).isEqualTo(new PtpTable.Counts(10, 1, 5));
        assertThat(raw.readMue(ClaimType.PRA, Q1).size()).isEqualTo(4);
        assertThat(raw.readMue(ClaimType.OPH, Q2).size()).isEqualTo(2);
    }

    @Test
    void joinsTheFourPartsOfAZippedTable() throws IOException {
        for (int part = 1; part <= 4; part++) {
            // CMS uses both .txt and .TXT.
            ptpZip("edits-ccipra-v320r0-f" + part + ".zip",
                    "ccipra-v320r0-f" + part + (part % 2 == 0 ? ".txt" : ".TXT"),
                    "X100" + part + "\tX2001\t\t20200101\t*\t1\tText " + part + "\r\n");
        }
        PtpTable table = new RawTables(root).readPtp(ClaimType.PRA, Q1);
        assertThat(table.size()).isEqualTo(4);
        assertThat(table.rationale(3)).isEqualTo("Text 4");
    }

    @Test
    void aMissingPartIsAnError() throws IOException {
        for (int part : new int[] {1, 2, 4}) {
            ptpZip("edits-f" + part + ".zip", "edits-f" + part + ".txt", "");
        }
        assertThatThrownBy(() -> new RawTables(root).readPtp(ClaimType.PRA, Q1))
                .isInstanceOf(TableFormatException.class).hasMessageContaining("expected files f1 to f4");
    }

    @Test
    void aPartDownloadedTwiceIsAnError() throws IOException {
        for (String name : new String[] {"edits-f1", "edits-f1 (1)", "edits-f2", "edits-f3", "edits-f4"}) {
            ptpZip(name + ".zip", "edits.txt", "");
        }
        assertThatThrownBy(() -> new RawTables(root).readPtp(ClaimType.PRA, Q1))
                .hasMessageContaining("expected files f1 to f4");
    }

    @Test
    void aZipWithoutTheTextFileIsAnError() throws IOException {
        ptpZip("edits.zip", "edits.pdf", "");
        assertThatThrownBy(() -> new RawTables(root).readPtp(ClaimType.PRA, Q1))
                .hasMessageContaining("no .txt file inside");
    }

    @Test
    void aMissingQuarterIsAnError() {
        assertThatThrownBy(() -> new RawTables(root).readMue(ClaimType.PRA, Q1))
                .isInstanceOf(TableFormatException.class).hasMessageContaining("MUE-PRA-2026Q1: no files in");
    }

    @ParameterizedTest
    @CsvSource({
        "PTP, PRA, 2026Q1, x.zip!ccipra-v320r0-f1.TXT",
        "PTP, OPH, 2027Q1, x.zip!ccioph-v330r0-f4.txt",
        "MUE, PRA, 2026Q4, x.zip!MCR_MUE_PractitionerServices_Eff_10-01-2026.csv",
        "MUE, OPH, 2027Q1, x.zip!MCR_MUE_OutpatientHospitalServices_Eff_01-01-2027_R1.csv",
        "PTP, PRA, 2026Q1, my-own-table.txt"})
    void acceptsCmsNamesInTheRightFolderAndUnknownNames(TableType type, ClaimType claim, String quarter, String name) {
        TableVersion version = new TableVersion(type, claim, Quarter.parse(quarter));
        assertThatCode(() -> RawTables.checkName(name, version)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ccipra-v321r0-f1.txt", "ccioph-v320r0-f1.txt"})
    void rejectsAFileSavedInTheWrongFolder(String name) {
        assertThatThrownBy(() -> RawTables.checkName(name, new TableVersion(TableType.PTP, ClaimType.PRA, Q1)))
                .isInstanceOf(TableFormatException.class).hasMessageContaining("it is in the folder for PTP-PRA-2026Q1");
    }
}
