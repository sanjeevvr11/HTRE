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

Only 41 or 42 codes per table are MAI 1, so natural line-edit hits will be rare. Phase 2 must inject them on purpose.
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

Things Phase 2 must handle in the Outpatient file:

- **Segment 2 rows:** 11,253 rows continue another claim row and have no dates. 10,975 share their `CLM_ID` with a segment 1
  row; 278 do not, so those have no date at all and must be dropped.
- **Provider mismatch:** only 3,320 of those segment 2 rows have the same `PRVDR_NUM` as segment 1. Use segment 1's provider.
- **Bad codes:** 169 values, such as `0851` and `01`, are not five characters. Drop them.
- **Dates before 2008:** 312 claims start in December 2007. With the offset they fall in 2025, which has no loaded table.
- **Payment:** the amount is for the whole claim, not for each line.
- **Repeated codes:** 330,124 claim and code combinations have more than one line. This gives natural cases for MAI 2 and 3 sums.

[ptp]: https://www.cms.gov/medicare/coding-billing/national-correct-coding-initiative-ncci-edits/medicare-ncci-procedure-procedure-ptp-edits
[mue]: https://www.cms.gov/medicare/coding-billing/national-correct-coding-initiative-ncci-edits/medicare-ncci-medically-unlikely-edits-mues
[mue-archive]: https://www.cms.gov/medicare/coding-billing/national-correct-coding-initiative-ncci-edits/medicare-ncci-mue-archive
[synpuf]: https://www.cms.gov/Research-Statistics-Data-and-Systems/Downloadable-Public-Use-Files/SynPUFs/DESample01
