import pytest

import accuracy
import metrics


def result(line, *edits, bypassed=(), status=None, claim="C1"):
    """`edits` are (rule ID, group ID or None)."""
    return {"claim_id": claim, "line_no": line, "result": status or ("EDIT" if edits else "PASS"),
            "edits": [{"edit_type": r.split(":")[0], "rule_id": r, "table_version": "V"}
                      | ({"group_id": g} if g else {}) for r, g in edits],
            "bypassed": [{"rule_id": r, "table_version": "V"} for r in bypassed]}


def test_scores_count_right_wrong_and_missed():
    expected = metrics.outcomes([result(1, ("PTP:A:B", None)), result(2, ("PTP:A:C", None)), result(3)])
    actual = metrics.outcomes([result(1, ("PTP:A:B", None)), result(2), result(3, ("PTP:A:D", None), ("MUE:D", None))])
    ptp = metrics.score(expected, actual, [metrics.PTP])
    assert (ptp.right, ptp.wrong, ptp.missed) == (1, 1, 1)
    assert (ptp.precision, ptp.recall, ptp.f1) == (0.5, 0.5, 0.5)
    line = metrics.score(expected, actual, [metrics.MUE_LINE])
    assert (line.wrong, line.precision, line.recall) == (1, 0, None)
    assert len(metrics.mismatches(expected, actual)) == 5  # two lines, one missed edit, two wrong ones


def test_the_table_version_must_match():
    expected, actual = result(1, ("MUE:A", None)), result(1, ("MUE:A", None))
    actual["edits"][0]["table_version"] = "W"
    assert metrics.score(metrics.outcomes([expected]), metrics.outcomes([actual]), metrics.FIRED).right == 0


def test_group_names_do_not_matter_but_their_lines_do():
    def two_lines(first, second):
        return metrics.outcomes([result(1, ("MUE:A", first)), result(2, ("MUE:A", second))])

    assert metrics.mismatches(two_lines("x", "x"), two_lines("y", "y")) == []
    assert len(metrics.mismatches(two_lines("x", "x"), two_lines("y", "z"))) == 3


def test_missing_lines_and_bypasses_are_mismatches():
    expected = metrics.outcomes([result(1), result(2, bypassed=["PTP:A:B"]), result(3, status="NO_TABLE_VERSION")])
    actual = metrics.outcomes([result(2), result(3)])
    text = "\n".join(metrics.mismatches(expected, actual))
    assert "line 1: expected PASS, got no result" in text
    assert "line 2: missed PTP bypassed PTP:A:B" in text
    assert "line 3: expected NO_TABLE_VERSION, got PASS" in text


def test_a_repeated_line_or_edit_is_an_error():
    with pytest.raises(ValueError, match="twice"):
        metrics.outcomes([result(1), result(1)])
    with pytest.raises(ValueError, match="twice"):
        metrics.outcomes([result(1, ("PTP:A:B", None), ("PTP:A:B", None))])


def test_percentages_never_hide_a_mistake():
    assert metrics._percent(1.0) == "100.00%"
    assert metrics._percent(0.999999) == "<100%"


def test_edge_cases_are_complete_and_consistent():
    cases = accuracy.load_cases()
    assert len(cases) >= 40
    for case in cases:
        numbers = set(range(1, len(case["lines"]) + 1))
        for field in ("edits", "bypassed"):
            assert case.get(field, {}).keys() <= numbers, case["name"]
        assert set(case.get("no_table", [])) <= numbers, case["name"]
        # Every group must be on lines with an MUE edit, and X4001 is the only code with MAI 1.
        date_edits = {n for n, rules in case.get("edits", {}).items() for r in rules
                      if r.startswith("MUE") and "X4001" not in r}
        assert date_edits == {n for group in case.get("groups", []) for n in group}, case["name"]


def test_an_injection_is_judged_by_its_expected_outcome(capsys):
    def judge(expected, line, quarter="2026Q1"):
        manifest = [{"claim_id": "C1", "case": "x", "rule_id": "PTP:A:B", "table_version": f"PTP-PRA-{quarter}",
                     "expected": expected, "line_nos": [1]}]
        for rule in line["edits"] + line["bypassed"]:
            rule["table_version"] = "PTP-PRA-2026Q1"
        return accuracy.check_injections("x", manifest, [line], ["2026Q1"])

    assert judge("EDIT", result(1, ("PTP:A:B", None)))
    assert not judge("EDIT", result(1, ("PTP:A:C", None)))
    assert judge("BYPASS", result(1, bypassed=["PTP:A:B"]))
    assert not judge("BYPASS", result(1))
    assert judge("NO_EDIT", result(1))
    assert not judge("NO_EDIT", result(1, ("PTP:A:B", None)))
    assert judge("EDIT", result(1, status="NO_TABLE_VERSION"), quarter="2027Q1")
    assert not judge("EDIT", result(1), quarter="2027Q1")
