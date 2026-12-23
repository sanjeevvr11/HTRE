#!/usr/bin/env python3
"""A slow, simple reference checker. Its results are the answer key for the Java engine.

    python tools/oracle.py --in data/claims/claims_small.tsv --out data/processed/oracle.jsonl
    python tools/oracle.py --in CLAIMS.tsv --out RESULTS.jsonl --raw testdata/mini_tables --quarters 2026Q1,2026Q2

Written only from CLAUDE.md section 3 and docs/ASSUMPTIONS.md (A-01 to A-11), without reading the engine. Keep it that
way: if the two disagree, go back to the rules, never to the Java code. It uses its own table reader (cms_tables.py)
on the raw CMS files, not the engine's snapshots.

The output has one JSON object per claim line, in input order: claim_id, line_no, result, edits and bypassed.
"""

from __future__ import annotations

import argparse
import json
import sys
from collections import defaultdict
from dataclasses import dataclass, field
from pathlib import Path

import polars as pl
import yaml

import claims_format
import cms_tables

ROOT = Path(__file__).resolve().parent.parent
CONFIG = ROOT / "config"
X_MODIFIERS_AND_59 = {"59", "XE", "XP", "XS", "XU"}


@dataclass(frozen=True)
class Settings:
    anatomic: frozenset[str]
    ncci: frozenset[str]  # every NCCI-associated modifier, the anatomic ones included
    modifier_scope: str = "either"
    deletion_date_inclusive: bool = True
    same_anatomic_modifier_blocks_bypass: bool = True
    ignore_59_x_on_em: bool = True

    def __post_init__(self) -> None:
        if self.modifier_scope not in ("either", "column2_only"):
            raise ValueError(f"unknown ptp.modifier_scope: {self.modifier_scope}")


@dataclass
class Line:
    claim_id: str
    line_no: int
    provider_id: str
    claim_type: str
    dos: str  # ISO dates compare correctly as text
    hcpcs: str
    modifiers: set[str]
    units: int
    result: str = "PASS"
    edits: list[dict] = field(default_factory=list)
    bypassed: list[dict] = field(default_factory=list)


@dataclass
class Tables:
    """One claim type in one quarter."""

    ptp: dict[tuple[str, str], list[tuple[str, str, int]]]  # (column 1, column 2) -> (effective, deletion, indicator)
    mue: dict[str, tuple[int, int]]  # code -> (MUE value, MAI)


def load_settings(config: Path = CONFIG) -> Settings:
    ptp = yaml.safe_load((config / "engine.yaml").read_text())["ptp"]
    modifiers = yaml.safe_load((config / "ncci_modifiers.yaml").read_text())
    return Settings(anatomic=frozenset(modifiers["anatomic"]), ncci=frozenset(sum(modifiers.values(), [])), **ptp)


def load_tables(raw: Path, claim_type: str, quarter: str, codes: set[str]) -> Tables:
    """The rows that can matter for claims with these codes. Loading every row would take too much memory."""
    rows = cms_tables.read_ptp(raw, claim_type, quarter).filter(
        pl.col("column1").is_in(list(codes)) & pl.col("column2").is_in(list(codes)))
    ptp = defaultdict(list)
    for column1, column2, effective, deletion, indicator in rows.select(
            "column1", "column2", "effective", "deletion", "indicator").iter_rows():
        ptp[column1, column2].append((effective, deletion, indicator))
    mue = {code: (value, mai) for code, value, mai in cms_tables.read_mue(raw, claim_type, quarter).iter_rows()}
    return Tables(dict(ptp), mue)


def quarter_of(dos: str) -> str:
    return f"{dos[:4]}Q{(int(dos[5:7]) + 2) // 3}"


def check(lines: list[Line], raw: Path, quarters: list[str], settings: Settings) -> None:
    """Fill in the result, edits and bypassed edits of every line."""
    codes = {line.hcpcs for line in lines}
    tables: dict[tuple[str, str], Tables] = {}
    groups = defaultdict(list)
    for line in lines:
        # Sections 3.2 and 3.3 with A-01 and A-05: edits look at one claim, provider and date.
        groups[line.claim_id, line.claim_type, line.provider_id, line.dos].append(line)

    for (_, claim_type, _, dos), group in groups.items():
        quarter = quarter_of(dos)
        if quarter not in quarters:
            for line in group:
                line.result = "NO_TABLE_VERSION"
            continue
        if (claim_type, quarter) not in tables:
            tables[claim_type, quarter] = load_tables(raw, claim_type, quarter, codes)
        version = f"{claim_type}-{quarter}"
        check_ptp(group, tables[claim_type, quarter].ptp, f"PTP-{version}", settings)
        check_mue(group, tables[claim_type, quarter].mue, f"MUE-{version}")
        for line in group:
            line.result = "EDIT" if line.edits else "PASS"


def check_ptp(group: list[Line], ptp: dict, version: str, settings: Settings) -> None:
    """Section 3.2. The edit goes on the column 2 line."""
    for line2 in group:
        fired, bypassed = set(), set()
        for line1 in group:
            if line1 is line2:
                continue
            for effective, deletion, indicator in ptp.get((line1.hcpcs, line2.hcpcs), []):
                if indicator == 9 or not is_active(line2.dos, effective, deletion, settings):
                    continue
                rule_id = f"PTP:{line1.hcpcs}:{line2.hcpcs}"
                if indicator == 1 and is_bypassed(line1, line2, settings):
                    bypassed.add(rule_id)
                else:
                    fired.add(rule_id)
        line2.edits += [{"edit_type": "PTP", "rule_id": r, "table_version": version} for r in sorted(fired)]
        # A-10: one column 1 line without a bypass is enough, so an edit that fired was not switched off.
        line2.bypassed += [{"rule_id": r, "table_version": version} for r in sorted(bypassed - fired)]


def is_active(dos: str, effective: str, deletion: str, settings: Settings) -> bool:
    """A-02: the deletion date is the last active day."""
    if dos == deletion:
        return settings.deletion_date_inclusive and effective <= dos
    return effective <= dos < deletion


def is_bypassed(line1: Line, line2: Line, settings: Settings) -> bool:
    """Whether the modifiers of the two lines switch off an edit with modifier indicator 1."""
    modifiers1, modifiers2 = ncci_modifiers(line1, settings), ncci_modifiers(line2, settings)
    usable = modifiers2 if settings.modifier_scope == "column2_only" else modifiers1 | modifiers2
    if settings.same_anatomic_modifier_blocks_bypass:
        # A-07: an anatomic modifier on both codes does not count. Any other NCCI modifier still does.
        usable = usable - (modifiers1 & modifiers2 & settings.anatomic)
    return bool(usable)


def ncci_modifiers(line: Line, settings: Settings) -> set[str]:
    modifiers = line.modifiers & settings.ncci
    if settings.ignore_59_x_on_em and is_em_or_77427(line.hcpcs):
        modifiers = modifiers - X_MODIFIERS_AND_59  # A-08
    return modifiers


def is_em_or_77427(hcpcs: str) -> bool:
    return hcpcs == "77427" or (hcpcs.isdigit() and 99202 <= int(hcpcs) <= 99499)


def check_mue(group: list[Line], mue: dict[str, tuple[int, int]], version: str) -> None:
    """Section 3.3. A-11: every line counts, whether or not it has a PTP edit."""
    by_code = defaultdict(list)
    for line in group:
        by_code[line.hcpcs].append(line)
    for hcpcs, same_code in by_code.items():
        if hcpcs not in mue:
            continue
        value, mai = mue[hcpcs]
        edit = {"edit_type": "MUE", "rule_id": f"MUE:{hcpcs}", "table_version": version}
        if mai == 1:
            for line in same_code:
                if line.units > value:
                    line.edits.append(edit)
        elif sum(line.units for line in same_code) > value:
            first = same_code[0]
            group_id = f"{first.claim_id}/{first.provider_id}/{first.dos}/{hcpcs}"
            for line in same_code:
                line.edits.append(edit | {"group_id": group_id})


def read_claims(path: Path) -> list[Line]:
    rows = claims_format.read(path)
    if found := claims_format.problems(rows):
        raise ValueError(f"{path} is not a valid claim file: " + "; ".join(found))
    return [
        Line(row["claim_id"], int(row["line_no"]), row["provider_id"], row["claim_type"], row["dos"], row["hcpcs"],
             set(row["modifiers"].split(",")) - {""}, int(row["units"]))
        for row in rows.iter_rows(named=True)
    ]


def write_results(lines: list[Line], path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with path.open("w") as f:
        for line in lines:
            f.write(json.dumps({"claim_id": line.claim_id, "line_no": line.line_no, "result": line.result,
                                "edits": line.edits, "bypassed": line.bypassed}) + "\n")


def main(arguments: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Check a claim file with the slow reference checker.")
    parser.add_argument("--in", dest="claims", type=Path, required=True, help="claim file (.tsv)")
    parser.add_argument("--out", type=Path, required=True, help="where to write the results (.jsonl)")
    parser.add_argument("--raw", type=Path, default=ROOT / "data" / "raw", help="folder with the raw CMS tables")
    parser.add_argument("--quarters", help="comma-separated; default: preload_quarters in config/engine.yaml")
    args = parser.parse_args(arguments)

    if args.quarters:
        quarters = args.quarters.split(",")
    else:
        quarters = yaml.safe_load((CONFIG / "engine.yaml").read_text())["preload_quarters"]
    try:
        lines = read_claims(args.claims)
        check(lines, args.raw, quarters, load_settings())
    except (FileNotFoundError, ValueError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 1
    write_results(lines, args.out)

    counts = {result: sum(line.result == result for line in lines) for result in ("PASS", "EDIT", "NO_TABLE_VERSION")}
    print(f"{len(lines):,} lines: " + ", ".join(f"{n:,} {result}" for result, n in counts.items()))
    return 0


if __name__ == "__main__":
    sys.exit(main())
