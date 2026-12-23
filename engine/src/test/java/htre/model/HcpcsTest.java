package htre.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HcpcsTest {

    @ParameterizedTest
    @ValueSource(strings = {"00000", "00100", "99213", "0001A", "0213T", "G0008", "J1100", "ZZZZZ"})
    void decodeReversesEncode(String code) {
        assertThat(Hcpcs.decode(Hcpcs.encode(code))).isEqualTo(code);
    }

    @Test
    void codesFitInAPositiveInt() {
        assertThat(Hcpcs.encode("00000")).isZero();
        assertThat(Hcpcs.encode("ZZZZZ")).isEqualTo(36 * 36 * 36 * 36 * 36 - 1).isPositive();
    }

    @Test
    void lowerCaseMeansTheSameCode() {
        assertThat(Hcpcs.encode("g0008")).isEqualTo(Hcpcs.encode("G0008"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "9921", "992133", "99 13", "9921-", "9921\u0663", "9921\u00c9"})
    void invalidCodesAreRejected(String code) {
        assertThat(Hcpcs.tryEncode(code)).isEqualTo(-1);
        assertThatIllegalArgumentException().isThrownBy(() -> Hcpcs.encode(code)).withMessageContaining(code);
    }

    @Test
    void pairKeyKeepsBothCodesAndTheirOrder() {
        int a = Hcpcs.encode("ZZZZZ");
        int b = Hcpcs.encode("00100");
        long key = Hcpcs.pairKey(a, b);
        assertThat(Hcpcs.column1(key)).isEqualTo(a);
        assertThat(Hcpcs.column2(key)).isEqualTo(b);
        assertThat(key).isNotEqualTo(Hcpcs.pairKey(b, a));
    }
}
