## Phase 8 — Quarter Release Impact Analyzer + edge-case generator — DONE

### What was built
- `htre diff`: every PTP pair and MUE limit that differs between two quarters, as a summary and as JSON.
- A check of these changes against the lists that CMS publishes, entry by entry.
- A replay that checks the same claims with both quarters and shows which lines change, why, and how much was paid for them.
- `tools/edge_cases.py`: claims at the edges of every changed rule, with expected results. They are now part of `tools/accuracy.py`.

### Files added/changed (key ones only)
- `engine/src/main/java/htre/release/`: `QuarterDiff`, `Replay`, `CmsChangeLists`, `BoundaryClaims`, `ReleaseJson`
- `engine/src/main/java/htre/cli/DiffCommand.java`
- `tools/edge_cases.py`, `tools/accuracy.py`
- `docs/RELEASES.md`: the numbers for all quarters

### Acceptance checks
- **CMS lists:** all 12 lists for 2027Q1 have exactly the same entries as our comparison.
- **Reproducible:** two runs give the same report file, byte for byte.
- **Edge cases:** all 276,576 generated claims for the 25,314 rules that changed in 2027Q1 have their expected result, and the oracle agrees with the engine on all of them.
- **Replay on `claims_1m`:** 2027Q1 changes 660 claims. 397 lines are newly flagged, 926 are no longer flagged, and 2,040 get other edits.
- **Tests:** all 297 Java and 96 Python tests pass.

### Decisions & assumptions made (also logged in docs/ASSUMPTIONS.md)
- **A-13** says how two quarters are compared, and that a replay moves the dates of each claim into both quarters.
- **`accuracy.py` uses a sample** of 200 changes of each kind, so that it stays under a minute. `--all-changes` uses every one.

### Known gaps / risks carried forward
- SynPUF claims use old codes, so the replay finds fewer changes than current claims would.
- CMS change lists are only downloaded for 2027Q1.
- From before: the laptop benchmark and a test with a real Ollama model are open, the repo is public, and the AMA license question for the organizers is open.

### Test it locally (copy-paste, from repo root)
```bash
git pull
(cd engine && ./gradlew build installDist)
engine/build/install/htre/bin/htre diff --from 2026Q4 --to 2027Q1 --in data/claims/claims_1m.tsv
.venv/bin/python tools/accuracy.py
```
On Windows, use WSL, or `.\gradlew.bat`, `engine\build\install\htre\bin\htre.bat` and `.venv\Scripts\python`.

### Expected output
- `BUILD SUCCESSFUL` with 297 Java tests
- `PTP pairs: 4,192 added, 9,066 deleted, 19 with another modifier indicator` for PRA, and `same` after every CMS list
- `claims with a changed line: 660`
- `Everything matches.`

### Next phase preview
Phase 9 is the UI. It was approved together with this phase.
