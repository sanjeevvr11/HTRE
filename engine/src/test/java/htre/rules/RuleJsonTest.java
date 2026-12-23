package htre.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import htre.model.ClaimType;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RuleJsonTest {

    private static final String FULL = """
            {"id": "R-101", "action": "DENY", "message": "Too much",
             "when": {"hcpcs_in": ["97110", "g0008", "99202-99215"], "with_hcpcs_in": ["97530"], "units_gt": 4,
                      "units_lt": 9, "modifiers_any": ["lt", "RT"], "modifiers_none": ["59"], "claim_type": "PRA",
                      "dos_from": "2026-04-01", "dos_to": "2026-06-30"}}""";

    @Test
    void readsEveryField() throws RuleFormatException {
        Rule rule = RuleJson.parse(FULL);
        Conditions when = rule.when();
        assertThat(rule.action()).isEqualTo(Rule.Action.DENY);
        assertThat(when.codes()).hasToString("97110, G0008, 99202-99215");
        assertThat(when.withCodes()).hasToString("97530");
        assertThat(when.unitsGt()).isEqualTo(4);
        assertThat(when.unitsLt()).isEqualTo(9);
        assertThat(when.modifiersAny()).containsExactlyInAnyOrder("LT", "RT");
        assertThat(when.modifiersNone()).containsExactly("59");
        assertThat(when.claimType()).isEqualTo(ClaimType.PRA);
        assertThat(when.from()).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(when.to()).isEqualTo(LocalDate.of(2026, 6, 30));
    }

    @Test
    void whatIsWrittenReadsBackTheSame() throws RuleFormatException {
        Rule rule = RuleJson.parse(FULL);
        assertThat(RuleJson.parse(RuleJson.write(rule))).isEqualTo(rule);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            {"units_gt": -1}              | units_gt must be a whole number of 0 or more
            {"units_gt": "4"}             | units_gt must be a whole number
            {"units_gt": 4.5}             | units_gt must be a whole number
            {"units_gt": 99999999999}     | units_gt must be a whole number
            {"units_lt": 0}               | units_lt must be a whole number of 1 or more
            {"unit_gt": 4}                | unknown field when.unit_gt
            {"hcpcs_in": []}              | hcpcs_in must be a list
            {"hcpcs_in": "97110"}         | hcpcs_in must be a list
            {"hcpcs_in": [97110]}         | hcpcs_in must be a list
            {"hcpcs_in": ["9711"]}        | hcpcs_in:
            {"hcpcs_in": ["99215-99202"]} | not a range of codes
            {"modifiers_any": ["591"]}    | modifiers_any: not a modifier
            {"claim_type": "DME"}         | claim_type must be one of [PRA, OPH]
            {"dos_from": "2026-02-30"}    | dos_from must be a date
            {"dos_to": 2026}              | dos_to must be text
            {}                            | when needs at least one condition
            []                            | when must be an object
            """)
    void rejectsWrongConditions(String when, String problem) {
        String text = "{\"id\": \"R-1\", \"action\": \"FLAG\", \"message\": \"m\", \"when\": " + when + "}";
        RuleFormatException e = catchThrowableOfType(RuleFormatException.class, () -> RuleJson.parse(text));
        assertThat(e).hasMessageContaining(problem);
        assertThat(e.problems()).hasSize(1);
    }

    @Test
    void listsAllProblemsAtOnce() {
        RuleFormatException e = catchThrowableOfType(RuleFormatException.class,
                () -> RuleJson.parse("{\"id\": \"../x\", \"action\": \"STOP\", \"when\": {\"units_gt\": 1}, \"note\": 1}"));
        assertThat(e.problems()).hasSize(4);
        assertThat(e.getMessage()).contains("id must", "action must be one of [FLAG, DENY]", "message is missing",
                "unknown field note");
    }

    @Test
    void rejectsTextThatIsNotJson() {
        assertThat(catchThrowableOfType(RuleFormatException.class, () -> RuleJson.parse("{\"id\": ")))
                .hasMessageContaining("not valid JSON");
        assertThat(catchThrowableOfType(RuleFormatException.class, () -> RuleJson.parse("")))
                .hasMessageContaining("must be a JSON object");
    }
}
