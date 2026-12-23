# Edge cases

Claims with expected edits, worked out by hand from CLAUDE.md section 3 and the tables in `testdata/mini_tables`. They never come from engine output.
`python tools/accuracy.py --edge-cases-only` checks the engine against them.

Each file is a list of cases:

| Field | Meaning |
|---|---|
| `name` | What the case shows. Unique over all files |
| `quarters` | Table versions that are loaded. Default: 2026Q1 and 2026Q2 |
| `type`, `date`, `provider` | Defaults for every line. `type` defaults to PRA and `provider` to P1 |
| `lines` | Claim lines, numbered from 1. `code` is required. `mods` and `units` (default 1), and `date` and `provider`, are optional |
| `edits` | Line number to fired edits, as `<rule id> @<quarter>` |
| `bypassed` | Line number to PTP edits that a modifier switched off, in the same form |
| `no_table` | Lines with `NO_TABLE_VERSION` |
| `groups` | Lines that share an MUE group ID. Listed for every MAI 2 or 3 edit |

A line that appears under neither `edits` nor `no_table` must be `PASS`.
