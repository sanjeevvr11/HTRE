#!/usr/bin/env python3
"""Generate claims at the edges of every rule that changed between two quarters, with their expected results.

    python tools/edge_cases.py --from 2026Q4 --to 2027Q1 --out data/claims/edges.tsv          200 changes of each kind
    python tools/edge_cases.py --from 2026Q4 --to 2027Q1 --out data/claims/edges.tsv --all    every change

It reads the raw CMS files with its own reader (cms_tables.py) and works out each expected result from CLAUDE.md
section 3. It uses neither the engine nor the oracle, so it can check both.

Every claim is built around one changed rule, on the last day of the older quarter or the first day of the newer one. The
manifest next to the claim file says what that rule must do. Other rules may fire on the same claim; the manifest does not
cover them.
"""

from __future__ import annotations

import argparse
import json
import random
import sys
from collections import Counter
from collections.abc import Iterator
from dataclasses import dataclass
from datetime import date, timedelta
from pathlib import Path

import polars as pl

import claims_format
import cms_tables

ROOT = Path(__file__).resolve().parent.parent
SEED = 20270101
NOT_APPLICABLE = 9


@dataclass(frozen=True)
class Change:
    """A PTP pair (`before` and `after` are modifier indicators) or an MUE code (they are (value, MAI))."""

    claim_type: str
    codes: tuple[str, ...]
    before: int | tuple[int, int] | None
    after: int | tuple[int, int] | None

    @property
    def is_ptp(self) -> bool:
        return len(self.codes) == 2

    @property
    def rule_id(self) -> str:
        return ":".join(("PTP" if self.is_ptp else "MUE", *self.codes))

    @property
    def kind(self) -> str:
        what = "PTP" if self.is_ptp else "MUE"
        return f"{what} added" if self.before is None else f"{what} deleted" if self.after is None else f"{what} changed"


# --- What changed ---------------------------------------------------------------------------------------------------

def first_and_last_day(quarter: str) -> tuple[date, date]:
    year, month = int(quarter[:4]), int(quarter[5]) * 3 - 2
    following = date(year + 1, 1, 1) if month == 10 else date(year, month + 3, 1)
    return date(year, month, 1), following - timedelta(days=1)


def ptp_rules(raw: Path, claim_type: str, quarter: str, day: date) -> dict[tuple[str, ...], int]:
    """The modifier indicator of every pair that is active on this day."""
    rows = cms_tables.read_ptp(raw, claim_type, quarter).filter(
        pl.col("indicator") != NOT_APPLICABLE, pl.col("effective") <= str(day), pl.col("deletion") >= str(day))
    return {(a, b): i for a, b, i in rows.select("column1", "column2", "indicator").iter_rows()}


def mue_rules(raw: Path, claim_type: str, quarter: str) -> dict[tuple[str, ...], tuple[int, int]]:
    return {(code,): (value, mai) for code, value, mai in cms_tables.read_mue(raw, claim_type, quarter).iter_rows()}


def changes(raw: Path, claim_type: str, older: str, newer: str) -> list[Change]:
    """Every rule that differs between the last day of the older quarter and the first day of the newer one.

    CMS edits start and end only at quarter edges (docs/DATA.md), so this finds every change between the tables.
    """
    found = []
    for before, after in (
        (ptp_rules(raw, claim_type, older, first_and_last_day(older)[1]),
         ptp_rules(raw, claim_type, newer, first_and_last_day(newer)[0])),
        (mue_rules(raw, claim_type, older), mue_rules(raw, claim_type, newer)),
    ):
        differing = {codes for codes, rule in before.items() ^ after.items()}
        found += [Change(claim_type, codes, before.get(codes), after.get(codes)) for codes in sorted(differing)]
    return found


def sample(found: list[Change], per_kind: int, seed: int = SEED) -> list[Change]:
    """At most this many changes of each kind and claim type, always the same ones."""
    shuffled = random.Random(seed).sample(found, len(found))
    taken: Counter = Counter()
    chosen = set()
    for change in shuffled:
        key = change.claim_type, change.kind
        if taken[key] < per_kind:
            taken[key] += 1
            chosen.add(change)
    return [change for change in found if change in chosen]


# --- Claims at the edges --------------------------------------------------------------------------------------------

@dataclass(frozen=True)
class Case:
    name: str
    lines: list[tuple[date, str, str, int]]  # date, code, modifiers, units
    line_nos: list[int]  # the lines that `expected` is about
    expected: str  # EDIT, BYPASS or NO_EDIT


def is_em(code: str) -> bool:
    """Codes on which modifier 59 does not count (A-08)."""
    return code == "77427" or (code.isdigit() and 99202 <= int(code) <= 99499)


def ptp_cases(change: Change, indicator: int | None, day: date) -> Iterator[Case]:
    column1, column2 = change.codes
    fires = "NO_EDIT" if indicator is None else "EDIT"
    bypassed = "BYPASS" if indicator == 1 else fires
    for name, modifiers1, modifiers2, expected in (
        ("no modifier", "", "", fires),
        ("59 on column 2", "", "59", fires if is_em(column2) else bypassed),
        ("25 on column 1", "25", "", bypassed),
        ("LT on both codes", "LT", "LT", fires),  # A-07
        ("26 on column 2, not an NCCI modifier", "", "26", fires),
    ):
        yield Case(name, [(day, column1, modifiers1, 1), (day, column2, modifiers2, 1)], [2], expected)


def mue_cases(change: Change, limit: tuple[int, int] | None, day: date) -> Iterator[Case]:
    code = change.codes[0]
    for edge in sorted({rule[0] for rule in (change.before, change.after) if rule}):
        claims = [("units at a limit", [edge]), ("one unit over a limit", [edge + 1]),
                  ("two lines that add up to one unit over", [edge, 1])]
        if edge > 1:
            claims.append(("one unit below a limit", [edge - 1]))
        for name, units in claims:
            if 0 in units:
                continue  # a line has at least one unit
            over = over_limit(units, limit)
            yield Case(name, [(day, code, "", u) for u in units], over or list(range(1, len(units) + 1)),
                       "EDIT" if over else "NO_EDIT")


def over_limit(units: list[int], limit: tuple[int, int] | None) -> list[int]:
    """The numbers of the lines that an MUE flags."""
    if limit is None:
        return []
    value, mai = limit
    if mai == 1:
        return [n for n, u in enumerate(units, 1) if u > value]
    return list(range(1, len(units) + 1)) if sum(units) > value else []


def cases(change: Change, older: str, newer: str) -> Iterator[tuple[str, Case]]:
    """Each case with the quarter whose tables its expected result is about."""
    last_day, first_day = first_and_last_day(older)[1], first_and_last_day(newer)[0]
    for quarter, day, rule in ((older, last_day, change.before), (newer, first_day, change.after)):
        for case in (ptp_cases if change.is_ptp else mue_cases)(change, rule, day):
            yield quarter, case
    if change.is_ptp:  # one code on each side of the quarter edge
        lines = [(last_day, change.codes[0], "", 1), (first_day, change.codes[1], "", 1)]
        yield newer, Case("codes in different quarters", lines, [2], "NO_EDIT")


def build(found: list[Change], older: str, newer: str) -> tuple[pl.DataFrame, list[dict]]:
    rows, manifest = [], []
    for change in found:
        for quarter, case in cases(change, older, newer):
            claim_id = f"EDGE-{len(manifest) + 1}"
            rows += [(claim_id, n, "B1", "P1", change.claim_type, str(day), code, modifiers, units, 1.0)
                     for n, (day, code, modifiers, units) in enumerate(case.lines, 1)]
            table = f"{'PTP' if change.is_ptp else 'MUE'}-{change.claim_type}-{quarter}"
            manifest.append({"claim_id": claim_id, "line_nos": case.line_nos, "rule_id": change.rule_id,
                             "table_version": table, "case": f"{change.kind}: {case.name}", "expected": case.expected})
    return pl.DataFrame(rows, schema=claims_format.COLUMNS, orient="row", infer_schema_length=1), manifest


def generate(raw: Path, older: str, newer: str, out: Path, per_kind: int | None) -> tuple[list[Change], list[dict]]:
    """Write the claims to `out` and the manifest next to it."""
    found = []
    for claim_type in ("PRA", "OPH"):
        found += changes(raw, claim_type, older, newer)
    if per_kind is not None:
        found = sample(found, per_kind)
    rows, manifest = build(found, older, newer)
    if problems := claims_format.problems(rows.with_columns(pl.all().cast(pl.String).str.replace(r"\.0$", ".00"))):
        raise ValueError("the generated claims break the claim format: " + "; ".join(problems))
    claims_format.write(rows, out)
    with out.with_name(out.stem + ".manifest.jsonl").open("w") as f:
        f.writelines(json.dumps(record) + "\n" for record in manifest)
    return found, manifest


def main(arguments: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--from", dest="older", required=True, metavar="QUARTER")
    parser.add_argument("--to", dest="newer", required=True, metavar="QUARTER")
    parser.add_argument("--out", type=Path, required=True, help="claim file to write (.tsv)")
    parser.add_argument("--raw", type=Path, default=ROOT / "data" / "raw", help="folder with the raw CMS tables")
    parser.add_argument("--per-kind", type=int, default=200, help="changes of each kind and claim type (default 200)")
    parser.add_argument("--all", action="store_true", help="use every change")
    args = parser.parse_args(arguments)
    if args.older >= args.newer:
        parser.error("--from must be an earlier quarter than --to")
    try:
        found, manifest = generate(args.raw, args.older, args.newer, args.out, None if args.all else args.per_kind)
    except (FileNotFoundError, ValueError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    for (claim_type, kind), n in sorted(Counter((c.claim_type, c.kind) for c in found).items()):
        print(f"{claim_type} {kind}: {n:,}")
    print(f"{len(manifest):,} claims written to {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
