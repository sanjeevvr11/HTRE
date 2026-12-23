import dataclasses
import json
from pathlib import Path

import pytest

import claims_format
import oracle

MINI_TABLES = Path(__file__).resolve().parents[2] / "testdata" / "mini_tables"
QUARTERS = ["2026Q1", "2026Q2"]
SETTINGS = oracle.load_settings()
Q1, Q2 = "2026-02-01", "2026-05-01"


def line(hcpcs, modifiers="", units=1, dos=Q1, claim="C1", provider="P1", claim_type="PRA"):
    return oracle.Line(claim, 0, provider, claim_type, dos, hcpcs, set(modifiers.split()), units)


def check(*lines, quarters=QUARTERS, settings=SETTINGS):
    oracle.check(list(lines), MINI_TABLES, quarters, settings)
    return lines


def rules(checked):
    return [e["rule_id"] for e in checked.edits]


def bypassed(checked):
    return [e["rule_id"] for e in checked.bypassed]


# PTP


def test_edit_goes_on_the_column_2_line_whatever_the_order():
    column2, column1 = check(line("X1003"), line("X1001"))
    assert column2.edits == [{"edit_type": "PTP", "rule_id": "PTP:X1001:X1003", "table_version": "PTP-PRA-2026Q1"}]
    assert (column2.result, column1.result) == ("EDIT", "PASS")


@pytest.mark.parametrize("other", [{"claim": "C2"}, {"provider": "P2"}, {"dos": "2026-02-02"}])
def test_pair_needs_the_same_claim_provider_and_date(other):
    assert all(l.result == "PASS" for l in check(line("X1001"), line("X1003", **other)))


@pytest.mark.parametrize("modifiers1, modifiers2, bypass", [
    ("", "", False),
    ("", "59", True),
    ("59", "", True),
    ("", "26", False),        # not NCCI-associated
    ("26", "TC 25", True),
    ("59", "59", True),       # A-07 is only about anatomic modifiers
    ("LT", "", True),
    ("LT", "RT", True),
    ("LT", "LT", False),
    ("LT", "LT 59", True),
    ("LT 59", "LT", True),
    ("LT", "LT RT", True),
    ("LT", "LT 26", False),
    ("LT F1", "F1 LT", False),
])
def test_indicator_1(modifiers1, modifiers2, bypass):
    _, column2 = check(line("X1001", modifiers1), line("X1002", modifiers2))
    assert rules(column2) == ([] if bypass else ["PTP:X1001:X1002"])
    assert bypassed(column2) == (["PTP:X1001:X1002"] if bypass else [])
    assert column2.result == ("PASS" if bypass else "EDIT")


def test_indicator_0_ignores_modifiers():
    _, column2 = check(line("X1001", "59"), line("X1003", "XU"))
    assert rules(column2) == ["PTP:X1001:X1003"]
    assert bypassed(column2) == []


def test_indicator_9_never_fires_even_on_its_only_day():
    # The Q1 table has this row, dated 2020-01-01 to 2020-01-01.
    tables = oracle.load_tables(MINI_TABLES, "PRA", "2026Q1", {"X1001", "X1004"})
    assert tables.ptp["X1001", "X1004"] == [("2020-01-01", "2020-01-01", 9)]
    group = [line("X1001", dos="2020-01-01"), line("X1004", dos="2020-01-01")]
    oracle.check_ptp(group, tables.ptp, "PTP-PRA-2026Q1", SETTINGS)
    assert group[1].edits == group[1].bypassed == []


@pytest.mark.parametrize("dos, fires", [
    ("2026-02-14", False), ("2026-02-15", True), ("2026-03-10", True), ("2026-03-11", False)])
def test_effective_and_deletion_dates_are_both_active_days(dos, fires):
    _, column2 = check(line("X3001", dos=dos), line("X3002", dos=dos))
    assert rules(column2) == (["PTP:X3001:X3002"] if fires else [])


def test_pair_with_several_periods_uses_the_one_that_covers_the_date():
    before = check(line("X2001", dos="2026-03-31"), line("X2002", "59", dos="2026-03-31"))[1]
    after = check(line("X2001", dos="2026-04-01"), line("X2002", "59", dos="2026-04-01"))[1]
    assert (rules(before), bypassed(before)) == ([], ["PTP:X2001:X2002"])
    assert (rules(after), bypassed(after)) == (["PTP:X2001:X2002"], [])


def test_one_column_1_line_without_a_bypass_is_enough():  # A-10
    *_, column2 = check(line("X1001", "RT"), line("X1001", "LT"), line("X1002", "RT"))
    assert rules(column2) == ["PTP:X1001:X1002"]
    assert bypassed(column2) == []


def test_each_column_2_line_is_judged_alone_and_a_rule_is_reported_once():
    *_, plain, modified = check(line("X1001"), line("X1001"), line("X1002"), line("X1002", "59"))
    assert (rules(plain), bypassed(plain)) == (["PTP:X1001:X1002"], [])
    assert (rules(modified), bypassed(modified)) == ([], ["PTP:X1001:X1002"])


@pytest.mark.parametrize("code, modifier, bypass", [
    ("99202", "59", False), ("99499", "XE", False), ("77427", "XU", False), ("99213", "25", True),
    ("99201", "59", True), ("99500", "59", True), ("9921F", "59", True)])
def test_59_and_x_modifiers_do_not_count_on_em_codes(code, modifier, bypass):  # A-08
    ptp = {("X1001", code): [("2020-01-01", "9999-12-31", 1)]}
    group = [line("X1001"), line(code, modifier)]
    oracle.check_ptp(group, ptp, "v", SETTINGS)
    assert bool(group[1].bypassed) is bypass
    assert bool(group[1].edits) is not bypass

    group = [line("X1001", "59"), line(code, modifier)]
    oracle.check_ptp(group, ptp, "v", SETTINGS)
    assert not group[1].edits, "59 on the other code still counts"


@pytest.mark.parametrize("change, column1, column2, dos", [
    ({"modifier_scope": "column2_only"}, ("X1001", "59"), "X1002", Q1),
    ({"deletion_date_inclusive": False}, ("X3001", ""), "X3002", "2026-03-10"),
    ({"same_anatomic_modifier_blocks_bypass": False}, ("X1001", "LT"), "X1002", Q1),
])
def test_settings_change_the_outcome(change, column1, column2, dos):
    modifier2 = "LT" if column1[1] == "LT" else ""
    outcomes = [
        rules(check(line(*column1, dos=dos), line(column2, modifier2, dos=dos), settings=settings)[1])
        for settings in (SETTINGS, dataclasses.replace(SETTINGS, **change))
    ]
    assert outcomes[0] != outcomes[1]


# MUE


def test_mai_1_looks_at_each_line():
    at, over = check(line("X4001", units=2), line("X4001", units=3))
    assert at.edits == []
    assert over.edits == [{"edit_type": "MUE", "rule_id": "MUE:X4001", "table_version": "MUE-PRA-2026Q1"}]


@pytest.mark.parametrize("dos", [Q1, Q2])  # X4002 is MAI 3 in Q1 and MAI 2 in Q2
def test_mai_2_and_3_sum_the_units_and_flag_every_line(dos):
    assert not any(l.edits for l in check(line("X4002", units=1, dos=dos), line("X4002", units=2, dos=dos)))
    first, other, second = check(line("X4002", units=1, dos=dos), line("Z9999", dos=dos),
                                 line("X4002", "59", units=3, dos=dos))
    assert rules(first) == rules(second) == ["MUE:X4002"]
    assert first.edits[0]["group_id"] == second.edits[0]["group_id"]
    assert other.edits == []


@pytest.mark.parametrize("other", [{"claim": "C2"}, {"provider": "P2"}, {"dos": "2026-02-02"}])
def test_units_are_summed_within_one_claim_provider_and_date(other):
    assert not any(l.edits for l in check(line("X4002", units=3), line("X4002", units=3, **other)))
    first, second = check(line("X4002", units=4), line("X4002", units=4, **other))
    assert first.edits[0]["group_id"] != second.edits[0]["group_id"]


def test_mue_value_0_fires_on_any_unit():
    assert rules(check(line("X4003"))[0]) == ["MUE:X4003"]


def test_a_line_with_a_ptp_edit_still_counts_its_units():  # A-11
    ptp = {("X1001", "X4002"): [("2020-01-01", "9999-12-31", 0)]}
    group = [line("X1001"), line("X4002", units=2), line("X4002", units=2)]
    oracle.check_ptp(group, ptp, "v", SETTINGS)
    oracle.check_mue(group, {"X4002": (3, 3)}, "v")
    assert [rules(l) for l in group] == [[], ["PTP:X1001:X4002", "MUE:X4002"], ["PTP:X1001:X4002", "MUE:X4002"]]


# Table versions


@pytest.mark.parametrize("dos, quarter", [
    ("2026-01-01", "2026Q1"), ("2026-03-31", "2026Q1"), ("2026-04-01", "2026Q2"), ("2026-06-30", "2026Q2"),
    ("2026-07-01", "2026Q3"), ("2026-09-30", "2026Q3"), ("2026-10-01", "2026Q4"), ("2026-12-31", "2026Q4")])
def test_quarter_of(dos, quarter):
    assert oracle.quarter_of(dos) == quarter


def test_the_date_of_service_picks_the_version():
    old, new = check(line("X4001", units=3, dos="2026-03-31"), line("X4001", units=3, dos="2026-04-01"))
    assert old.edits[0]["table_version"] == "MUE-PRA-2026Q1"
    assert new.edits == []  # the value is 3 in Q2


def test_dates_without_a_loaded_quarter_are_never_a_silent_pass():
    early, loaded, late = check(line("X4003", dos="2025-12-31"), line("X4003"), line("X4003", dos=Q2),
                                quarters=["2026Q1"])
    assert [l.result for l in (early, loaded, late)] == ["NO_TABLE_VERSION", "EDIT", "NO_TABLE_VERSION"]
    assert early.edits == late.edits == []


def test_practitioner_and_hospital_tables_are_separate():
    _, practitioner = check(line("X1001"), line("X1003", "59"))
    _, hospital = check(line("X1001", claim_type="OPH"), line("X1003", "59", claim_type="OPH"))
    assert rules(practitioner) == ["PTP:X1001:X1003"]
    assert hospital.bypassed == [{"rule_id": "PTP:X1001:X1003", "table_version": "PTP-OPH-2026Q1"}]


# Command line


def write_claims(path, *rows):
    path.write_text("\n".join("\t".join(row) for row in [claims_format.COLUMNS, *rows]) + "\n")
    return path


def test_command_line_keeps_the_input_order(tmp_path):
    claims = write_claims(
        tmp_path / "claims.tsv",
        ["C2", "1", "B1", "P1", "PRA", Q1, "X1002", "LT,59", "1", "10.00"],
        ["C2", "4", "B1", "P1", "PRA", Q1, "X1001", "LT", "2", "10.00"],
        ["C1", "1", "B2", "P1", "PRA", "2026-08-01", "X1001", "", "1", "10.00"])
    out = tmp_path / "new" / "results.jsonl"
    arguments = ["--in", str(claims), "--out", str(out), "--raw", str(MINI_TABLES)]
    assert oracle.main([*arguments, "--quarters", "2026Q1,2026Q2"]) == 0
    first, second, third = [json.loads(text) for text in out.read_text().splitlines()]
    assert first == {"claim_id": "C2", "line_no": 1, "result": "PASS", "edits": [],
                     "bypassed": [{"rule_id": "PTP:X1001:X1002", "table_version": "PTP-PRA-2026Q1"}]}
    assert (second["line_no"], second["result"], second["edits"][0]["rule_id"]) == (4, "EDIT", "MUE:X1001")
    assert third["result"] == "NO_TABLE_VERSION"


def test_command_line_stops_on_a_bad_file_or_a_missing_table(tmp_path, capsys):
    out = tmp_path / "results.jsonl"
    row = ["C1", "1", "B1", "P1", "PRA", "2026-08-01", "X1001", "", "1", "10.00"]
    claims = write_claims(tmp_path / "claims.tsv", row)
    assert oracle.main(["--in", str(claims), "--out", str(out), "--raw", str(MINI_TABLES)]) == 1  # Q3 is not there
    assert "2026Q3" in capsys.readouterr().err
    bad = write_claims(tmp_path / "bad.tsv", [*row[:8], "0", "10.00"])
    assert oracle.main(["--in", str(bad), "--out", str(out), "--raw", str(MINI_TABLES)]) == 1
    assert "bad units" in capsys.readouterr().err
    assert not out.exists()
