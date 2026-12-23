## Phase 3 — Core engine — DONE

### What was built
- PTP check with modifier indicators 0, 1 and 9, effective and deletion dates, and every modifier rule in `docs/ASSUMPTIONS.md` (A-02 to A-04, A-07, A-08).
- MUE check per line (MAI 1) and per date of service (MAI 2 and 3), where all lines of the code share one group ID.
- `NO_TABLE_VERSION` for lines whose quarter is not loaded.
- `htre run`, which checks a claim file on several threads and writes one JSON result per line, in input order.
- An optional trace that shows which rules fired, were bypassed and by which modifier, or stayed within the limit.

### Files added/changed (key ones only)
- `engine/src/main/java/htre/engine/`: `ClaimProcessor`, `PtpChecker`, `MueChecker`, `ModifierRules`
- `engine/src/main/java/htre/stream/`: `ClaimReader`, `Pipeline`, `ResultWriter`, `RunCounts`
- `engine/src/main/java/htre/cli/RunCommand.java`, `engine/src/main/java/htre/config/`
- `engine/src/test/java/htre/engine/ClaimProcessorTest.java`

### Acceptance checks
- **Unit tests:** all 190 Java tests and 18 Python tests pass. They cover every rule in CLAUDE.md section 3.
- **`claims_small` runs end to end:** 10,000 lines in, 10,000 out.
- **Every edit has a rule ID and a table version,** checked on all 196,654 edits of `claims_1m`.
- **Extra check with injected claims:** with all five quarters loaded, all 28,447 injections in `claims_1m` have the expected outcome. This was a one-off
  script. Its answers come from the same reading of the rules, so it does not replace the oracle.
- **Extra check on versions:** loading 2027Q1 as well changed only lines that had `NO_TABLE_VERSION` before.
- **Threads:** 1 and 4 threads give identical output.

### Decisions & assumptions made (also logged in docs/ASSUMPTIONS.md)
- **A-10 added:** if the column 1 code is on several lines, one without a bypass is enough to fire the edit.
- **A-11 added:** PTP and MUE are independent, so a line with a PTP edit still counts its units for the MUE.
- **A malformed claim line stops the run** with its line number. Skipping it would hide a dropped line.

### Known gaps / risks carried forward
- **No precision or recall yet.** That needs the independent oracle (Phase 4).
- **Natural edits are common, not rare:** 16.5% of the lines have one. Most edits therefore have no known answer until the oracle exists.
- **Speed is not a benchmark yet:** `claims_1m` took about 2 s to read, check and write, after 1.4 s to load tables, in our 4-core container. Phase 5 measures it properly on
  your laptop.
- From before: the repo is still public, and the AMA license question for the organizers is open.

### Test it locally (copy-paste, from repo root)
```bash
git pull
(cd engine && ./gradlew build installDist)
engine/build/install/htre/bin/htre run --in data/claims/claims_small.tsv --out data/claims/results_small.jsonl --trace
engine/build/install/htre/bin/htre run --in data/claims/claims_1m.tsv --out data/claims/results_1m.jsonl
```
This needs the claim files from Phase 2 and the snapshots from Phase 1. After a fresh clone, run `htre tables build` first. On Windows, use WSL, or
`.\gradlew.bat` and `engine\build\install\htre\bin\htre.bat`.

### Expected output
- `BUILD SUCCESSFUL` with 190 Java tests passed
- For `claims_small`: `lines  in 10,000, out 10,000`, then `PASS 7,343, EDIT 1,592, NO_TABLE_VERSION 1,065`
- For `claims_1m`: `lines  in 1,000,002, out 1,000,002`, then `PASS 735,577, EDIT 165,087, NO_TABLE_VERSION 99,338`, and a time of a few seconds

### Next phase preview
Phase 4 writes the independent oracle, at least 40 hand-written cases and the precision and recall report. Phase 5 is the benchmark. Not started.
