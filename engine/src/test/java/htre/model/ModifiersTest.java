package htre.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ModifiersTest {

    @Test
    void keepsUpToFourInOrder() {
        long packed = Modifiers.parse("59,LT,ZZ,00");
        assertThat(Modifiers.at(packed, 0)).isEqualTo(Modifiers.packOne("59"));
        assertThat(Modifiers.at(packed, 1)).isEqualTo(Modifiers.packOne("LT"));
        assertThat(Modifiers.at(packed, 2)).isEqualTo(Modifiers.LIMIT - 1);
        assertThat(Modifiers.at(packed, 3)).as("00 is not the same as none").isEqualTo(1);
    }

    @Test
    void emptyMeansNone() {
        assertThat(Modifiers.parse("")).isZero();
        assertThat(Modifiers.at(Modifiers.parse("59"), 1)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"5", "591", "5-", "59,", ",59", "59 ", "59,LT,RT,XU,XS"})
    void rejectsMalformedText(String text) {
        assertThatIllegalArgumentException().isThrownBy(() -> Modifiers.parse(text));
    }
}
