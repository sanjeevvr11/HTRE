#!/usr/bin/env python3
"""Precision and recall of engine output against expected edits.

    python tools/metrics.py --expected oracle.jsonl --actual engine.jsonl

Both files have one JSON object per claim line. The engine's file needs the trace (htre run --trace), because bypassed
edits are only listed there. A prediction is right only if claim, line, rule ID and table version all match.
"""

from __future__ import annotations

import argparse
import json
import sys
from collections import defaultdict
from collections.abc import Iterable
from dataclasses import dataclass, field
from pathlib import Path

PTP = "PTP"
MUE_LINE = "MUE, MAI 1"
MUE_DATE = "MUE, MAI 2/3"
BYPASS = "PTP bypassed"
NO_TABLE = "NO_TABLE_VERSION"
FIRED = [PTP, MUE_LINE, MUE_DATE]


@dataclass
class Outcomes:
    """What one source says about a set of claim lines."""

    lines: dict[tuple[str, int], str] = field(default_factory=dict)  # (claim, line) -> PASS, EDIT, NO_TABLE_VERSION
    found: dict[str, set[tuple]] = field(default_factory=lambda: defaultdict(set))  # category -> keys
    groups: set[frozenset] = field(default_factory=set)  # lines that share an MUE group


@dataclass(frozen=True)
class Score:
    right: int
    wrong: int
    missed: int

    @property
    def precision(self) -> float | None:
        return self.right / (self.right + self.wrong) if self.right + self.wrong else None

    @property
    def recall(self) -> float | None:
        return self.right / (self.right + self.missed) if self.right + self.missed else None

    @property
    def f1(self) -> float | None:
        total = 2 * self.right + self.wrong + self.missed
        return 2 * self.right / total if total else None


def outcomes(records: Iterable[dict]) -> Outcomes:
    result = Outcomes()
    groups = defaultdict(set)
    for record in records:
        line = (record["claim_id"], record["line_no"])
        if line in result.lines:
            raise ValueError(f"claim {line[0]} line {line[1]} appears twice")
        result.lines[line] = record["result"]
        if record["result"] == NO_TABLE:
            result.found[NO_TABLE].add(line)
        for edit in record["edits"]:
            key = (*line, edit["rule_id"], edit["table_version"])
            category = PTP if edit["edit_type"] == "PTP" else MUE_DATE if edit.get("group_id") else MUE_LINE
            if key in result.found[category]:
                raise ValueError(f"{key} is reported twice")
            result.found[category].add(key)
            if edit.get("group_id"):
                groups[line[0], edit["rule_id"], edit["group_id"]].add(line)
        for bypassed in bypassed_rules(record):
            result.found[BYPASS].add((*line, bypassed["rule_id"], bypassed["table_version"]))
    result.groups = {frozenset(lines) for lines in groups.values()}
    return result


def bypassed_rules(record: dict) -> list[dict]:
    """The oracle lists these directly, the engine as trace entries."""
    return record.get("bypassed", []) + [t for t in record.get("trace", []) if t["outcome"] == "BYPASSED"]


def read(path: Path) -> Outcomes:
    with path.open() as f:
        return outcomes(json.loads(line) for line in f)


def score(expected: Outcomes, actual: Outcomes, categories: list[str]) -> Score:
    wanted = set().union(*(expected.found[c] for c in categories))
    got = set().union(*(actual.found[c] for c in categories))
    return Score(len(wanted & got), len(got - wanted), len(wanted - got))


def mismatches(expected: Outcomes, actual: Outcomes) -> list[str]:
    """Every difference, one line of text each. Empty means the two agree completely."""
    found = []
    for line in sorted(expected.lines.keys() | actual.lines.keys()):
        want, got = expected.lines.get(line, "no result"), actual.lines.get(line, "no result")
        if want != got:
            found.append(f"claim {line[0]} line {line[1]}: expected {want}, got {got}")
    for category in [*FIRED, BYPASS]:
        want, got = expected.found[category], actual.found[category]
        for text, keys in (("missed", want - got), ("wrong", got - want)):
            found += [f"claim {k[0]} line {k[1]}: {text} {category} {k[2]} ({k[3]})" for k in sorted(keys)]
    for text, groups in (("missed", expected.groups - actual.groups), ("wrong", actual.groups - expected.groups)):
        found += [f"{text} MUE group {sorted(g)}" for g in sorted(groups, key=sorted)]
    return found


def table(expected: Outcomes, actual: Outcomes) -> str:
    """A Markdown table with one row per edit type."""
    rows = ["| | Expected | Right | Wrong | Missed | Precision | Recall | F1 |", "|---|---:|---:|---:|---:|---:|---:|---:|"]
    for name, categories in [("All fired edits", FIRED), *((c, [c]) for c in [*FIRED, BYPASS, NO_TABLE])]:
        s = score(expected, actual, categories)
        rows.append(f"| {name} | {s.right + s.missed:,} | {s.right:,} | {s.wrong:,} | {s.missed:,} | "
                    + " | ".join(_percent(v) for v in (s.precision, s.recall, s.f1)) + " |")
    return "\n".join(rows)


def _percent(value: float | None) -> str:
    if value is None:
        return "n/a"
    text = f"{value:.2%}"
    return "<100%" if text == "100.00%" and value < 1 else text  # never round a mistake away


def report(title: str, expected: Outcomes, actual: Outcomes, show: int = 20) -> bool:
    """Print the table and the mismatches. Returns whether there are none."""
    different = mismatches(expected, actual)
    print(f"## {title}\n\n{len(expected.lines):,} claim lines\n\n{table(expected, actual)}\n")
    print(f"{len(different):,} mismatches")
    for text in different[:show]:
        print(f"  {text}")
    if len(different) > show:
        print(f"  and {len(different) - show:,} more")
    print()
    return not different


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--expected", type=Path, required=True)
    parser.add_argument("--actual", type=Path, required=True)
    parser.add_argument("--show", type=int, default=20, help="how many mismatches to print")
    args = parser.parse_args()
    same = report(f"{args.actual.name} against {args.expected.name}", read(args.expected), read(args.actual), args.show)
    return 0 if same else 1


if __name__ == "__main__":
    sys.exit(main())
