#!/usr/bin/env python3
"""Turn DE-SynPUF claims into the pool of claim lines that gen_claims.py writes engine input from.

    python tools/prep_claims.py

It samples whole claims, shifts their dates, adds synthetic units and modifiers, and injects NCCI code pairs and MUE
cases. Settings are in config/dataprep.yaml. Results go to data/processed/:

    claims.parquet    the claim lines, in random claim order
    manifest.jsonl    one record per injection, with the outcome it must have
"""

from __future__ import annotations

import argparse
import shutil
import sys
import tempfile
import time
import zipfile
from pathlib import Path

import numpy as np
import polars as pl
import yaml

import cms_tables

ROOT = Path(__file__).resolve().parent.parent
CONFIG = ROOT / "config" / "dataprep.yaml"
RAW = ROOT / "data" / "raw"
PROCESSED = ROOT / "data" / "processed"

CARRIER_LINES = 13
OUTPATIENT_LINES = 45
CODE = r"^[0-9A-Z]{5}$"
UNKNOWN_PROVIDER = "UNKNOWN"

# CMS ignores these on E&M codes and 77427 (A-08), so they cannot bypass an edit there.
DISTINCT_SERVICE = ["59", "XE", "XP", "XS", "XU"]

# Each PTP case: modifier indicator, modifier on the column 1 line, modifier on the column 2 line, expected outcome.
# The outcomes follow CLAUDE.md section 3.2 with the default settings in config/engine.yaml.
PTP_CASES = {
    "indicator0_no_modifier": (0, "", "", "EDIT"),
    "indicator0_ncci_modifier": (0, "", "59", "EDIT"),
    "indicator1_no_modifier": (1, "", "", "EDIT"),
    "indicator1_other_modifier": (1, "", "26", "EDIT"),
    "indicator1_same_side": (1, "LT", "LT", "EDIT"),
    "indicator1_two_sides": (1, "LT", "RT", "BYPASS"),
    "indicator1_on_column1": (1, "91", "", "BYPASS"),
    "indicator1_on_column2": (1, "", "91", "BYPASS"),
    "indicator1_59": (1, "", "59", "BYPASS"),
    "indicator1_59_on_em": (1, "", "59", "EDIT"),
}

# Each MUE case: MAI values, smallest MUE value it works for, units per line as a function of that value, outcome.
MUE_CASES = {
    "line_at_value": ([1], 1, [lambda v: v], "NO_EDIT"),
    "line_over": ([1], 0, [lambda v: v + 1], "EDIT"),
    "line_split_over": ([1], 1, [lambda v: v, lambda v: v], "NO_EDIT"),
    "date_at_value": ([2, 3], 1, [lambda v: v], "NO_EDIT"),
    "date_over": ([2, 3], 1, [lambda v: v + 1], "EDIT"),
    "date_split_at_value": ([2, 3], 2, [lambda v: v - 1, lambda v: v * 0 + 1], "NO_EDIT"),
    "date_split_over": ([2, 3], 1, [lambda v: v, lambda v: v * 0 + 1], "EDIT"),
    "date_value_zero": ([2, 3], 0, [lambda v: v + 1], "EDIT"),
}


def rng(config: dict, step: str) -> np.random.Generator:
    """A separate random stream per step, so changing one step does not reshuffle the others."""
    return np.random.default_rng([config["seed"], *step.encode()])


# --- SynPUF to normalized lines -------------------------------------------------------------------------------------

def shifted(column: str, years: int) -> pl.Expr:
    """YYYYMMDD text to a shifted date. February 29 becomes February 28 when the target year has none."""
    return pl.col(column).str.to_date("%Y%m%d").dt.offset_by(f"{years}y")


def quarter_of(date: pl.Expr) -> pl.Expr:
    return pl.format("{}Q{}", date.dt.year(), date.dt.quarter())


def carrier_claims(files: list[Path], years: int) -> pl.LazyFrame:
    """One row per claim, with a `lines` count and the 13 code, provider and payment columns."""
    codes = [pl.col(f"HCPCS_CD_{i}") for i in range(1, CARRIER_LINES + 1)]
    return pl.scan_csv(files, infer_schema=False).with_columns(
        claim_type=pl.lit("PRA"), dos=shifted("CLM_FROM_DT", years), lines=_valid_codes(codes))


def outpatient_claims(files: list[Path], years: int) -> pl.LazyFrame:
    """Segment 1 rows only, like carrier_claims. Segment 2 has no dates, so its codes are attached here."""
    codes = [f"HCPCS_CD_{i}" for i in range(1, OUTPATIENT_LINES + 1)]
    rows = pl.scan_csv(files, infer_schema=False)
    second = rows.filter(pl.col("SEGMENT") == "2").select("CLM_ID", *[pl.col(c).name.suffix("_S2") for c in codes])
    return (
        rows.filter(pl.col("SEGMENT") == "1")
        .join(second, on="CLM_ID", how="left")
        .with_columns(claim_type=pl.lit("OPH"), dos=shifted("CLM_FROM_DT", years),
                      lines=_valid_codes([pl.col(c + s) for s in ("", "_S2") for c in codes]))
    )


def _valid_codes(codes: list[pl.Expr]) -> pl.Expr:
    return pl.sum_horizontal(c.str.contains(CODE).fill_null(False) for c in codes)


def sample_claims(claims: pl.DataFrame, config: dict) -> pl.DataFrame:
    """Pick whole claims in random order until each date group has its share of the pool.

    `claims` has CLM_ID, dos and lines. The result adds `quarter` and `rank`, the position in the pool.
    """
    group = (
        pl.when(~pl.col("quarter").is_in(config["quarters"])).then(pl.lit("no_table"))
        .when(pl.col("quarter") == config["hot_reload_quarter"]).then(pl.lit("hot_reload"))
        .otherwise(pl.lit("preloaded"))
    )
    claims = claims.filter(pl.col("lines") > 0).with_columns(quarter=quarter_of(pl.col("dos"))).sort("CLM_ID")
    claims = claims.with_columns(group=group, draw=pl.Series(rng(config, "sample").random(claims.height)))
    target = pl.col("group").replace_strict(
        {name: share * config["pool_lines"] for name, share in config["date_mix"].items()}, return_dtype=pl.Float64)
    before = pl.col("lines").cum_sum().over("group") - pl.col("lines")
    chosen = claims.sort("draw").filter(before < target)
    # Shuffle again. Small groups fill up first, so the order above would put most of their claims at the start.
    order = pl.Series(rng(config, "order").random(chosen.height))
    return chosen.with_columns(order=order).sort("order").with_row_index("rank").select("CLM_ID", "quarter", "rank")


def carrier_lines(claims: pl.LazyFrame, chosen: pl.DataFrame) -> pl.DataFrame:
    return _collect_lines(claims, chosen, [
        (i, f"HCPCS_CD_{i}", pl.col(f"PRF_PHYSN_NPI_{i}"),
         pl.col(f"LINE_NCH_PMT_AMT_{i}").cast(pl.Float64)) for i in range(1, CARRIER_LINES + 1)])


def outpatient_lines(claims: pl.LazyFrame, chosen: pl.DataFrame) -> pl.DataFrame:
    """Outpatient claims have one payment, which is split evenly. The first lines take the odd cents."""
    lines = _collect_lines(claims, chosen, [
        (i + OUTPATIENT_LINES * s, f"HCPCS_CD_{i}{suffix}", pl.col("PRVDR_NUM"),
         pl.col("CLM_PMT_AMT").cast(pl.Float64))
        for s, suffix in enumerate(("", "_S2")) for i in range(1, OUTPATIENT_LINES + 1)])
    cents = (pl.col("paid_amount") * 100).round().cast(pl.Int64)
    count = pl.len().over("claim_id").cast(pl.Int64)
    position = pl.col("line_no").rank("ordinal").over("claim_id").cast(pl.Int64) - 1
    return lines.with_columns(paid_amount=(cents // count + (position < cents % count)) / 100)


def _collect_lines(claims: pl.LazyFrame, chosen: pl.DataFrame, columns: list[tuple]) -> pl.DataFrame:
    """One row per line with a valid code. The line number is the position in the SynPUF claim."""
    claims = claims.join(chosen.lazy(), on="CLM_ID", how="inner").collect(engine="streaming")
    return pl.concat([
        claims.filter(pl.col(code).str.contains(CODE).fill_null(False)).select(
            "rank", "quarter", "claim_type",
            claim_id="CLM_ID", line_no=pl.lit(number, pl.Int32), bene_id="DESYNPUF_ID",
            provider_id=provider.fill_null(UNKNOWN_PROVIDER), dos=pl.col("dos").dt.strftime("%Y-%m-%d"),
            hcpcs=code, paid_amount=paid)
        for number, code, provider, paid in columns
    ]).sort("rank", "line_no")


# --- Synthetic fields -----------------------------------------------------------------------------------------------

def add_units(lines: pl.DataFrame, mue: pl.DataFrame, config: dict) -> pl.DataFrame:
    """`mue` has claim_type, quarter, hcpcs, value and mai. Codes without a limit are treated like a limit of 1."""
    settings = config["units"]
    random = rng(config, "units")
    more = random.random(lines.height) < settings["more_than_one"]
    # Inverse of the geometric distribution: 2, then one more with probability `continue` each time.
    extra = np.floor(np.log(1 - random.random(lines.height)) / np.log(settings["continue"]))
    drawn = np.where(more, np.minimum(2 + extra, settings["most"]), 1).astype(np.int64)
    limit = pl.col("value").fill_null(1).clip(lower_bound=1)
    return (
        lines.join(mue.drop("mai"), on=["claim_type", "quarter", "hcpcs"], how="left", maintain_order="left")
        .with_columns(units=pl.min_horizontal(pl.Series(drawn), limit))
        .drop("value")
    )


def add_modifiers(lines: pl.DataFrame, config: dict) -> pl.DataFrame:
    settings = config["modifiers"]
    random = rng(config, "modifiers")
    n = lines.height

    def pick() -> np.ndarray:
        ncci = np.array(settings["ncci"])[(random.random(n) * len(settings["ncci"])).astype(int)]
        other = np.array(settings["other"])[(random.random(n) * len(settings["other"])).astype(int)]
        return np.where(random.random(n) < settings["ncci_share"], ncci, other)

    any_modifier = random.random(n) < settings["any"]
    second = random.random(n) < settings["second"]
    first_code, second_code = pick(), pick()
    pair = np.where(second & (first_code != second_code),
                    np.char.add(np.char.add(first_code, ","), second_code), first_code)
    return lines.with_columns(modifiers=pl.Series(np.where(any_modifier, pair, "").tolist(), dtype=pl.String))


# --- Injections -----------------------------------------------------------------------------------------------------

def choose_injections(lines: pl.DataFrame, config: dict) -> tuple[pl.DataFrame, pl.DataFrame]:
    """Claims for PTP and for MUE injections, with what an added line needs. A claim is in at most one group."""
    claims = lines.group_by("claim_id", maintain_order=True).agg(
        pl.col("rank", "quarter", "claim_type", "bene_id", "provider_id", "dos").first(),
        last_line=pl.col("line_no").max(),
    ).filter(pl.col("quarter").is_in(config["quarters"]))
    draw = rng(config, "choose").random(claims.height)
    ptp, mue = config["injection"]["ptp_claims"], config["injection"]["mue_claims"]
    return claims.filter(draw < ptp), claims.filter((draw >= ptp) & (draw < ptp + mue))


def ptp_injections(claims: pl.DataFrame, read_ptp, used_codes: pl.DataFrame, config: dict) -> pl.DataFrame:
    """Pick a case and a real code pair for each claim. Pairs come from codes that occur in the claims."""
    random = rng(config, "ptp")
    em = pl.col("column2").str.contains(r"^\d{5}$") & pl.col("column2").is_between(pl.lit("99202"), pl.lit("99499"))
    distinct_ok = ~(em | (pl.col("column2") == "77427"))
    result = []
    for (claim_type, quarter), group in claims.sort("rank").group_by(["claim_type", "quarter"], maintain_order=True):
        codes = used_codes.filter(pl.col("claim_type") == claim_type)["hcpcs"].implode()
        table = read_ptp(claim_type, quarter).filter(
            pl.col("indicator") != 9, pl.col("column1").is_in(codes), pl.col("column2").is_in(codes),
            # Close enough to skip edits that ended long ago. The exact check on each date comes below.
            pl.col("effective") <= group["dos"].max(), pl.col("deletion") >= group["dos"].min(),
        ).sort("column1", "column2", "effective")
        case = (random.random(group.height) * len(PTP_CASES)).astype(int)
        draw = random.random(group.height)
        for number, (name, (indicator, modifier1, modifier2, expected)) in enumerate(PTP_CASES.items()):
            rows = table.filter(pl.col("indicator") == indicator)
            if name == "indicator1_59_on_em":
                rows = rows.filter(em)
            elif name == "indicator1_59":
                rows = rows.filter(distinct_ok)
            mine = case == number
            if rows.is_empty() or not mine.any():
                continue
            pairs = rows[(draw[mine] * rows.height).astype(int)]
            result.append(pl.concat([group.filter(mine), pairs], how="horizontal").with_columns(
                case=pl.lit(name), expected=pl.lit(expected),
                modifier1=pl.lit(modifier1), modifier2=pl.lit(modifier2)))
    # An edit can start or end inside a quarter. Those pairs must apply on the date of service.
    return pl.concat(result).filter(pl.col("dos").is_between("effective", "deletion")).sort("rank")


def mue_injections(claims: pl.DataFrame, mue: pl.DataFrame, used_codes: pl.DataFrame, config: dict) -> pl.DataFrame:
    """Pick a case and a code for each claim. MAI 1 codes are too rare to insist on ones that occur in the claims."""
    random = rng(config, "mue")
    used = mue.join(used_codes, on=["claim_type", "hcpcs"], how="semi")
    result = []
    for (claim_type, quarter), group in claims.sort("rank").group_by(["claim_type", "quarter"], maintain_order=True):
        case = (random.random(group.height) * len(MUE_CASES)).astype(int)
        draw = random.random(group.height)
        for number, (name, (mais, smallest, units, expected)) in enumerate(MUE_CASES.items()):
            rows = (mue if mais == [1] else used).filter(
                pl.col("claim_type") == claim_type, pl.col("quarter") == quarter, pl.col("mai").is_in(mais),
                pl.col("value") >= smallest)
            if name == "date_value_zero":
                rows = rows.filter(pl.col("value") == 0)
            rows = rows.sort("hcpcs").select("hcpcs", "value")
            mine = case == number
            if rows.is_empty() or not mine.any():
                continue
            limits = rows[(draw[mine] * rows.height).astype(int)]
            result.append(pl.concat([group.filter(mine), limits], how="horizontal").with_columns(
                case=pl.lit(name), expected=pl.lit(expected),
                units=pl.concat_list(u(pl.col("value")) for u in units)))
    return pl.concat(result).sort("rank")


def without_repeats(injections: pl.DataFrame, columns: list[str], lines: pl.DataFrame) -> pl.DataFrame:
    """Drop an injection whose code is already on the claim: the original line could change the expected outcome."""
    for column in columns:
        injections = injections.join(lines, left_on=["claim_id", column], right_on=["claim_id", "hcpcs"], how="anti",
                                     maintain_order="left")
    return injections


def injected_lines(ptp: pl.DataFrame, mue: pl.DataFrame, config: dict) -> pl.DataFrame:
    shared = ["rank", "quarter", "claim_type", "claim_id", "bene_id", "provider_id", "dos"]
    parts = [
        ptp.select(*shared, line_no=pl.col("last_line") + n, hcpcs=f"column{n}", modifiers=f"modifier{n}",
                   units=pl.lit(1, pl.Int64))
        for n in (1, 2)
    ]
    parts.append(mue.with_columns(n=pl.int_ranges(1, pl.col("units").list.len() + 1, dtype=pl.Int32))
                 .explode("units", "n")
                 .select(*shared, line_no=pl.col("last_line") + pl.col("n"), hcpcs="hcpcs",
                         modifiers=pl.lit(""), units="units"))
    added = pl.concat(parts).sort("rank", "line_no")
    dollars = 10 + np.floor(rng(config, "paid").random(added.height) * 20) * 10  # 10 to 200
    return added.with_columns(paid_amount=pl.Series(dollars))


def manifest(ptp: pl.DataFrame, mue: pl.DataFrame) -> pl.DataFrame:
    """The ground truth: which rule each injection aims at, and what must happen on `line_nos`.

    EDIT: the rule fires on exactly these lines. BYPASS: it matches there but a modifier bypasses it.
    NO_EDIT: the units are within the limit.
    """
    shared = ["rank", "claim_id", "claim_type", "dos"]
    version = [pl.col("claim_type"), pl.col("quarter")]
    first = pl.col("last_line")
    return pl.concat([
        ptp.select(*shared, table_version=pl.format("PTP-{}-{}", *version), case="case",
                   rule_id=pl.format("PTP:{}:{}", "column1", "column2"), expected="expected",
                   line_nos=pl.concat_list(first + 2)),
        mue.select(*shared, table_version=pl.format("MUE-{}-{}", *version), case="case",
                   rule_id=pl.format("MUE:{}", "hcpcs"), expected="expected",
                   line_nos=pl.int_ranges(first + 1, first + 1 + pl.col("units").list.len(), dtype=pl.Int32)),
    ]).sort("rank")


# --- Main -----------------------------------------------------------------------------------------------------------

def build(config: dict, raw: Path, carrier: list[Path], outpatient: list[Path]) -> tuple[pl.DataFrame, pl.DataFrame]:
    """The claim pool and its manifest, both in pool order."""
    years = config["date_offset_years"]
    sources = [(carrier_claims(carrier, years), carrier_lines), (outpatient_claims(outpatient, years), outpatient_lines)]
    sizes = pl.concat([claims.select("CLM_ID", "dos", "lines").collect(engine="streaming") for claims, _ in sources])
    chosen = sample_claims(sizes, config)
    lines = pl.concat([to_lines(claims, chosen) for claims, to_lines in sources]).sort("rank", "line_no")

    mue_table = pl.concat([
        cms_tables.read_mue(raw, claim_type, quarter).with_columns(claim_type=pl.lit(claim_type),
                                                                   quarter=pl.lit(quarter))
        for claim_type in ("PRA", "OPH") for quarter in config["quarters"]
    ])
    lines = add_modifiers(add_units(lines, mue_table, config), config)

    used_codes = lines.select("claim_type", "hcpcs").unique()
    ptp_claims, mue_claims = choose_injections(lines, config)
    ptp = without_repeats(ptp_injections(ptp_claims, lambda c, q: cms_tables.read_ptp(raw, c, q), used_codes, config),
                          ["column1", "column2"], lines)
    mue = without_repeats(mue_injections(mue_claims, mue_table, used_codes, config), ["hcpcs"], lines)
    pool = pl.concat([lines, injected_lines(ptp, mue, config)], how="diagonal").sort("rank", "line_no")
    return pool, manifest(ptp, mue)


def unzip(paths: list[Path], folder: Path) -> list[Path]:
    """polars needs plain files. They are about 2.6 GB, so they live in a temporary folder."""
    files = []
    for path in paths:
        with zipfile.ZipFile(path) as z:
            name = next(n for n in z.namelist() if n.lower().endswith(".csv"))
            target = folder / path.with_suffix(".csv").name
            with z.open(name) as source, target.open("wb") as out:
                shutil.copyfileobj(source, out, 1 << 20)
            files.append(target)
    return files


def main() -> int:
    argparse.ArgumentParser(description=__doc__.split("\n")[0]).parse_args()
    config = yaml.safe_load(CONFIG.read_text())
    carrier = sorted((RAW / "synpuf").glob("*Carrier*.zip"))
    outpatient = sorted((RAW / "synpuf").glob("*outpatient*.zip"))
    if len(carrier) != 2 or len(outpatient) != 1:
        print("SynPUF files are missing. Run tools/download.py first.", file=sys.stderr)
        return 1
    start = time.monotonic()
    PROCESSED.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=PROCESSED) as folder:
        pool, injections = build(config, RAW, unzip(carrier, Path(folder)), unzip(outpatient, Path(folder)))
    pool.write_parquet(PROCESSED / "claims.parquet")
    injections.write_ndjson(PROCESSED / "manifest.jsonl")

    print(pool.group_by("quarter", "claim_type").agg(
        claims=pl.col("claim_id").n_unique(), lines=pl.len()).sort("quarter", "claim_type"))
    print(injections.group_by(pl.col("table_version").str.slice(0, 3).alias("table"), "case", "expected").agg(
        injections=pl.len()).sort("table", "case"))
    print(f"{pool.height:,} lines of {pool['claim_id'].n_unique():,} claims and {injections.height:,} injections "
          f"written to {PROCESSED.relative_to(ROOT)} in {time.monotonic() - start:.0f} s")
    return 0


if __name__ == "__main__":
    pl.Config.set_tbl_rows(-1).set_tbl_hide_dataframe_shape(True).set_tbl_hide_column_data_types(True)
    sys.exit(main())
