## Phase 0 — Scaffold, data acquisition, domain verification — DONE

### What was built
- Repo skeleton, Gradle 9.9.4 wrapper, and a Java 21 app that prints its version.
- `tools/download.py`, which fetches all 57 CMS files or prints manual steps. It never fetches the PTP files unless you confirm the AMA license.
- Five quarters of PTP and MUE tables (2026Q1 to 2027Q1) for both claim types, plus DE-SynPUF Sample 1. All 57 files were downloaded and read.
- File layouts, row counts and data quirks in `docs/DATA.md`.

### Files added/changed (key ones only)
- `engine/build.gradle.kts`, `engine/src/main/java/htre/cli/Main.java`
- `tools/download.py`, `tools/tests/test_download.py`, `tools/requirements.txt`
- `config/engine.yaml`, `config/dataprep.yaml`, `config/ncci_modifiers.yaml`
- `docs/ASSUMPTIONS.md`, `docs/DATA.md`, `data/SOURCES.md`, `README.md`, `CLAUDE.md`

### Decisions & assumptions made (also logged in docs/ASSUMPTIONS.md)
- **Quarters:** 2026Q1 to 2027Q1. 2027Q1 is the hot-reload quarter.
- **Date offset:** +18 years, so 2008 claims become 2026.
- **A-02 changed:** an edit still applies on its deletion date (`<=`, not `<`). Every deletion date in the files is a quarter's last day,
  and this rule reproduces CMS's own 2027Q1 change lists exactly.
- **A-03, A-04 and A-06:** confirmed by CMS sources.
- **A-01 and A-05:** CMS matches across claims; we match within one claim. This affects about 0.04% of Carrier combinations.
- **A-07 and A-08 added:** two CMS modifier rules that CLAUDE.md did not have. Both are on by default and get built in Phase 3.
- **JUnit 5** (5.14.5), as CLAUDE.md asks, although JUnit 6 is out.

### Known gaps / risks carried forward
- The GitHub repo is public. Hackathon rules ask for a private one, and only the owner can change that.
- The AMA license limits CPT use to the United States and to CMS programs. Check with the organizers if this matters for the team.
- CMS no longer links the 2026Q1 to Q3 PTP files, so they could disappear. Keep a copy of `data/raw/`.
- Only 41 or 42 codes per MUE table use the line edit (MAI 1), so Phase 2 must inject those cases.
- A-08 needs an E&M code range, and CMS gives none in that section. We use 99202 to 99499.

### Test it locally (copy-paste, from repo root)
```bash
git pull
python3 -m venv .venv
.venv/bin/pip install -r tools/requirements.txt
(cd engine && ./gradlew build && ./gradlew -q run)
.venv/bin/python -m pytest tools/tests
.venv/bin/python tools/download.py --accept-ama-license
.venv/bin/python tools/download.py --check
```
The download is about 0.9 GB. Pass `--accept-ama-license` only if you accept the license; without it, the PTP files are skipped.

On Windows, use WSL, or in PowerShell use `python -m venv .venv`, `.venv\Scripts\python` and `.\gradlew.bat`.

### Expected output
- `BUILD SUCCESSFUL` with 2 Java tests passed, then `htre 0.1.0 (Java 21)`
- `9 passed` from pytest
- `57 of 57 files present` from the check

### Next phase preview
Phase 1 parses the PTP and MUE files into binary snapshots and looks up the right quarter by date of service. Not started.
