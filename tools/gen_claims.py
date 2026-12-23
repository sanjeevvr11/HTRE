#!/usr/bin/env python3
"""Write claim files in the engine's input format from the pool that prep_claims.py made.

    python tools/gen_claims.py                             the files listed under "outputs" in config/dataprep.yaml
    python tools/gen_claims.py --name big --lines 5000000  one file of any size

Each file gets a <name>.manifest.jsonl with the injections it contains. When a file needs more lines than the pool has,
the pool repeats with new claim IDs.
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

import polars as pl
import yaml

import claims_format
from prep_claims import CONFIG, PROCESSED, ROOT

CLAIMS = ROOT / "data" / "claims"


def take(pool: pl.DataFrame, manifest: pl.DataFrame, lines: int) -> tuple[pl.DataFrame, pl.DataFrame]:
    """The first claims of the pool that together have at least this many lines, and their injections."""
    line_parts, manifest_parts = [], []
    missing, copy = lines, 1
    while missing > 0:
        # Up to the end of the claim that holds the last line needed.
        last_rank = pool["rank"][min(missing, pool.height) - 1]
        for source, parts in ((pool, line_parts), (manifest, manifest_parts)):
            part = source.filter(pl.col("rank") <= last_rank)
            if copy > 1:
                part = part.with_columns(claim_id=pl.col("claim_id") + f"-{copy}")
            parts.append(part)
        missing -= line_parts[-1].height
        copy += 1
    return pl.concat(line_parts), pl.concat(manifest_parts)


def generate(pool: pl.DataFrame, manifest: pl.DataFrame, name: str, lines: int, folder: Path) -> list[str]:
    """Write one claim file and its manifest, then read the file back and return what is wrong with it."""
    claims, injections = take(pool, manifest, lines)
    target = folder / f"{name}.tsv"
    manifest_target = folder / f"{name}.manifest.jsonl"
    claims_format.write(claims, target)
    injections.drop("rank").write_ndjson(manifest_target)

    written = claims_format.read(target)
    problems = claims_format.problems(written)
    if written.height != claims.height:
        problems.append(f"{claims.height} lines went in, {written.height} came back")
    print(f"{name}: {written.height:,} lines, {written['claim_id'].n_unique():,} claims, {injections.height:,} injections, "
          f"{target.stat().st_size / 1e6:.1f} MB, schema {'ok' if not problems else 'BROKEN: ' + '; '.join(problems)}")
    for path in (target, manifest_target):
        print(f"  sha256 {claims_format.sha256(path)}  {path.name}")
    return problems


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("--name", help="write only this file")
    parser.add_argument("--lines", type=int, help="its number of lines")
    args = parser.parse_args()
    if (args.name is None) != (args.lines is None) or (args.lines is not None and args.lines < 1):
        parser.error("--name and a positive --lines go together")
    if not (PROCESSED / "claims.parquet").exists():
        print("The claim pool is missing. Run tools/prep_claims.py first.", file=sys.stderr)
        return 1
    pool = pl.read_parquet(PROCESSED / "claims.parquet")
    manifest = pl.read_ndjson(PROCESSED / "manifest.jsonl")
    outputs = {args.name: args.lines} if args.name else yaml.safe_load(CONFIG.read_text())["outputs"]
    problems = [p for name, lines in outputs.items() for p in generate(pool, manifest, name, lines, CLAIMS)]
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
