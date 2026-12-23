# Data

Nothing under `data/` is committed except `SOURCES.md`, which lists each file's URL and SHA-256.
Get the files with `python tools/download.py`, and see what is missing with `python tools/download.py --check`.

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
- **Layout:** not checked yet, because the files are not downloaded. See "Still to check" below.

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

Only 41 or 42 codes per table are MAI 1, so natural line-edit hits will be rare. Phase 2 must inject them on purpose.
Many codes have an MUE value of 0, which fires on any unit.

## Quarterly change lists

CMS publishes separate lists of additions, deletions and revisions for 2027Q1, for PTP and MUE. They are tab-delimited `.txt`
files in UTF-8 with the same AMA preamble. In the PTP lists, the modifier indicator header is a quoted field that
spans five lines. The `CCMIChgs` files hold changed modifier indicators. We use these lists in Phase 8 to check the release analyzer.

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

Things Phase 2 must handle in the Outpatient file:

- **Segment 2 rows:** 11,253 rows continue another claim row and have no dates. 10,975 share their `CLM_ID` with a segment 1
  row; 278 do not, so those have no date at all and must be dropped.
- **Provider mismatch:** only 3,320 of those segment 2 rows have the same `PRVDR_NUM` as segment 1. Use segment 1's provider.
- **Bad codes:** 169 values, such as `0851` and `01`, are not five characters. Drop them.
- **Dates before 2008:** 312 claims start in December 2007. With the offset they fall in 2025, which has no loaded table.
- **Payment:** the amount is for the whole claim, not for each line.
- **Repeated codes:** 330,124 claim and code combinations have more than one line. This gives natural cases for MAI 2 and 3 sums.

## Still to check

- PTP file layout and row counts, and what the deletion dates look like (settles A-02).

[ptp]: https://www.cms.gov/medicare/coding-billing/national-correct-coding-initiative-ncci-edits/medicare-ncci-procedure-procedure-ptp-edits
[mue]: https://www.cms.gov/medicare/coding-billing/national-correct-coding-initiative-ncci-edits/medicare-ncci-medically-unlikely-edits-mues
[mue-archive]: https://www.cms.gov/medicare/coding-billing/national-correct-coding-initiative-ncci-edits/medicare-ncci-mue-archive
[synpuf]: https://www.cms.gov/Research-Statistics-Data-and-Systems/Downloadable-Public-Use-Files/SynPUFs/DESample01
