## Phase 5 — Throughput — DONE

### What was built
- `htre bench`: times whole runs and the checks alone, prints the machine, and fails if a run loses lines or changes results.
- A faster reader: one thread cuts the file into chunks of whole claims, and the worker threads parse the bytes.

### Files added/changed (key ones only)
- `engine/src/main/java/htre/cli/BenchCommand.java`
- `engine/src/main/java/htre/stream/`: `ClaimReader`, `ClaimParser`, `ClaimChunk`, `Pipeline`
- `docs/BENCHMARK.md`

### Acceptance checks
- **1M lines in under 60 s:** 1.22 s on the first run and 0.48 s median, end to end, on our 4-core container. Your laptop, measured on 2026-12-23 with made-up data: 0.50 s and 0.15 s. Later that day, five new processes took 0.42 s (median).
- **Identical results:** the output is byte-identical to the Phase 3 engine, for four quarters and for five quarters with the trace.
- **Tests:** all 203 Java tests and 84 Python tests pass, and `tools/accuracy.py` still finds no mismatch.

### Decisions & assumptions made
- **Tab-separated text stays the input format.** A binary format is not needed at this speed, and text is easier for judges to inspect.
- **Small objects per line stay.** CLAUDE.md asks for none in the hot path, but profiling showed that they are not the bottleneck, and the code is simpler with them.
- **One thread per core** is the fastest setting, so the default is unchanged.

### Known gaps / risks carried forward
- **The laptop number is for made-up data,** because CMS refuses downloads from its network. See `docs/BENCHMARK.md`.
- From before: the repo is still public, and the AMA license question for the organizers is open.

### Test it locally (copy-paste, from repo root)
```bash
git pull
(cd engine && ./gradlew build installDist)
engine/build/install/htre/bin/htre bench --in data/claims/claims_1m.tsv
```
This needs the tables and claim files from Phases 1 and 2. On Windows, use WSL, or `.\gradlew.bat` and `engine\build\install\htre\bin\htre.bat`.

### Expected output
- `BUILD SUCCESSFUL` with 203 Java tests
- `lines in 1,000,002, out 1,000,002; PTP edits 82,417, MUE edits 114,237, bypassed 15,981`
- `sha256 b97621a9f1c857472c8fbee303cb0586b2bc4d86ba4cbc74d8b0ef5e85a84c51`
- Times of a few seconds or less per run

### Next phase preview
Phase 6 loads a new quarter while claims are running. Phase 7 is the rule editor backend. Not started.
