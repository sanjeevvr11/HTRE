## Phase 2 — Claim stream preparation — DONE

### What was built
- `tools/prep_claims.py`: turns SynPUF Carrier and Outpatient claims into claim lines, shifts dates by 18 years, adds synthetic units and modifiers, and
  injects real PTP pairs and MUE cases.
- `tools/gen_claims.py`: writes `claims_1m` and `claims_small` in the engine's input format, each with a manifest of its injections.
- A schema check that reads every written file back.
- A Python reader for the raw CMS tables, written separately from the Java parser. The oracle in Phase 4 can use it.

### Files added/changed (key ones only)
- `tools/prep_claims.py`, `tools/gen_claims.py`, `tools/claims_format.py`, `tools/cms_tables.py`
- `tools/tests/test_prep_claims.py`, `config/dataprep.yaml`, `docs/DATA.md`

### Acceptance checks
- **Line counts:** `claims_1m` has 1,000,002 lines in 414,143 claims, with 28,447 injections. `claims_small` has 10,000 lines in 4,257 claims, with 289 injections.
- **Schema:** both files pass.
- **Same seed, same files:** two full runs gave the same SHA-256 for the pool, both claim files and both manifests.
- **DATA.md** lists every transformation and rate.

### Decisions & assumptions made
- **Date mix:** 90% of lines fall in the four preloaded quarters, 8% in the hot-reload quarter and 2% in no quarter.
- **Background units stay within the MUE value,** so the injection rate controls most violations.
- **Outpatient payments are split evenly over the lines,** because SynPUF has only a claim total.
- **At most one injection per claim, never with a code already on it.** This keeps each expected outcome certain.

### Known gaps / risks carried forward
- Modifiers and units are random, so the edit rate says nothing about real claims.
- The manifest knows only the injected edits. Natural edits need the oracle (Phase 4).
- `prep_claims.py` needs about 3 GB of temporary disk space and takes about 45 s in our 4-core container.

### Test it locally (copy-paste, from repo root)
```bash
git pull
.venv/bin/pip install -r tools/requirements.txt
.venv/bin/python -m pytest tools/tests
.venv/bin/python tools/prep_claims.py
.venv/bin/python tools/gen_claims.py
```
This needs the Phase 0 downloads. On Windows, use WSL, or `.venv\Scripts\python` in PowerShell.

### Expected output
- `18 passed` from pytest
- `1,577,803 lines of 653,981 claims and 44,913 injections written to data/processed`
- `claims_small: 10,000 lines, 4,257 claims, 289 injections, 0.8 MB, schema ok`, and the same kind of line for `claims_1m`, each with SHA-256 values

### Next phase preview
Phase 3 builds the engine that checks these claims. It was approved together with this phase.
