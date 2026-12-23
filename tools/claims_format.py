"""The claim file the engine reads: one tab-separated line per claim line, with a header row.

The lines of one claim are next to each other. Modifiers are joined with commas, and the field is empty without any.
"""

from __future__ import annotations

import hashlib
from pathlib import Path

import polars as pl

COLUMNS = ["claim_id", "line_no", "bene_id", "provider_id", "claim_type", "dos", "hcpcs", "modifiers", "units",
           "paid_amount"]
PATTERNS = {
    "claim_id": r"^[0-9A-Za-z-]+$",
    "line_no": r"^[1-9]\d{0,8}$",
    "bene_id": r"^[0-9A-Za-z]+$",
    "provider_id": r"^[0-9A-Za-z]+$",
    "claim_type": r"^(PRA|OPH)$",
    "dos": r"^\d{4}-\d{2}-\d{2}$",
    "hcpcs": r"^[0-9A-Z]{5}$",
    "modifiers": r"^([0-9A-Z]{2}(,[0-9A-Z]{2}){0,3})?$",
    "units": r"^[1-9]\d{0,8}$",
    "paid_amount": r"^-?\d+\.\d{2}$",
}


def write(lines: pl.DataFrame, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    lines.select(COLUMNS).write_csv(path, separator="\t", float_precision=2, quote_style="never")


def read(path: Path) -> pl.DataFrame:
    """Every column as text, exactly as written."""
    return pl.read_csv(path, separator="\t", infer_schema=False, quote_char=None).with_columns(pl.all().fill_null(""))


def problems(lines: pl.DataFrame) -> list[str]:
    """What breaks the schema of CLAUDE.md section 3.1. Empty if the file is valid."""
    if lines.columns != COLUMNS:
        return [f"columns are {lines.columns}, expected {COLUMNS}"]
    found = []
    bad = lines.select((~pl.col(c).str.contains(p)).sum() for c, p in PATTERNS.items()).row(0, named=True)
    found += [f"{n} lines with a bad {column}" for column, n in bad.items() if n]
    bad_dates = lines["dos"].str.to_date("%Y-%m-%d", strict=False).null_count()
    if bad_dates:
        found.append(f"{bad_dates} lines with a date that does not exist")
    number = pl.col("line_no").cast(pl.Int64, strict=False)
    if lines.select((number.diff() <= 0) & (pl.col("claim_id") == pl.col("claim_id").shift())).to_series().any():
        found.append("the line numbers of a claim do not increase")
    blocks = lines["claim_id"].rle_id().max()
    if blocks is not None and blocks + 1 != lines["claim_id"].n_unique():
        found.append("the lines of a claim are not next to each other")
    per_claim = lines.select("claim_id", "claim_type", "bene_id").unique()
    if per_claim.height != lines["claim_id"].n_unique():
        found.append("a claim has more than one claim type or beneficiary")
    return found


def sha256(path: Path) -> str:
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()
