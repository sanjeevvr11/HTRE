package htre.tables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.model.Hcpcs;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class PtpParserTest {

    private static final String HEADER = """
            Copyright notice\t\t\t\t\t\t\r
            Column1/Column2 Edits\t\t\t\t\t\t\r
            Column 1\tColumn 2\t*=in existence\tEffective\tDeletion\tModifier\tPTP Edit Rationale\r
            \t\tprior to 1996\tDate\tDate\t0=not allowed\t\r
            \t\t\t\t*=no data\t1=allowed\t\r
            \t\t\t\t\t9=not applicable\t\r
            """;

    private record Row(String column1, String column2, LocalDate effective, LocalDate deletion, int indicator,
            String rationale) {
    }

    private static List<Row> parse(String text) throws IOException {
        List<Row> rows = new ArrayList<>();
        int count = PtpParser.parse(new BufferedReader(new StringReader(text)), "test.txt",
                (c1, c2, effective, deletion, indicator, rationale) -> rows.add(new Row(
                        Hcpcs.decode(c1), Hcpcs.decode(c2), LocalDate.ofEpochDay(effective),
                        deletion == PtpTable.NO_DELETION ? null : LocalDate.ofEpochDay(deletion),
                        indicator, rationale)));
        assertThat(count).isEqualTo(rows.size());
        return rows;
    }

    @Test
    void readsRowsAfterTheSixHeaderLines() throws IOException {
        assertThat(parse(HEADER
                + "0001A\t0591T\t\t20220101\t20231231\t1\tMisuse of code\r\n"
                + "X1001\tX1002\t*\t19960101\t*\t0\tMore extensive\r\n"))
                .containsExactly(
                        new Row("0001A", "0591T", LocalDate.of(2022, 1, 1), LocalDate.of(2023, 12, 31), 1,
                                "Misuse of code"),
                        new Row("X1001", "X1002", LocalDate.of(1996, 1, 1), null, 0, "More extensive"));
    }

    @Test
    void acceptsUnixLineEndsBlankLinesAndNoFinalLineBreak() throws IOException {
        assertThat(parse(HEADER.replace("\r", "") + "\nX1001\tX1002\t\t20200101\t*\t9\tText")).hasSize(1);
    }

    @Test
    void aHeaderWithoutRowsIsAnEmptyTable() throws IOException {
        assertThat(parse(HEADER)).isEmpty();
    }

    @Test
    void aFileWithoutTheHeaderIsRejected() {
        assertThatThrownBy(() -> parse("<html>License agreement</html>\n"))
                .isInstanceOf(TableFormatException.class).hasMessageContaining("test.txt: no header line");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            X1001;X1002;;20200101;*;1            | expected 7 columns, found 6
            X1001;X1002;;20200101;*;1;Text;more  | more than 7 columns
            X100;X1002;;20200101;*;1;Text        | not a HCPCS code: 'X100'
            ;X1002;;20200101;*;1;Text            | not a HCPCS code: ''
            X1001;X1002;;20200230;*;1;Text       | Invalid date
            X1001;X1002;;2020-01-01;*;1;Text     | not a date
            X1001;X1002;;*;*;1;Text              | not a date
            X1001;X1002;;20200101;;1;Text        | not a date
            X1001;X1002;;20200101;*;2;Text       | modifier indicator must be 0, 1 or 9
            """)
    void aBadRowStopsTheParseAndNamesTheLine(String row, String problem) {
        assertThatThrownBy(() -> parse(HEADER + row.replace(';', '\t') + "\r\n"))
                .isInstanceOf(TableFormatException.class)
                .hasMessageContaining("test.txt line 7: ")
                .hasMessageContaining(problem);
    }
}
