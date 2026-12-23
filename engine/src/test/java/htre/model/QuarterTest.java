package htre.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class QuarterTest {

    @ParameterizedTest
    @CsvSource({
        "2026-01-01, 2026Q1", "2026-03-31, 2026Q1", "2026-04-01, 2026Q2", "2026-06-30, 2026Q2",
        "2026-07-01, 2026Q3", "2026-09-30, 2026Q3", "2026-10-01, 2026Q4", "2026-12-31, 2026Q4",
        "2027-01-01, 2027Q1"})
    void datesFallInTheRightQuarter(LocalDate date, String quarter) {
        assertThat(Quarter.of(date)).hasToString(quarter);
    }

    @ParameterizedTest
    @CsvSource({"2026Q1, 2026-01-01, 2026-03-31", "2026Q4, 2026-10-01, 2026-12-31", "2028Q1, 2028-01-01, 2028-03-31"})
    void knowsItsFirstAndLastDay(String quarter, LocalDate first, LocalDate last) {
        assertThat(Quarter.parse(quarter).firstDay()).isEqualTo(first);
        assertThat(Quarter.parse(quarter).lastDay()).isEqualTo(last);
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026", "2026Q0", "2026Q5", "2026q1", "26Q1", "2026Q1 "})
    void rejectsOtherText(String text) {
        assertThatIllegalArgumentException().isThrownBy(() -> Quarter.parse(text));
    }

    @Test
    void sortsByTime() {
        assertThat(Quarter.parse("2026Q4")).isLessThan(Quarter.parse("2027Q1"));
        assertThat(Quarter.parse("2026Q1")).isLessThan(Quarter.parse("2026Q2"));
    }
}
