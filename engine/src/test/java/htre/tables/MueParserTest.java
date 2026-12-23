package htre.tables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.Mai;
import htre.model.Quarter;
import htre.model.TableType;
import htre.model.TableVersion;
import java.io.IOException;
import java.io.StringReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MueParserTest {

    private static final String HEADER = "\"Copyright \u00ae notice, with a comma\nand a \"\"quoted\"\" word.\",,,\r\n"
            + "\"HCPCS/\nCPT Code\",Practitioner Services MUE Values,MUE Adjudication Indicator,MUE Rationale\r\n";

    private static MueTable parse(String text) throws IOException {
        MueTable.Builder table = new MueTable.Builder(
                new TableVersion(TableType.MUE, ClaimType.PRA, Quarter.parse("2026Q1")));
        int count = MueParser.parse(new StringReader(text), "test.csv", table::add);
        MueTable built = table.build();
        assertThat(count).isEqualTo(built.size());
        return built;
    }

    @Test
    void readsTheThreeIndicatorTextsThatCmsUses() throws IOException {
        MueTable table = parse(HEADER
                + "X4001,2,1 Line Edit,Clinical: Data\r\n"
                + "X4002,0,2 Date of Service Edit: Policy,\"Code Descriptor, CPT Instruction\"\r\n"
                + "X4003,150,3 Date of Service Edit: Clinical,Nature of Analyte");
        assertThat(table.find(Hcpcs.encode("X4001"))).isEqualTo(new MueEdit(2, Mai.LINE, "Clinical: Data"));
        assertThat(table.find(Hcpcs.encode("X4002")))
                .isEqualTo(new MueEdit(0, Mai.DATE_OF_SERVICE_POLICY, "Code Descriptor, CPT Instruction"));
        assertThat(table.find(Hcpcs.encode("X4003")))
                .isEqualTo(new MueEdit(150, Mai.DATE_OF_SERVICE_CLINICAL, "Nature of Analyte"));
        assertThat(table.find(Hcpcs.encode("X4004"))).isNull();
    }

    @Test
    void ignoresEmptyRows() throws IOException {
        assertThat(parse(HEADER + "X4001,2,1 Line Edit,Data\r\n,,,\r\n\r\n").size()).isEqualTo(1);
    }

    @Test
    void aFileWithoutTheHeaderIsRejected() {
        assertThatThrownBy(() -> parse("a,b,c,d\n"))
                .isInstanceOf(TableFormatException.class).hasMessageContaining("test.csv: no header row");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            X4001,2,1 Line Edit                | expected 4 columns, found 3
            X400,2,1 Line Edit,Data            | not a HCPCS code
            X4001,two,1 Line Edit,Data         | two
            X4001,-1,1 Line Edit,Data          | negative
            X4001,2,4 Something new,Data       | adjudication indicator
            X4001,2,12 Something,Data          | adjudication indicator
            X4001,2,Line Edit,Data             | adjudication indicator
            X4001,2,"1 Line Edit,Data          | never closed
            """, quoteCharacter = '`')
    void aBadRowStopsTheParseAndNamesTheLine(String row, String problem) {
        // The preamble and the header take two lines each.
        assertThatThrownBy(() -> parse(HEADER + row + "\r\n"))
                .isInstanceOf(TableFormatException.class)
                .hasMessageContaining("test.csv line 5: ")
                .hasMessageContaining(problem);
    }

    @Test
    void aCodeListedTwiceIsRejected() {
        assertThatThrownBy(() -> parse(HEADER + "X4001,2,1 Line Edit,Data\r\nX4001,3,1 Line Edit,Data\r\n"))
                .isInstanceOf(TableFormatException.class).hasMessageContaining("line 6: code X4001 appears twice");
    }
}
