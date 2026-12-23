## Phase 6 — Hot reload + temporal correctness demo — DONE

### What was built
- `HotReloader`: a background thread loads a quarter's four tables, then one atomic step puts all of them into use. Claims never wait for it.
- `RegistryHolder`: the tables in use. Each claim reads it once, so a claim is checked with one set of versions.
- `htre reload-demo`: streams claims at a steady rate, loads the newest quarter in the middle, and then proves the results.
- Line counts per table version.

### Files added/changed (key ones only)
- `engine/src/main/java/htre/reload/HotReloader.java`, `engine/src/main/java/htre/store/RegistryHolder.java`
- `engine/src/main/java/htre/cli/ReloadDemoCommand.java`
- `engine/src/main/java/htre/stream/`: `RunListener`, `RunCounts`, `Pipeline`
- `engine/src/test/java/htre/reload/HotReloaderTest.java`

### Acceptance checks
The demo compares every streamed line with two separate runs, one on the old tables only and one on all tables. On `claims_1m`:
- **In equals out:** 1,000,002 lines and 414,143 claims.
- **Old quarters do not change:** 919,694 lines outside 2027Q1 are the same in all three.
- **The new quarter switches only at the swap:** 27,037 lines of 2027Q1 got `NO_TABLE_VERSION` before it, and 53,271 got real results after it. No line was wrong.
- **No pause:** loading took 0.37 s, and the stream stayed at 100,000 lines per second.
- **Concurrency test:** Q1 is replaced over and over during a run while Q2 joins half way. Nothing is lost, and every line keeps its right version.
- **Tests:** all 209 Java tests pass. `claims_1m` still gives the same SHA-256 as in Phase 5, at the same speed.

### Decisions & assumptions made
- **The trigger is a call to the reloader,** which the demo makes on a timer. The API for the UI button comes in Phase 9. We do not watch a folder, because
  a half-copied quarter could then be picked up.
- **A failed load keeps the old tables** and logs why.
- **A quarter can be loaded again** to replace it, for example after a CMS correction.

### Known gaps / risks carried forward
- The number of lines before and after the swap changes from run to run, because it depends on timing.
- Five quarters need about 666 MB of memory for the tables.
- From before: the laptop benchmark is not measured yet, the repo is public, and the AMA license question for the organizers is open.

### Test it locally (copy-paste, from repo root)
```bash
git pull
(cd engine && ./gradlew build installDist)
engine/build/install/htre/bin/htre reload-demo --in data/claims/claims_1m.tsv
```
This needs the tables and claim files from Phases 1 and 2. On Windows, use WSL, or `.\gradlew.bat` and `engine\build\install\htre\bin\htre.bat`.

### Expected output
- `BUILD SUCCESSFUL` with 209 Java tests
- One row per second for about 10 s, with `>> loading 2027Q1` and `>> loaded 2027Q1` after 3 s
- `lines  in 1,000,002, out 1,000,002`, and at the end `919,694 lines outside 2027Q1` and `0 wrong lines`

### Next phase preview
Phase 7 is the rule editor backend. It was approved together with this phase.
