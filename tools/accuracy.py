#!/usr/bin/env python3
"""Check the engine against every source of expected edits, and print precision and recall for each.

    python tools/accuracy.py                    everything: edge cases, injected claims and the oracle (needs CMS data)
    python tools/accuracy.py --edge-cases-only  only what works on a fresh clone without any data
    python tools/accuracy.py --all-changes      edge cases for every changed rule, not only a sample
    python tools/accuracy.py --claims FILE      another claim file than claims_small

Build the engine first: (cd engine && ./gradlew installDist).
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import tempfile
from collections import defaultdict
from pathlib import Path

import polars as pl
import yaml

import claims_format
import edge_cases
import metrics

ROOT = Path(__file__).resolve().parent.parent
EDGE_CASES = ROOT / "testdata" / "edge_cases"
RAW = ROOT / "data" / "raw"
NEWEST = ("2026Q4", "2027Q1")
MINI_TABLES = ROOT / "testdata" / "mini_tables"
HTRE = ROOT / "engine" / "build" / "install" / "htre" / "bin" / ("htre.bat" if os.name == "nt" else "htre")
ORACLE = ROOT / "tools" / "oracle.py"
CASE_FIELDS = {"name", "quarters", "type", "date", "provider", "lines", "edits", "bypassed", "no_table", "groups"}
LINE_FIELDS = {"code", "mods", "units", "date", "provider"}


# --- Hand-written cases ---------------------------------------------------------------------------------------------

def load_cases(folder: Path = EDGE_CASES) -> list[dict]:
    cases = [case for path in sorted(folder.glob("*.yaml")) for case in yaml.safe_load(path.read_text())]
    names = [case["name"] for case in cases]
    if len(set(names)) != len(names):
        raise ValueError("two edge cases have the same name")
    for case in cases:
        unknown = case.keys() - CASE_FIELDS | {f for line in case["lines"] for f in line.keys() - LINE_FIELDS}
        if unknown:
            raise ValueError(f"{case['name']}: unknown fields {sorted(unknown)}")
        case.setdefault("quarters", ["2026Q1", "2026Q2"])
        case.setdefault("type", "PRA")
    return cases


def case_lines(claim_id: str, case: dict) -> list[dict]:
    """The case as rows of a claim file."""
    return [{
        "claim_id": claim_id, "line_no": n, "bene_id": "B1", "provider_id": line.get("provider", case.get("provider", "P1")),
        "claim_type": case["type"], "dos": str(line.get("date", case["date"])), "hcpcs": line["code"],
        "modifiers": ",".join(line.get("mods", [])), "units": line.get("units", 1), "paid_amount": 1.0,
    } for n, line in enumerate(case["lines"], 1)]


def case_results(claim_id: str, case: dict) -> list[dict]:
    """The expected outcome, in the same form as engine and oracle output."""
    group_of = {n: str(i) for i, group in enumerate(case.get("groups", [])) for n in group}

    def rules(field: str, n: int) -> list[dict]:
        found = []
        for text in case.get(field, {}).get(n, []):
            rule_id, quarter = text.split(" @")
            kind = rule_id.split(":")[0]
            found.append({"edit_type": kind, "rule_id": rule_id, "table_version": f"{kind}-{case['type']}-{quarter}"}
                         | ({"group_id": group_of[n]} if kind == "MUE" and n in group_of else {}))
        return found

    results = []
    for n in range(1, len(case["lines"]) + 1):
        edits = rules("edits", n)
        result = metrics.NO_TABLE if n in case.get("no_table", []) else "EDIT" if edits else "PASS"
        results.append({"claim_id": claim_id, "line_no": n, "result": result, "edits": edits,
                        "bypassed": rules("bypassed", n)})
    return results


def check_edge_cases(folder: Path, with_oracle: bool) -> bool:
    """Run the engine, and the oracle if there is one, on all cases. Cases that load other quarters run separately."""
    cases = load_cases()
    ids = {f"E{n:03}": case for n, case in enumerate(cases, 1)}
    by_quarters = defaultdict(list)
    for claim_id, case in ids.items():
        by_quarters[tuple(case["quarters"])].append(claim_id)
    tables = folder / "tables"
    htre("tables", "build", "--raw", MINI_TABLES, "--tables", tables)

    expected = [record for claim_id, case in ids.items() for record in case_results(claim_id, case)]
    engine, oracle = [], []
    for quarters, claim_ids in by_quarters.items():
        claims = folder / f"edge_{'_'.join(quarters)}.tsv"
        claims_format.write(pl.DataFrame([row for i in claim_ids for row in case_lines(i, ids[i])]), claims)
        engine += run_engine(claims, folder / "engine.jsonl", "--tables", tables, "--quarters", ",".join(quarters))
        if with_oracle:
            oracle += run_oracle(claims, folder / "oracle.jsonl", "--raw", MINI_TABLES, "--quarters", ",".join(quarters))
    same = metrics.report(f"Engine against {len(cases)} hand-written edge cases",
                          metrics.outcomes(expected), metrics.outcomes(engine))
    if with_oracle:
        same &= metrics.report(f"Oracle against {len(cases)} hand-written edge cases",
                               metrics.outcomes(expected), metrics.outcomes(oracle))
    if not same:
        print("Case names:", *(f"  {i} {case['name']}" for i, case in ids.items()), sep="\n")
    return same


# --- Generated edge cases -------------------------------------------------------------------------------------------

def check_generated(folder: Path, name: str, raw: Path, quarters: tuple[str, str], per_kind: int | None,
                    with_oracle: bool, *options: object) -> bool:
    """Claims at the edges of every rule that changed between two quarters. See edge_cases.py."""
    claims = folder / "generated.tsv"
    found, manifest = edge_cases.generate(raw, *quarters, claims, per_kind)
    engine = run_engine(claims, folder / "engine.jsonl", "--quarters", ",".join(quarters), *options)
    same = check_injections(f"Engine against {len(manifest):,} generated edge cases for {len(found):,} changed rules, "
                            f"{' to '.join(quarters)}, {name}", manifest, engine, list(quarters))
    if with_oracle:
        oracle = run_oracle(claims, folder / "oracle.jsonl", "--raw", raw, "--quarters", ",".join(quarters))
        same &= metrics.report(f"Engine against the oracle on these claims, {name}",
                               metrics.outcomes(oracle), metrics.outcomes(engine))
    return same


# --- Injected claims ------------------------------------------------------------------------------------------------

def check_injections(title: str, manifest: list[dict], results: list[dict], loaded: list[str]) -> bool:
    """Whether each injected rule did what the manifest says. Says nothing about other edits on those claims."""
    lines = {(r["claim_id"], r["line_no"]): r for r in results}
    counts: dict[tuple[str, str], list[int]] = defaultdict(lambda: [0, 0])
    wrong = []
    for record in manifest:
        flagged = [lines[record["claim_id"], n] for n in record["line_nos"]]
        if record["table_version"].split("-")[-1] not in loaded:
            case = (metrics.NO_TABLE, "quarter not loaded")
            right = all(r["result"] == metrics.NO_TABLE for r in flagged)
        else:
            case = (record["expected"], record["case"])
            rule = (record["rule_id"], record["table_version"])
            fired = [rule in {(e["rule_id"], e["table_version"]) for e in r["edits"]} for r in flagged]
            bypassed = [rule in {(b["rule_id"], b["table_version"]) for b in metrics.bypassed_rules(r)} for r in flagged]
            right = {"EDIT": all(fired), "BYPASS": all(bypassed) and not any(fired),
                     "NO_EDIT": not any(fired)}[record["expected"]]
        counts[case][0 if right else 1] += 1
        if not right:
            wrong.append(record)
    print(f"## {title}\n\n| Expected | Case | Right | Wrong |\n|---|---|---:|---:|")
    for (expected, case), (right_count, wrong_count) in sorted(counts.items()):
        print(f"| {expected} | {case} | {right_count:,} | {wrong_count:,} |")
    print()
    for record in wrong[:20]:
        print(f"  wrong: {json.dumps(record)}")
    return not wrong


# --- Running the programs -------------------------------------------------------------------------------------------

def htre(*args: object) -> None:
    _run(HTRE, *args)


def run_engine(claims: Path, out: Path, *options: object) -> list[dict]:
    htre("run", "--in", claims, "--out", out, "--trace", "--no-rules", *options)
    return _read(out)


def run_oracle(claims: Path, out: Path, *options: object) -> list[dict]:
    _run(sys.executable, ORACLE, "--in", claims, "--out", out, *options)
    return _read(out)


def _run(*command: object) -> None:
    done = subprocess.run([str(part) for part in command], cwd=ROOT, capture_output=True, text=True)
    if done.returncode != 0:
        raise SystemExit(f"{' '.join(str(p) for p in command)} failed:\n{done.stdout}{done.stderr}")


def _read(path: Path) -> list[dict]:
    with path.open() as f:
        return [json.loads(line) for line in f]


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--edge-cases-only", action="store_true")
    parser.add_argument("--all-changes", action="store_true")
    parser.add_argument("--claims", type=Path, default=ROOT / "data" / "claims" / "claims_small.tsv")
    args = parser.parse_args()
    if not HTRE.exists():
        print("The engine is not built. Run: (cd engine && ./gradlew installDist)", file=sys.stderr)
        return 1
    with tempfile.TemporaryDirectory() as name:
        folder = Path(name)
        same = check_edge_cases(folder, with_oracle=not args.edge_cases_only)
        same &= check_generated(folder, "synthetic tables", MINI_TABLES, ("2026Q1", "2026Q2"), None,
                                not args.edge_cases_only, "--tables", folder / "tables")
        if not args.edge_cases_only:
            claims = args.claims.resolve()
            engine = run_engine(claims, folder / "engine.jsonl")
            loaded = yaml.safe_load((ROOT / "config" / "engine.yaml").read_text())["preload_quarters"]
            injected = _read(claims.with_name(claims.stem + ".manifest.jsonl"))
            same &= check_injections(f"Engine against {len(injected):,} injected cases", injected, engine, loaded)
            oracle = run_oracle(claims, folder / "oracle.jsonl")
            same &= metrics.report(f"Engine against the oracle on {claims.name}",
                                   metrics.outcomes(oracle), metrics.outcomes(engine))
            same &= check_generated(folder, "CMS tables", RAW, NEWEST, None if args.all_changes else 200, True)
    print("Everything matches." if same else "There are mismatches.")
    return 0 if same else 1


if __name__ == "__main__":
    sys.exit(main())
