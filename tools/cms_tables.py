"""Read the raw NCCI tables in Python.

The Java engine has its own parser. This one is written separately, straight from the raw CMS files, so that Python
results can be used to check the engine.
"""

from __future__ import annotations

import csv
import io
import zipfile
from pathlib import Path

import polars as pl

NOT_DELETED = "9999-12-31"
PTP_COLUMNS = ["column1", "column2", "prior_1996", "effective", "deletion", "indicator", "rationale"]


def read_ptp(raw: Path, claim_type: str, quarter: str) -> pl.DataFrame:
    """Every PTP row: column1, column2, effective, deletion (ISO dates, the last active day), indicator."""
    frames = []
    for text in _texts(raw / "ptp" / claim_type / quarter, ".txt"):
        frames.append(
            pl.read_csv(text, separator="\t", has_header=False, quote_char=None,
                        schema=dict.fromkeys(PTP_COLUMNS, pl.String))
            .filter(pl.col("effective").str.contains(r"^\d{8}$"))  # drops the header lines
            .select(
                pl.col("column1", "column2").str.strip_chars(),
                _iso(pl.col("effective")).alias("effective"),
                pl.when(pl.col("deletion").str.strip_chars() == "*").then(pl.lit(NOT_DELETED))
                .otherwise(_iso(pl.col("deletion"))).alias("deletion"),
                pl.col("indicator").str.strip_chars().cast(pl.Int8),
            )
        )
    return pl.concat(frames)


def read_mue(raw: Path, claim_type: str, quarter: str) -> pl.DataFrame:
    """Every MUE row: hcpcs, value, mai (1, 2 or 3)."""
    rows = []
    for text in _texts(raw / "mue" / claim_type / quarter, ".csv"):
        for row in csv.reader(io.StringIO(text.decode("latin-1"), newline="")):
            if len(row) >= 3 and row[1].strip().isdigit():  # skips the notice and the header
                rows.append((row[0].strip(), int(row[1]), int(row[2].strip()[0])))
    return pl.DataFrame(rows, schema={"hcpcs": pl.String, "value": pl.Int64, "mai": pl.Int8}, orient="row")


def _iso(column: pl.Expr) -> pl.Expr:
    text = column.str.strip_chars()
    return pl.concat_str(text.str.slice(0, 4), text.str.slice(4, 2), text.str.slice(6, 2), separator="-")


def _texts(folder: Path, extension: str) -> list[bytes]:
    """The content of each table file in a folder, zipped or not. CMS zips also hold an .xlsx copy."""
    texts = []
    for path in sorted(folder.glob("*")):
        if path.suffix.lower() == extension:
            texts.append(path.read_bytes())
        elif path.suffix.lower() == ".zip":
            with zipfile.ZipFile(path) as z:
                texts += [z.read(name) for name in z.namelist() if name.lower().endswith(extension)]
    if not texts:
        raise FileNotFoundError(f"no {extension} table in {folder}. Run tools/download.py first")
    return texts
