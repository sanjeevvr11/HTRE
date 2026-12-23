package htre.stream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import htre.model.Claim;
import htre.model.ClaimLine;
import htre.model.ClaimType;
import htre.model.Hcpcs;
import htre.model.Modifiers;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ClaimReaderTest {

    /** Rows are written with spaces between the columns and "." for an empty one. */
    private static String file(String... rows) {
        StringBuilder text = new StringBuilder(ClaimReader.HEADER).append('\n');
        for (String row : rows) {
            text.append(row.replace(' ', '\t').replace("\t.\t", "\t\t")).append('\n');
        }
        return text.toString();
    }

    private static ClaimReader reader(String text, int chunkBytes) throws IOException {
        return new ClaimReader(new ByteArrayInputStream(text.getBytes(UTF_8)), "claims.tsv", chunkBytes);
    }

    private static List<List<Claim>> chunks(String text, int chunkBytes) throws IOException {
        return Pipeline.readAll(reader(text, chunkBytes));
    }

    private static List<Claim> claims(String... rows) throws IOException {
        return chunks(file(rows), 1 << 16).stream().flatMap(List::stream).toList();
    }

    @Test
    void groupsTheLinesOfAClaim() throws IOException {
        List<Claim> claims = claims(
                "C1 1 B1 P1 PRA 2026-01-31 99213 25,LT 1 12.34",
                "C1 3 B1 P2 PRA 2024-02-29 g0008 . 20 -0.50",
                "C2 1 B2 P1 OPH 2026-02-28 G0008 . 2147483647 7");
        assertThat(claims).containsExactly(
                new Claim("C1", "B1", ClaimType.PRA, List.of(
                        new ClaimLine(1, "P1", (int) LocalDate.of(2026, 1, 31).toEpochDay(), Hcpcs.encode("99213"),
                                Modifiers.parse("25,LT"), 1, 1234),
                        new ClaimLine(3, "P2", (int) LocalDate.of(2024, 2, 29).toEpochDay(), Hcpcs.encode("G0008"), 0,
                                20, -50))),
                new Claim("C2", "B2", ClaimType.OPH, List.of(
                        new ClaimLine(1, "P1", (int) LocalDate.of(2026, 2, 28).toEpochDay(), Hcpcs.encode("G0008"), 0,
                                Integer.MAX_VALUE, 700))));
    }

    @Test
    void aFileWithOnlyAHeaderHasNoClaims() throws IOException {
        assertThat(claims()).isEmpty();
        assertThat(chunks(ClaimReader.HEADER, 100)).isEmpty();
    }

    @Test
    void chunksNeverSplitAClaim() throws IOException {
        List<String> rows = new ArrayList<>();
        for (int claim = 1; claim <= 60; claim++) {
            for (int line = 1; line <= claim % 7 + 1; line++) {
                rows.add("C" + claim + " " + line + " B1 P1 PRA 2026-01-31 99213 . 1 1.00");
            }
        }
        String text = file(rows.toArray(String[]::new));
        List<Claim> all = chunks(text, 1 << 16).getFirst();
        assertThat(all).hasSize(60);
        for (int chunkBytes = 1; chunkBytes < 700; chunkBytes++) {
            List<List<Claim>> chunks = chunks(text, chunkBytes);
            assertThat(chunks.stream().flatMap(List::stream).toList()).as("%d bytes", chunkBytes).isEqualTo(all);
        }
        assertThat(chunks(text, 300)).hasSizeGreaterThan(20);
    }

    @Test
    void rowsAreCountedAcrossChunks() throws IOException {
        String text = file("C1 1 B1 P1 PRA 2026-01-31 99213 . 1 1.00", "C2 1 B1 P1 PRA 2026-01-31 99213 . 1 1.00",
                "C3 1 B1 P1 PRA 2026-01-31 99213 . x 1.00");
        assertThatThrownBy(() -> chunks(text, 10)).hasMessageStartingWith("claims.tsv:4: ");
        ClaimReader reader = reader(text, 10);
        int rows = 0;
        for (ClaimChunk chunk = reader.next(); chunk != null; chunk = reader.next()) {
            assertThat(chunk.firstRow()).isEqualTo(rows + 2);
            rows += chunk.rows();
        }
        assertThat(rows).isEqualTo(3);
    }

    @Test
    void windowsLineEndsAndAMissingLastOneAreFine() throws IOException {
        String text = file("C1 1 B1 P1 PRA 2026-01-31 99213 . 1 1.00", "C2 1 B1 P1 PRA 2026-01-31 99213 . 1 1.00");
        List<List<Claim>> expected = chunks(text, 1 << 16);
        assertThat(chunks(text.replace("\n", "\r\n"), 1 << 16)).isEqualTo(expected);
        assertThat(chunks(text.stripTrailing(), 1 << 16)).isEqualTo(expected);
        assertThat(reader(text.stripTrailing(), 1 << 16).next().rows()).isEqualTo(2);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            C1 1 B1 P1 PRA 2026-01-31 99213 . 1             | expected 10 columns, found 9
            C1 1 B1 P1 DME 2026-01-31 99213 . 1 1.00        | claim_type must be PRA or OPH
            C1 1 B1 P1 PRA 2026-02-30 99213 . 1 1.00        | not a date: '2026-02-30'
            C1 1 B1 P1 PRA 2026-01-31 9921 . 1 1.00         | not a HCPCS code
            C1 1 B1 P1 PRA 2026-01-31 99213 599 1 1.00      | not a modifier
            C1 1 B1 P1 PRA 2026-01-31 99213 . 0 1.00        | units must be 1 or more
            C1 1 B1 P1 PRA 2026-01-31 99213 . 1.5 1.00      | not a number: '1.5'
            C1 0 B1 P1 PRA 2026-01-31 99213 . 1 1.00        | line_no must be 1 or more
            C1 1 B1 P1 PRA 2026-01-31 99213 . 1 1.005       | not an amount
            C1 1 B1 P1 PRA 2026-01-31 99213 . 1 5.          | not an amount
            C1 1 B1 P1 PRA 2026-01-31 99213 . 1 -           | not an amount
            C1 1 B1 P1 PRA 2026-01-31 99213 . 1 1234567890123456 | not an amount
            C1 1 B1 P1 PRA 2026-1-31 99213 . 1 1.00         | not a date like
            C1 1 B1 P1 PRA 2026-01-31 99213 . 2147483648 1.00 | units must be 1 or more
            C1 1 B1 P1 PRA 2026-01-31 99213 . 99999999999 1.00 | units is not a whole number
            C1 1 B1 P1 PRA 2026-01-31 99213 . 1 1.00 x      | expected 10 columns, found 11
            C1 1 B1 . PRA 2026-01-31 99213 . 1 1.00         | must not be empty
            """)
    void aBadRowStopsTheRunWithItsLineNumber(String row, String message) {
        assertThatThrownBy(() -> claims(row)).isInstanceOf(ClaimFormatException.class)
                .hasMessageStartingWith("claims.tsv:2: ").hasMessageContaining(message.strip());
    }

    @Test
    void theLinesOfAClaimMustBelongTogether() {
        String first = "C1 2 B1 P1 PRA 2026-01-31 99213 . 1 1.00";
        assertThatThrownBy(() -> claims(first, "C1 3 B2 P1 PRA 2026-01-31 99213 . 1 1.00"))
                .hasMessage("claims.tsv:3: claim C1 has more than one beneficiary or claim type");
        assertThatThrownBy(() -> claims(first, "C1 3 B1 P1 OPH 2026-01-31 99213 . 1 1.00"))
                .hasMessageContaining("claim type");
        assertThatThrownBy(() -> claims(first, first)).hasMessageContaining("must increase");
    }

    @Test
    void theHeaderIsRequired() {
        assertThatThrownBy(() -> reader("C1\t1\n", 100))
                .hasMessageContaining("must be the header");
    }
}
