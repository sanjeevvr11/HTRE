## Phase 10 — Docs, disclosure, final verification — DONE

### What was built
- A new README: results first, then a quick start that needs no CMS files, then the steps with CMS data.
- `docs/ARCHITECTURE.md` with a diagram, `docs/AI_DISCLOSURE.md`, and `docs/DEMO.md`, a 5-minute demo.
- `htre demo-data`: small made-up tables and claims, to try the reload and the comparison of quarters without CMS files.
- `tools/prepare_data.py`: one command for the download, the tables and the claim files.
- The laptop benchmark, in `docs/BENCHMARK.md`, and A-12 and A-13 in the overview of `docs/ASSUMPTIONS.md`.

### Files added/changed (key ones only)
- `README.md`, `docs/ARCHITECTURE.md`, `docs/AI_DISCLOSURE.md`, `docs/DEMO.md`, `docs/BENCHMARK.md`
- `tools/prepare_data.py`, `engine/src/main/java/htre/cli/DemoDataCommand.java`

### Acceptance checks
- **Fresh clone, without CMS data:** every quick start command ran as written, in about 1 minute.
- **Fresh clone, with CMS data:** every command ran as written, in 2.5 minutes. Two files were downloaded again to test that step. The other 55 were copied from the earlier
  download.
- **Same results:** `claims_1m.tsv` and the engine's output have the same SHA-256 as before, `accuracy.py` finds no mismatch, and `reload-demo` finds 0 wrong lines.
- **Demo:** a scripted browser went through the four page steps on made-up data, without console errors.
- **Tests:** all 306 Java and 99 Python tests pass.

### Decisions & assumptions made (also logged in docs/ASSUMPTIONS.md)
- **The quick start uses made-up data,** because CMS refuses downloads from some networks, and judges may be on one.
- No new domain assumptions.

### Known gaps / risks carried forward
- **The page gets a new design next.** Only the steps in `docs/DEMO.md` describe its layout, so only they have to change.
- The rule editor was never tried with a real Ollama model.
- The laptop ran made-up data only. The accuracy on CMS tables was measured in the cloud.
- The repo is public, while the hackathon rules call for a private one. The AMA license question for the organizers is open.
- The dry run was on Linux. The Windows commands without WSL are not tested.

### Test it locally (copy-paste, from repo root)
```bash
git pull

cd engine

./gradlew build installDist

cd ..

engine/build/install/htre/bin/htre demo-data

engine/build/install/htre/bin/htre reload-demo --in data/demo/claims/claims_demo.tsv --tables data/demo/tables --quarters 2026Q1 --load 2026Q2 --load-after 1
```
On Windows, use WSL, or `.\gradlew.bat` and `engine\build\install\htre\bin\htre.bat`.

### Expected output
- `BUILD SUCCESSFUL` with 306 Java tests
- `0 wrong lines` at the end of the reload demo

### Next phase preview
This was the last phase of the plan. The new page design comes next, in its own piece of work.
