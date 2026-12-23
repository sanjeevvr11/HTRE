package htre.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.Modifiers;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ClaimReaderTest {

    /** Rows are written with spaces between the columns and "." for an empty one. */
    private static ClaimReader reader(String... rows) throws IOException {
        StringBuilder text = new StringBuilder(ClaimReader.HEADER).append('\n');
        for (String row : rows) {
            text.append(row.replace(' ', '\t').replace("\t.\t", "\t\t")).append('\n');
        }
        return new ClaimReader(new BufferedReader(new StringReader(text.toString())), "claims.tsv");
    }

    @Test
    void groupsTheLinesOfAClaim() throws IOException {
        ClaimReader in = reader(
                "C1 1 B1 P1 PRA 2026-01-31 99213 25,LT 1 12.34",
                "C1 3 B1 P2 PRA 2026-02-01 36000 . 20 -0.50",
                "C2 1 B2 P1 OPH 2026-02-28 G0008 . 1 0.00");
        Claim first = in.next();
        assertThat(first.id()).isEqualTo("C1");
        assertThat(first.beneId()).isEqualTo("B1");
        assertThat(first.type()).isEqualTo(ClaimType.PRA);
        assertThat(first.lines()).containsExactly(
                new ClaimLine(1, "P1", (int) LocalDate.of(2026, 1, 31).toEpochDay(), Hcpcs.encode("99213"),
                        Modifiers.parse("25,LT"), 1, 1234),
                new ClaimLine(3, "P2", (int) LocalDate.of(2026, 2, 1).toEpochDay(), Hcpcs.encode("36000"), 0, 20, -50));
        assertThat(in.next().type()).isEqualTo(ClaimType.OPH);
        assertThat(in.next()).isNull();
        assertThat(in.next()).isNull();
    }

    @Test
    void aFileWithOnlyAHeaderHasNoClaims() throws IOException {
        assertThat(reader().next()).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            C1 1 B1 P1 PRA 2026-01-31 99213 . 1             | expected 10 columns, found 9
            C1 1 B1 P1 DME 2026-01-31 99213 . 1 1.00        | claim_type must be PRA or OPH
            C1 1 B1 P1 PRA 2026-02-30 99213 . 1 1.00        | 2026-02-30
            C1 1 B1 P1 PRA 2026-01-31 9921 . 1 1.00         | not a HCPCS code
            C1 1 B1 P1 PRA 2026-01-31 99213 599 1 1.00      | not a modifier
            C1 1 B1 P1 PRA 2026-01-31 99213 . 0 1.00        | units must be 1 or more
            C1 1 B1 P1 PRA 2026-01-31 99213 . 1.5 1.00      | 1.5
            C1 0 B1 P1 PRA 2026-01-31 99213 . 1 1.00        | line_no must be 1 or more
            C1 1 B1 P1 PRA 2026-01-31 99213 . 1 1.005       | claims.tsv:2
            C1 1 B1 . PRA 2026-01-31 99213 . 1 1.00         | must not be empty
            """)
    void aBadRowStopsTheRunWithItsLineNumber(String row, String message) {
        assertThatThrownBy(() -> reader(row).next()).isInstanceOf(ClaimFormatException.class)
                .hasMessageStartingWith("claims.tsv:2: ").hasMessageContaining(message.strip());
    }

    @Test
    void theLinesOfAClaimMustBelongTogether() {
        String first = "C1 2 B1 P1 PRA 2026-01-31 99213 . 1 1.00";
        assertThatThrownBy(() -> reader(first, "C1 3 B2 P1 PRA 2026-01-31 99213 . 1 1.00").next())
                .hasMessage("claims.tsv:3: claim C1 has more than one beneficiary or claim type");
        assertThatThrownBy(() -> reader(first, "C1 3 B1 P1 OPH 2026-01-31 99213 . 1 1.00").next())
                .hasMessageContaining("claim type");
        assertThatThrownBy(() -> reader(first, first).next()).hasMessageContaining("must increase");
    }

    @Test
    void theHeaderIsRequired() {
        assertThatThrownBy(() -> new ClaimReader(new BufferedReader(new StringReader("C1\t1\n")), "x.tsv"))
                .hasMessageContaining("must be the header");
    }
}
