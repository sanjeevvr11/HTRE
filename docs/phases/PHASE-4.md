## Phase 4 — Independent oracle + expected-edit set + metrics — DONE

### What was built
- `tools/oracle.py`: a slow, simple second implementation of the rules in Python, written without seeing the Java code.
- 75 hand-written edge cases with their expected edits, bypasses and MUE groups.
- `tools/metrics.py`: precision, recall and F1 per edit type, plus a list of every mismatch.
- `tools/accuracy.py`: one command that checks the engine against all three sources.

### Files added/changed (key ones only)
- `tools/oracle.py`, `tools/metrics.py`, `tools/accuracy.py`, and their tests in `tools/tests/`
- `testdata/edge_cases/`: `ptp.yaml`, `mue.yaml`, `versions.yaml`
- `docs/ACCURACY.md`

### Acceptance checks
- **Engine against edge cases:** 100% on all 75.
- **Engine against the oracle on `claims_small`:** 1,926 fired edits and 161 bypasses, no mismatch.
- **Beyond the plan:** the same on all of `claims_1m`, with 215,129 fired edits and no mismatch.
- **No mismatch to explain.** The comparison itself was tested by switching two rules off in the engine, which it caught.

### Decisions & assumptions made
- **The oracle was written in a separate AI session** that did not open `engine/`, because the engine's author could repeat its own mistakes.
- **No new domain assumptions.**
- **Four code pairs were added to the synthetic hospital tables,** so that A-08 and A-11 have edge cases.

### Known gaps / risks carried forward
- **100% is agreement with our written rules, not proof that they match CMS.** The engine, the oracle and the edge cases share `docs/ASSUMPTIONS.md`.
- **MAI 1 is thinly covered in `claims_small`** (12 edits), because CMS has only 41 or 42 such codes. `claims_1m` has 1,515.
- From before: the repo is still public, and the AMA license question for the organizers is open.

### Test it locally (copy-paste, from repo root)
```bash
git pull
(cd engine && ./gradlew build installDist)
.venv/bin/python -m pytest tools/tests
.venv/bin/python tools/accuracy.py
```
The last command needs the tables and claim files from Phases 1 and 2. Without them, add `--edge-cases-only`. On Windows, use WSL, or
`.\gradlew.bat` and `.venv\Scripts\python`.

### Expected output
- `BUILD SUCCESSFUL` with 190 Java tests, then `84 passed` from pytest
- Four sections, each with `0 mismatches` or no wrong cases, ending with `Everything matches.` (about 20 s)

### Next phase preview
Phase 5 measures and tunes the speed. It was approved together with this phase.
