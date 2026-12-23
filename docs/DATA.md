# Data

Nothing under `data/` is committed except `SOURCES.md`, which lists each file's URL and SHA-256.
Prepare everything with `python tools/prepare_data.py`, get only the files with `python tools/download.py`, and see what is missing with `python tools/download.py --check`.

## Quarters and date offset

- **Quarters:** 2026Q1, 2026Q2, 2026Q3, 2026Q4 and 2027Q1, for both PRA (practitioner) and OPH (outpatient hospital).
- **Hot-reload quarter:** 2027Q1, the newest one CMS has published. The other four are preloaded.
- **Date offset:** +18 years, so 2008 becomes 2026, 2009 becomes 2027 and 2010 becomes 2028.

This maps all of 2008 onto the four preloaded quarters. 2009Q1 maps onto the hot-reload quarter. Later dates have no loaded
table, so they give `NO_TABLE_VERSION`. Sample 1 has about 3.16 million Carrier lines and 1.35 million Outpatient lines
from 2008, which is more than the 1 million lines the benchmark needs.

February 29, 2008 has no match in 2026, so those claims (3,943 in Carrier) move to February 28.

## NCCI PTP files

- **Where:** the [PTP edits page][ptp] links 2026Q4 and 2027Q1. The 2026Q1 to Q3 files are no longer linked, but CMS still
  served them at the same address pattern on 2026-12-23.
- **License:** CMS asks you to accept the AMA CPT license first. `download.py` skips these files unless you pass
  `--accept-ama-license`.
- **Shape:** each quarter and claim type is four zips, `f1` to `f4`, split by code range. CMS lists about 2.6 million practitioner
  rows and 1.9 million hospital rows per quarter. Deleted edits stay in the file with a deletion date.
- **Contents:** each zip has the same table as `.txt` and `.xlsx`. We read the text file. Its extension is `.TXT` in some zips.

| Property | Value |
|---|---|
| Encoding | ASCII-compatible; read as Latin-1 |
| Delimiter | Tab, 7 columns, rows end with `\r\n` |
| Header | 6 lines: copyright, title, then a column header spread over 4 lines |
| Columns | Column 1, Column 2, prior to 1996 (`*` or empty), effective date, deletion date, modifier indicator, rationale |
| Dates | `YYYYMMDD`. `*` in the deletion date means none |
| Modifier indicator | `0`, `1` or `9` |

Row counts match the numbers on the CMS page for 2026Q4 and 2027Q1. "Active" means active on the first day of the quarter.

| Table | Rows | Active | Pairs with more than one row |
|---|---:|---:|---:|
| PRA 2026Q1 | 2,627,419 | 1,728,194 | 305,327 |
| PRA 2026Q2 | 2,631,188 | 1,727,094 | 305,333 |
| PRA 2026Q3 | 2,633,389 | 1,728,585 | 305,335 |
| PRA 2026Q4 | 2,637,645 | 1,732,820 | 305,342 |
| PRA 2027Q1 | 2,641,856 | 1,727,946 | 305,360 |
| OPH 2026Q1 | 1,858,835 | 1,400,384 | 79,021 |
| OPH 2026Q2 | 1,862,550 | 1,401,094 | 79,027 |
| OPH 2026Q3 | 1,864,729 | 1,402,567 | 79,029 |
| OPH 2026Q4 | 1,868,882 | 1,406,699 | 79,036 |
| OPH 2027Q1 | 1,871,935 | 1,401,233 | 79,054 |

What this means for the parser and lookup:

- **A pair can have several rows** for different periods, so a pair is not a unique key. Even pair plus effective date repeats:
  261 times in PRA 2027Q1 and 5,992 times in OPH 2027Q1.
- **Periods never overlap** once indicator 9 rows are removed, so at most one row applies on any date.
- **Deletion dates are the last active day** (A-02).
- **Edits start and end only at quarter edges** in these files. Within one quarter, the set of active edits is constant, so a snapshot
  keeps only the rows active in its quarter, about 1.7 million for PRA instead of 2.6 million.

## NCCI MUE files

- **Where:** the [MUE page][mue] for 2027Q1 and the [MUE archive][mue-archive] for 2026.
- **Contents:** each zip has the same table as `.csv` and `.xlsx`. We read the `.csv`.

| Property | Value |
|---|---|
| Encoding | Latin-1 (the ® sign is byte `0xAE`, so UTF-8 decoding fails) |
| Delimiter | Comma, with double-quoted fields |
| Preamble | A quoted AMA copyright notice over several lines, then the header row |
| Header | `HCPCS/CPT Code`, `<Practitioner or Outpatient Hospital> Services MUE Values`, `MUE Adjudication Indicator`, `MUE Rationale` |
| Line breaks | The header and preamble contain bare `\n` inside quotes, while rows end with `\r\n`. Use a real CSV parser |
| MAI values | `1 Line Edit`, `2 Date of Service Edit: Policy`, `3 Date of Service Edit: Clinical` |
| Dates | None in the rows. The quarter is in the file name, such as `Eff_01-01-2026` |

Row counts. "Changed" compares each quarter with the one before it.

| Table | Rows | MAI 1 / 2 / 3 | MUE value 0 | Added | Deleted | Value changed | MAI changed |
|---|---:|---|---:|---:|---:|---:|---:|
| PRA 2026Q1 | 15,060 | 41 / 5,355 / 9,664 | 2,674 | | | | |
| PRA 2026Q2 | 15,095 | 41 / 5,417 / 9,637 | 2,642 | 120 | 85 | 6 | 1 |
| PRA 2026Q3 | 15,162 | 41 / 5,476 / 9,645 | 2,639 | 74 | 7 | 1 | 0 |
| PRA 2026Q4 | 15,212 | 41 / 5,493 / 9,678 | 2,639 | 51 | 1 | 31 | 0 |
| PRA 2027Q1 | 15,275 | 41 / 5,533 / 9,701 | 2,638 | 143 | 80 | 9 | 10 |
| OPH 2026Q1 | 15,010 | 42 / 6,013 / 8,955 | 1,430 | | | | |
| OPH 2026Q2 | 15,045 | 42 / 6,075 / 8,928 | 1,392 | 120 | 85 | 6 | 1 |
| OPH 2026Q3 | 15,112 | 42 / 6,131 / 8,939 | 1,392 | 74 | 7 | 2 | 0 |
| OPH 2026Q4 | 15,162 | 42 / 6,148 / 8,972 | 1,392 | 51 | 1 | 32 | 0 |
| OPH 2027Q1 | 15,225 | 42 / 6,188 / 8,995 | 1,391 | 143 | 80 | 9 | 10 |

Only 41 or 42 codes per table are MAI 1, so natural line-edit hits will be rare. Phase 2 injects them on purpose.
Many codes have an MUE value of 0, which fires on any unit.

## Table snapshots

`htre tables build` turns the raw PTP and MUE files into one binary file per version in `data/tables/`, such as
`PTP-PRA-2026Q1.bin`. The engine reads only these. The byte layout is described in
`engine/src/main/java/htre/tables/Snapshots.java`, and each file ends with a checksum.

- **Rows left out:** PTP rows with modifier indicator 9 (A-03), and rows whose dates miss the quarter (A-09). The build prints
  how many of each. "Kept" equals the "Active" column in the PTP table above for all ten tables.
- **Dates stay on every row,** so the lookup still checks the effective and deletion date.
- **Bad input stops the build.** A malformed row, a missing `f1` to `f4` part, a code listed twice in an MUE file, two PTP rows
  active for one pair on the same day, or a CMS file in the wrong quarter's folder is an error, never skipped.
- **Check on 2026-12-23:** a separate Python script read the raw files and the snapshots of all 20 tables and compared every row and
  column. There were no differences.

All 20 snapshots take about 286 MB on disk and 666 MB in memory.

## Quarterly change lists

CMS publishes separate lists of additions, deletions and revisions for 2027Q1, for PTP and MUE. They are tab-delimited `.txt`
files in UTF-8 with the same AMA preamble. In the PTP lists, the modifier indicator header is a quoted field that
spans five lines. The `CCMIChgs` files hold changed modifier indicators. We use these lists in Phase 8 to check the release analyzer.

The PTP lists agree exactly with our comparison of the 2026Q4 and 2027Q1 tables:

| | Added | Deleted | Indicator changed |
|---|---:|---:|---:|
| PRA | 4,192 | 9,066 | 19 |
| OPH | 3,034 | 8,500 | 19 |

The MUE lists agree with our comparison of the tables: 143 additions, 80 deletions and 19 revisions (9 values and 10 MAIs).

## DE-SynPUF Sample 1

Synthetic Medicare claims for 2008 to 2010, from the [Sample 1 page][synpuf]. Each zip has one comma-delimited `.csv` with a
header row. Dates are `YYYYMMDD`.

| | Carrier 1A | Carrier 1B | Outpatient |
|---|---:|---:|---:|
| Claims | 2,370,667 | 2,370,668 | 779,815 |
| Lines with a HCPCS code | 4,423,377 | 4,422,549 | 3,774,339 |
| Lines per claim, at most | 13 | 13 | 45 |
| Claims spanning more than one day | 124,118 | 124,522 | 94,402 |
| Lines whose code is in the 2027Q1 MUE table | 85.1% | 85.2% | 91.9% |

**Carrier columns we use:** `DESYNPUF_ID`, `CLM_ID`, `CLM_FROM_DT`, `PRF_PHYSN_NPI_1..13`, `HCPCS_CD_1..13`,
`LINE_NCH_PMT_AMT_1..13`. Each line has its own NPI.

**Outpatient columns we use:** `DESYNPUF_ID`, `CLM_ID`, `SEGMENT`, `CLM_FROM_DT`, `PRVDR_NUM`, `CLM_PMT_AMT`, `HCPCS_CD_1..45`.

Things to know about the Outpatient file:

- **Segment 2 rows:** 11,253 rows continue another claim row and have no dates. 10,975 share their `CLM_ID` with a segment 1
  row; 278 do not, so those have no date at all and are dropped.
- **Provider mismatch:** only 3,320 of those segment 2 rows have the same `PRVDR_NUM` as segment 1. Use segment 1's provider.
- **Bad codes:** 169 values, such as `0851` and `01`, are not five characters. They are dropped.
- **Dates before 2008:** 312 claims start in December 2007. With the offset they fall in 2025, which has no loaded table.
- **Payment:** the amount is for the whole claim, not for each line.
- **Repeated codes:** 330,124 claim and code combinations have more than one line. This gives natural cases for MAI 2 and 3 sums.

## Claim files

`tools/prep_claims.py` turns SynPUF into a pool of about 1.58 million claim lines. `tools/gen_claims.py` writes the engine's input
from it: `claims_small` (10,000 lines) and `claims_1m` (1,000,002 lines), each with a manifest. Every number below is a setting in
`config/dataprep.yaml`. The same seed gives byte-identical files, checked by running both scripts twice and comparing SHA-256.

**Format:** tab-separated with a header row, one row per claim line, the lines of a claim next to each other. Columns are those of CLAUDE.md
section 3.1. Modifiers are joined with commas. `gen_claims.py` reads each file back and checks it against this schema.

### From SynPUF to lines

| Field | PRA (Carrier) | OPH (Outpatient) |
|---|---|---|
| `claim_id`, `bene_id` | `CLM_ID`, `DESYNPUF_ID` | Same |
| `line_no` | Position in the claim, 1 to 13. Empty positions leave gaps | Position 1 to 45, plus 45 for segment 2 |
| `provider_id` | The line's NPI, or `UNKNOWN` where it is empty (0.2% of lines) | `PRVDR_NUM` of segment 1 |
| `dos` | `CLM_FROM_DT` + 18 years | Same |
| `paid_amount` | The line's payment | The claim payment split evenly, to the cent |

Lines without a valid five-character code are dropped, and so are segment 2 rows without a segment 1.

### Which claims are taken

Whole claims are picked at random until each date group has its share of 1.5 million lines. Injections then add about 78,000 lines.

| Mapped date | Share | Result |
|---|---:|---|
| 2026Q1 to 2026Q4 | 90% | Checked against the preloaded tables |
| 2027Q1 | 8% | `NO_TABLE_VERSION` until the hot reload |
| Any other date | 2% | Always `NO_TABLE_VERSION` |

The pool is shuffled, so every prefix has about this mix, and `claims_small` is the start of `claims_1m`. About 71% of the lines are PRA and
29% are OPH, as in SynPUF. A file larger than the pool repeats it with new claim IDs (`-2`, `-3`).

### Synthetic fields

- **Units:** 1, or more on 30% of the lines whose code allows it. Then 2, with a 50% chance of each further unit, up to 20. Background units never
  exceed the code's MUE value, unless that value is 0. So a single line goes over its limit only by injection or a value of 0. Repeated
  codes in SynPUF can still add up to more than the limit.
- **Modifiers:** on 12% of the original lines. Half are NCCI-associated and half are not (26, TC, 76, GC, QW, KX). One in ten of these lines has two.
  They are random, so they do not have to make clinical sense.

### Injected edits

About 4% of the claims in the five quarters get a real PTP pair and 3% get an MUE case, added as new lines with the claim's first provider. PTP pairs are
drawn from edits active on that date whose two codes both occur in the claims. A claim gets at most one injection, and never a code that it already had,
so the expected outcome is certain. Injected lines are paid a random $10 to $200.

| PTP case | Expected | | MUE case | Expected |
|---|---|---|---|---|
| Indicator 0, no modifier | Edit | | MAI 1, units at the value | No edit |
| Indicator 0, with 59 | Edit | | MAI 1, one over | Edit |
| Indicator 1, no modifier | Edit | | MAI 1, two lines at the value | No edit |
| Indicator 1, with 26 | Edit | | MAI 2/3, units at the value | No edit |
| Indicator 1, LT on both codes (A-07) | Edit | | MAI 2/3, one over | Edit |
| Indicator 1, LT and RT | Bypass | | MAI 2/3, two lines adding up to the value | No edit |
| Indicator 1, 91 on column 1 | Bypass | | MAI 2/3, two lines adding up to one over | Edit, both lines |
| Indicator 1, 91 on column 2 | Bypass | | MAI 2/3, value 0 | Edit |
| Indicator 1, 59 on column 2 | Bypass | | | |
| Indicator 1, 59 on an E&M code (A-08) | Edit | | | |

Each case has about 2,400 to 2,600 injections in the pool. A manifest record looks like this:

```json
{"claim_id":"…","claim_type":"PRA","dos":"2026-09-04","table_version":"PTP-PRA-2026Q3","case":"indicator1_no_modifier","rule_id":"PTP:17270:12015","expected":"EDIT","line_nos":[4]}
```

**Natural edits are common.** With the four 2026 quarters loaded, 165,087 lines of `claims_1m` (16.5%) have at least one edit. Of the 196,654 edits, about
16,100 were injected. The rest come from SynPUF itself: its random codes often form real PTP pairs, it repeats codes within a claim, and some of its codes have an
MUE value of 0 today.

The manifest covers only the injected rule on those lines. A claim can have other, natural edits too. If the quarter is not loaded, the right result
is `NO_TABLE_VERSION`. The outcomes assume the default `ptp` settings in `config/engine.yaml`.

[ptp]: https://www.cms.gov/medicare/coding-billing/national-correct-coding-initiative-ncci-edits/medicare-ncci-procedure-procedure-ptp-edits
[mue]: https://www.cms.gov/medicare/coding-billing/national-correct-coding-initiative-ncci-edits/medicare-ncci-medically-unlikely-edits-mues
[mue-archive]: https://www.cms.gov/medicare/coding-billing/national-correct-coding-initiative-ncci-edits/medicare-ncci-mue-archive
[synpuf]: https://www.cms.gov/Research-Statistics-Data-and-Systems/Downloadable-Public-Use-Files/SynPUFs/DESample01
