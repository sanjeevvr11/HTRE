# What each quarter changes

Measured on 2026-12-23 with `htre diff`. How quarters are compared is in [A-13](ASSUMPTIONS.md).

## Changed rules

| | PTP added | PTP deleted | Columns swapped | Indicator changed | MUE added | MUE deleted | MUE value changed | MAI changed |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| PRA 2026Q2 | 3,763 | 4,863 | 0 | 6 | 120 | 85 | 6 | 1 |
| PRA 2026Q3 | 2,199 | 708 | 0 | 2 | 74 | 7 | 1 | 0 |
| PRA 2026Q4 | 4,249 | 14 | 3 | 5 | 51 | 1 | 31 | 0 |
| PRA 2027Q1 | 4,192 | 9,066 | 35 | 19 | 143 | 80 | 9 | 10 |
| OPH 2026Q2 | 3,709 | 2,999 | 0 | 6 | 120 | 85 | 6 | 1 |
| OPH 2026Q3 | 2,177 | 704 | 0 | 2 | 74 | 7 | 2 | 0 |
| OPH 2026Q4 | 4,146 | 14 | 3 | 5 | 51 | 1 | 32 | 0 |
| OPH 2027Q1 | 3,034 | 8,500 | 35 | 19 | 143 | 80 | 9 | 10 |

"Columns swapped" counts pairs that changed direction, so the other line is flagged now. They are included in added and deleted.

**Check against CMS:** CMS publishes lists of all changes for 2027Q1. All 12 lists, six per claim type, have exactly the same entries as ours. We have no lists for the
other quarters.

## What this does to claims

All 414,143 claims of `claims_1m` (1,000,002 lines), checked with the older and the newer tables:

| New quarter | Claims changed | Lines newly flagged | Lines no longer flagged | Lines with other edits |
|---|---:|---:|---:|---:|
| 2026Q2 | 16 | 0 | 16 ($836.00 paid) | 0 |
| 2026Q3 | 0 | 0 | 0 | 0 |
| 2026Q4 | 0 | 0 | 0 | 0 |
| 2027Q1 | 660 | 397 ($10,808.48 paid) | 926 ($32,516.13 paid) | 2,040 ($26,251.92 paid) |

- **In 2027Q1,** code 92507 loses its edits with 97110, 97530, 97112 and others, and 94760 changes sides with the office and emergency visit codes. These explain most changed lines.
- **The numbers are low** because SynPUF claims use codes from 2008 to 2010, while many changes are about new codes. Current claims would show more.

## Claims at the edges

`tools/edge_cases.py` builds small claims around each changed rule, on the last day of the older quarter and the first day of the newer one:

- **PTP:** no modifier, 59 on column 2, 25 on column 1, LT on both codes, a modifier that is not NCCI-associated, and the two codes in different quarters.
- **MUE:** units one below, at and one above the old and the new limit, and two lines that together are one over.

It works out the expected results from the rules, without the engine or the oracle. The results are in [ACCURACY.md](ACCURACY.md).

## Run it again

```bash
engine/build/install/htre/bin/htre diff --from 2026Q4 --to 2027Q1 --in data/claims/claims_1m.tsv --out data/claims/diff.json
.venv/bin/python tools/edge_cases.py --from 2026Q4 --to 2027Q1 --out data/claims/edges.tsv
.venv/bin/python tools/accuracy.py --all-changes
```
