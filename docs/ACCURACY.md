# Accuracy

Measured on 2026-12-23 with `tools/accuracy.py` and `tools/metrics.py`. A fired edit counts as right only if claim, line, rule ID and table version
all match.

## Where the expected edits come from

| Source | How it was made | Size |
|---|---|---|
| Hand-written edge cases | Worked out by hand from CLAUDE.md section 3 and the synthetic tables. See `testdata/edge_cases/` | 75 cases, 158 lines |
| Generated edge cases | `tools/edge_cases.py` builds claims at the edges of every rule that changed in 2027Q1, and works out the results itself | 276,576 cases for 25,314 changed rules |
| Injected claims | Known pairs and unit counts put into SynPUF claims (`docs/DATA.md`) | 28,447 in `claims_1m` |
| Oracle | `tools/oracle.py`, a second implementation in Python with its own table reader | Any claim file |

**How the oracle stayed independent:** it was written in a separate AI session that got only the rules, the assumptions and the claim format. That session did
not open the Java code. It noted its own reading of each unclear rule before the first comparison.

## Engine against the oracle

`claims_1m` with all five quarters loaded, 1,000,002 lines:

| | Expected | Right | Wrong | Missed | Precision | Recall | F1 |
|---|---:|---:|---:|---:|---:|---:|---:|
| All fired edits | 215,129 | 215,129 | 0 | 0 | 100.00% | 100.00% | 100.00% |
| PTP | 90,174 | 90,174 | 0 | 0 | 100.00% | 100.00% | 100.00% |
| MUE, MAI 1 | 1,515 | 1,515 | 0 | 0 | 100.00% | 100.00% | 100.00% |
| MUE, MAI 2/3 | 123,440 | 123,440 | 0 | 0 | 100.00% | 100.00% | 100.00% |
| PTP bypassed | 17,427 | 17,427 | 0 | 0 | 100.00% | 100.00% | 100.00% |
| NO_TABLE_VERSION | 19,030 | 19,030 | 0 | 0 | 100.00% | 100.00% | 100.00% |

`claims_small` with the four preloaded quarters also has no mismatch: 1,926 fired edits (872 PTP, 12 MAI 1, 1,042 MAI 2/3), 161 bypasses and 1,065 lines without
a table. The lines that share each MUE group are the same too.

All 276,576 generated edge cases have their expected outcome: 85,334 edits, 40,106 bypasses and 151,136 without an edit. The oracle agrees with the engine on these claims too.
The engine and the oracle both match all 75 edge cases, and every injected case has its expected outcome.

## What 100% does and does not mean

- **It means** two separate implementations and the hand-worked cases agree on how to apply our written rules.
- **It does not prove that our reading of the CMS rules is right.** All three sources use the same `docs/ASSUMPTIONS.md`. If an assumption there is wrong, they are all wrong
  together. A-01, A-05, A-10 and A-11 are the ones that CMS does not settle, or where we simplify.
- **The comparison can fail.** With the A-07 and A-08 modifier rules switched off in the engine only, PTP recall on `claims_small` (five quarters) drops to
  96.60% and bypass precision to 84.39%, with every case listed.

## Run it again

```bash
(cd engine && ./gradlew installDist)
.venv/bin/python tools/accuracy.py --edge-cases-only   # no CMS data needed
.venv/bin/python tools/accuracy.py                     # adds injections, the oracle on claims_small and a sample of the 2027Q1 changes
.venv/bin/python tools/accuracy.py --all-changes       # every 2027Q1 change, about a minute
```

For `claims_1m` with all five quarters:

```bash
Q=2026Q1,2026Q2,2026Q3,2026Q4,2027Q1
.venv/bin/python tools/oracle.py --in data/claims/claims_1m.tsv --out data/claims/oracle_1m.jsonl --quarters $Q
engine/build/install/htre/bin/htre run --in data/claims/claims_1m.tsv --out data/claims/engine_1m.jsonl --quarters $Q --trace
.venv/bin/python tools/metrics.py --expected data/claims/oracle_1m.jsonl --actual data/claims/engine_1m.jsonl
```
