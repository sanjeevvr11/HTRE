from datetime import date
from pathlib import Path

import pytest

import claims_format
import edge_cases
import oracle

RAW = Path(__file__).resolve().parents[2] / "testdata" / "mini_tables"


def test_quarter_edges():
    assert edge_cases.first_and_last_day("2026Q1") == (date(2026, 1, 1), date(2026, 3, 31))
    assert edge_cases.first_and_last_day("2026Q4") == (date(2026, 10, 1), date(2026, 12, 31))


def test_changes_of_the_mini_tables():
    found = {c.rule_id: (c.kind, c.before, c.after) for c in edge_cases.changes(RAW, "PRA", "2026Q1", "2026Q2")}
    assert found == {
        "PTP:X1001:X1005": ("PTP deleted", 1, None),
        "PTP:X1001:X1007": ("PTP added", None, 1),
        "PTP:X2001:X2002": ("PTP changed", 1, 0),
        "MUE:X4001": ("MUE changed", (2, 1), (3, 1)),
        "MUE:X4002": ("MUE changed", (3, 3), (3, 2)),
        "MUE:X4003": ("MUE deleted", (0, 2), None),
        "MUE:X4004": ("MUE added", None, (1, 3)),
    }


@pytest.mark.parametrize("units, limit, over", [
    ([2], (2, 1), []), ([3], (2, 1), [1]), ([2, 1], (2, 1), []), ([2, 1], (2, 2), [1, 2]), ([2, 1], (3, 3), []),
    ([1], (0, 2), [1]), ([9], None, []),
])
def test_over_limit(units, limit, over):
    assert edge_cases.over_limit(units, limit) == over


def test_modifier_59_does_not_help_on_an_em_code():
    change = edge_cases.Change("PRA", ("97110", "99213"), None, 1)
    expected = {c.name: c.expected for c in edge_cases.ptp_cases(change, 1, date(2026, 4, 1))}
    assert expected["59 on column 2"] == "EDIT"
    assert expected["25 on column 1"] == "BYPASS"


def test_the_sample_is_stable_and_limited():
    found = edge_cases.changes(RAW, "PRA", "2026Q1", "2026Q2")
    chosen = edge_cases.sample(found, 1)
    assert len(chosen) == 6
    assert chosen == edge_cases.sample(found, 1)


def test_the_oracle_gives_every_expected_result(tmp_path):
    claims = tmp_path / "edges.tsv"
    _, manifest = edge_cases.generate(RAW, "2026Q1", "2026Q2", claims, None)
    assert claims_format.problems(claims_format.read(claims)) == []
    lines = oracle.read_claims(claims)
    oracle.check(lines, RAW, ["2026Q1", "2026Q2"], oracle.load_settings())
    by_line = {(line.claim_id, line.line_no): line for line in lines}
    assert {r["expected"] for r in manifest} == {"EDIT", "BYPASS", "NO_EDIT"}
    for record in manifest:
        rule = record["rule_id"], record["table_version"]
        for n in record["line_nos"]:
            line = by_line[record["claim_id"], n]
            fired = rule in {(e["rule_id"], e["table_version"]) for e in line.edits}
            bypassed = rule in {(e["rule_id"], e["table_version"]) for e in line.bypassed}
            assert (fired, bypassed) == (record["expected"] == "EDIT", record["expected"] == "BYPASS"), record
