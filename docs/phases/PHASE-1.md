## Phase 1 — Table parsers + versioned storage — DONE

### What was built
- Java parsers for the PTP and MUE files. A malformed row, a missing file part or a file in the wrong quarter's folder stops the build
  with the file and line, so no edit is lost silently.
- HCPCS codes packed into ints, and code pairs into longs.
- One checksummed binary snapshot per table version, 20 in total (PTP and MUE, PRA and OPH, 2026Q1 to 2027Q1).
- `VersionRegistry`, which holds every version side by side and picks one by date of service. A date in a quarter that is not
  loaded finds nothing. It never falls back to an older quarter.
- `htre tables build` and `htre tables info`.
- Small synthetic tables in `testdata/mini_tables/` for tests.

### Files added/changed (key ones only)
- `engine/src/main/java/htre/model/`: `Hcpcs`, `Quarter`, `TableVersion`
- `engine/src/main/java/htre/tables/`: `PtpParser`, `PtpTable`, `MueParser`, `MueTable`, `RawTables`, `Snapshots`
- `engine/src/main/java/htre/store/`: `VersionRegistry`, `TableSet`, `TableLoader`
- `engine/src/main/java/htre/cli/TablesCommand.java`, `engine/src/main/java/htre/config/EngineConfig.java`
- `docs/DATA.md`, `docs/ASSUMPTIONS.md`, `README.md`

### Acceptance checks
- **Row counts match the raw files:** a separate Python script compared every row and column of all 20 snapshots with the raw files and found
  no differences. The counts also match the ones Phase 0 took.
- **Quarter boundaries:** tests check March 31 against April 1, including an edit deleted on March 31, one added on April 1, and changed
  modifier indicators and MUE values.
- **Parsing edge cases:** covered by the unit tests. All 106 Java tests and 9 Python tests pass.

### Decisions & assumptions made (also logged in docs/ASSUMPTIONS.md)
- **A-09 added:** a snapshot keeps only the PTP rows that can apply in its quarter. This drops about a third of the PRA rows and does not change
  results. The trace will not be able to mention edits that were deleted before the quarter.
- **Overlapping edits are an error:** if two PTP rows for one pair were active on the same day, the build would stop. No CMS file has this.
- **Rationale text is kept,** so the engine can explain an edit later.

### Known gaps / risks carried forward
- All 20 tables take about 666 MB of memory. This was tested with a 2 GB Java heap, the default on an 8 GB laptop.
- `preload_quarters` in `config/engine.yaml` is read but not used until the engine runs claims in Phase 3.
- From Phase 0: the repo is still public, and the AMA license question for the organizers is open.

### Test it locally (copy-paste, from repo root)
```bash
git pull
python3 -m venv .venv
.venv/bin/pip install -r tools/requirements.txt
.venv/bin/python tools/download.py --accept-ama-license
(cd engine && ./gradlew build installDist)
.venv/bin/python -m pytest tools/tests
engine/build/install/htre/bin/htre tables build
engine/build/install/htre/bin/htre tables info
```
The download skips files you already have. A first download is about 0.9 GB.

On Windows, use WSL, or in PowerShell use `python -m venv .venv`, `.venv\Scripts\python`, `.\gradlew.bat` and
`engine\build\install\htre\bin\htre.bat`.

### Expected output
- `BUILD SUCCESSFUL` with 106 Java tests passed, then `9 passed` from pytest
- `tables build`: 20 rows, such as `PTP-PRA-2026Q1  2,627,419  98,959  800,266  1,728,194`, then
  `20 snapshots written to data/tables` (13 s in our 4-core container)
- `tables info`: the same tables, then `20 tables loaded in 1.4 s, about 666 MB in memory` (the time will vary)

### Next phase preview
Phase 2 turns the DE-SynPUF claims into engine input, with synthetic units and modifiers and injected edits. Not started.
