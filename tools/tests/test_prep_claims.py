import csv
from pathlib import Path

import polars as pl
import pytest

import claims_format
import cms_tables
import gen_claims
import prep_claims

MINI_TABLES = Path(__file__).resolve().parents[2] / "testdata" / "mini_tables"
CONFIG = {
    "seed": 7,
    "quarters": ["2026Q1", "2026Q2"],
    "hot_reload_quarter": "2026Q2",
    "date_offset_years": 18,
    "pool_lines": 1500,
    "date_mix": {"preloaded": 0.7, "hot_reload": 0.2, "no_table": 0.1},
    "units": {"more_than_one": 0.5, "continue": 0.5, "most": 20},
    "modifiers": {"any": 0.3, "second": 0.2, "ncci_share": 0.5, "ncci": ["59", "LT"], "other": ["26", "TC"]},
    "injection": {"ptp_claims": 0.3, "mue_claims": 0.3},
}
CODES = ["X1001", "X1002", "X1003", "X1005", "X2001", "X2002", "X5001", "X5002", "Y0001", "Y0002", "Y0003"]


def write_csv(path, columns, rows):
    with path.open("w", newline="") as f:
        writer = csv.DictWriter(f, columns, restval="")
        writer.writeheader()
        writer.writerows(rows)
    return path


def carrier_row(number, date, codes, **more):
    row = {"CLM_ID": f"8{number:06}", "DESYNPUF_ID": f"B{number}", "CLM_FROM_DT": date}
    for i, code in enumerate(codes, 1):
        row |= {f"HCPCS_CD_{i}": code, f"PRF_PHYSN_NPI_{i}": f"N{number}", f"LINE_NCH_PMT_AMT_{i}": "20.00"}
    return row | more


def outpatient_row(number, date, codes, segment="1", provider="P1", paid="10.00"):
    row = {"CLM_ID": f"5{number:06}", "DESYNPUF_ID": f"B{number}", "CLM_FROM_DT": date, "SEGMENT": segment,
           "PRVDR_NUM": provider, "CLM_PMT_AMT": paid}
    return row | {f"HCPCS_CD_{i}": code for i, code in enumerate(codes, 1)}


CARRIER_COLUMNS = ["CLM_ID", "DESYNPUF_ID", "CLM_FROM_DT"] + [
    f"{name}_{i}" for name in ("PRF_PHYSN_NPI", "LINE_NCH_PMT_AMT", "HCPCS_CD") for i in range(1, 14)]
OUTPATIENT_COLUMNS = ["CLM_ID", "DESYNPUF_ID", "SEGMENT", "CLM_FROM_DT", "PRVDR_NUM", "CLM_PMT_AMT"] + [
    f"HCPCS_CD_{i}" for i in range(1, 46)]


def normalize(claims, to_lines):
    """All lines of all claims, without sampling."""
    ids = claims.select("CLM_ID").collect().with_row_index("rank").with_columns(quarter=pl.lit("2026Q1"))
    return to_lines(claims, ids)


@pytest.fixture(scope="module")
def built(tmp_path_factory):
    folder = tmp_path_factory.mktemp("synpuf")
    dates = ["20080115", "20080229", "20080331", "20080401", "20080630", "20090505"]
    carrier = write_csv(folder / "carrier.csv", CARRIER_COLUMNS, [
        carrier_row(n, dates[n % 6], [CODES[(n + k * 3) % len(CODES)] for k in range(n % 3 + 1)]) for n in range(900)])
    outpatient = write_csv(folder / "outpatient.csv", OUTPATIENT_COLUMNS, [
        outpatient_row(n, dates[n % 6], [CODES[(n * k) % len(CODES)] for k in range(1, 5)]) for n in range(300)])
    return lambda: prep_claims.build(CONFIG, MINI_TABLES, [carrier], [outpatient])


def test_carrier_claims_become_lines(tmp_path):
    path = write_csv(tmp_path / "c.csv", CARRIER_COLUMNS, [
        carrier_row(1, "20080229", ["99213", "", "bad", "G0008"], PRF_PHYSN_NPI_4="")])
    lines = normalize(prep_claims.carrier_claims([path], 18), prep_claims.carrier_lines)
    assert lines.select("claim_type", "line_no", "hcpcs", "provider_id", "dos", "paid_amount").rows() == [
        ("PRA", 1, "99213", "N1", "2026-02-28", 20.0),
        ("PRA", 4, "G0008", prep_claims.UNKNOWN_PROVIDER, "2026-02-28", 20.0),
    ]


def test_outpatient_segments_join_and_payment_is_split_to_the_cent(tmp_path):
    path = write_csv(tmp_path / "o.csv", OUTPATIENT_COLUMNS, [
        outpatient_row(1, "20081231", ["11111", "0851", "22222"]),
        outpatient_row(1, "", ["33333"], segment="2", provider="P2", paid="99.00"),
        outpatient_row(2, "", ["44444"], segment="2"),  # no first segment, so no date
        outpatient_row(3, "20081231", ["55555", "66666", "77777"], paid="-0.01"),
    ])
    lines = normalize(prep_claims.outpatient_claims([path], 18), prep_claims.outpatient_lines)
    assert lines.select("claim_id", "line_no", "hcpcs", "provider_id", "dos", "paid_amount").rows() == [
        ("5000001", 1, "11111", "P1", "2026-12-31", 3.34),
        ("5000001", 3, "22222", "P1", "2026-12-31", 3.33),
        ("5000001", 46, "33333", "P1", "2026-12-31", 3.33),
        ("5000003", 1, "55555", "P1", "2026-12-31", 0.0),
        ("5000003", 2, "66666", "P1", "2026-12-31", 0.0),
        ("5000003", 3, "77777", "P1", "2026-12-31", -0.01),
    ]


def test_the_same_seed_gives_the_same_files(built, tmp_path):
    for run in ("a", "b"):
        pool, manifest = built()
        assert gen_claims.generate(pool, manifest, "claims", 900, tmp_path / run) == []
    for name in ("claims.tsv", "claims.manifest.jsonl"):
        assert (tmp_path / "a" / name).read_bytes() == (tmp_path / "b" / name).read_bytes()


def test_date_groups_get_their_share(built):
    pool, _ = built()
    for part in (pool, pool.head(pool.height // 2)):  # any prefix must have about the same mix
        shares = {quarter: n / part.height for quarter, n in part.group_by("quarter").len().rows()}
        assert shares["2026Q1"] == pytest.approx(0.7, abs=0.06)
        assert shares["2026Q2"] == pytest.approx(0.2, abs=0.06)
        assert shares["2027Q2"] == pytest.approx(0.1, abs=0.06)


def test_background_units_stay_within_the_limit(built):
    pool, manifest = built()
    original = pool.join(manifest, on="claim_id", how="anti").filter(pl.col("quarter") != "2027Q2")
    limits = pl.concat([
        cms_tables.read_mue(MINI_TABLES, t, q).with_columns(claim_type=pl.lit(t), quarter=pl.lit(q))
        for t in ("PRA", "OPH") for q in ("2026Q1", "2026Q2")])
    checked = original.join(limits, on=["claim_type", "quarter", "hcpcs"], how="inner")
    assert checked.height > 0
    assert (checked["units"] <= checked["value"].clip(lower_bound=1)).all()


def test_every_injection_is_real_and_recorded(built):
    pool, manifest = built()
    assert set(manifest["expected"]) == {"EDIT", "BYPASS", "NO_EDIT"}
    assert manifest["claim_id"].is_unique().all()
    assert set(manifest["dos"].str.slice(0, 4)) == {"2026"}, "no injection without a table"

    lines = {(r["claim_id"], r["line_no"]): r for r in pool.iter_rows(named=True)}
    active = {
        (t, q): {(r["column1"], r["column2"]): r for r in cms_tables.read_ptp(MINI_TABLES, t, q).iter_rows(named=True)
                 if r["indicator"] != 9 and r["effective"] <= "2026-06-30" and r["deletion"] >= "2026-01-01"
                 and (q == "2026Q1" or r["deletion"] >= "2026-04-01")}
        for t in ("PRA", "OPH") for q in ("2026Q1", "2026Q2")}
    for record in manifest.iter_rows(named=True):
        table, *codes = record["rule_id"].split(":")
        flagged = [lines[record["claim_id"], n] for n in record["line_nos"]]
        assert all(line["hcpcs"] == codes[-1] for line in flagged)
        if table == "PTP":
            partner = lines[record["claim_id"], record["line_nos"][0] - 1]
            assert partner["hcpcs"] == codes[0]
            row = active[record["claim_type"], record["table_version"][-6:]][codes[0], codes[1]]
            assert row["effective"] <= record["dos"] <= row["deletion"]


def test_an_injected_code_is_never_on_the_claim_already(built):
    pool, manifest = built()
    for record in manifest.iter_rows(named=True):
        codes = record["rule_id"].split(":")[1:]
        on_claim = pool.filter(pl.col("claim_id") == record["claim_id"], pl.col("hcpcs").is_in(codes))
        assert on_claim.height == (2 if record["rule_id"].startswith("PTP") else len(record["line_nos"]))


def test_a_small_file_is_the_start_of_a_large_one_and_a_huge_one_repeats_claims(built, tmp_path):
    pool, manifest = built()
    for name, size in (("small", 100), ("large", 500), ("huge", pool.height * 2 + 1)):
        assert gen_claims.generate(pool, manifest, name, size, tmp_path) == []
    small, large, huge = ((tmp_path / f"{n}.tsv").read_text() for n in ("small", "large", "huge"))
    assert large.startswith(small)
    assert huge.startswith(large)
    assert huge.count("\n") - 1 >= pool.height * 2 + 1
    assert 100 <= small.count("\n") - 1 < 110


def test_problems_are_found():
    good = {"claim_id": "1", "line_no": "1", "bene_id": "B", "provider_id": "P", "claim_type": "PRA",
            "dos": "2026-01-01", "hcpcs": "99213", "modifiers": "59,LT", "units": "1", "paid_amount": "1.00"}

    def check(*changes):
        return claims_format.problems(pl.DataFrame([good | c for c in changes]))

    assert check({}, {"line_no": "2", "modifiers": ""}) == []
    assert "same line number" in check({}, {})[0]
    assert "next to each other" in check({}, {"claim_id": "2"}, {"line_no": "2"})[0]
    assert "more than one" in check({}, {"line_no": "2", "bene_id": "C"})[0]
    assert "does not exist" in check({"dos": "2026-02-30"})[0]
    for bad in ({"units": "0"}, {"hcpcs": "9921"}, {"modifiers": "59,"}, {"claim_type": "DME"}):
        assert len(check(bad)) == 1
