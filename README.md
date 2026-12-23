# HTRE: High-Throughput Rules Engine

A time-aware claims editing engine that applies CMS NCCI edits (PTP code pairs and MUE unit limits) to synthetic Medicare
claims. It is being built in phases; the plan is in [CLAUDE.md](CLAUDE.md).

## Setup

You need Java 21 and Python 3.11 or newer.

```bash
python3 -m venv .venv
.venv/bin/pip install -r tools/requirements.txt
(cd engine && ./gradlew build)
```

On Windows, use WSL, or `.venv\Scripts\python` in place of `.venv/bin/python` and `gradlew.bat` in place of `./gradlew`.

## Data

```bash
.venv/bin/python tools/download.py          # files that need no license
.venv/bin/python tools/download.py --check  # what is present, and how to get the rest
```

The PTP files need you to accept the AMA CPT license. [docs/DATA.md](docs/DATA.md) explains this and describes every file.

## Tables

Turn the CMS files into fast binary snapshots, then see what is loaded. Run these from the repo root:

```bash
(cd engine && ./gradlew installDist)
engine/build/install/htre/bin/htre tables build
engine/build/install/htre/bin/htre tables info
```

On Windows without WSL, use `engine\build\install\htre\bin\htre.bat`.

To try it without the CMS files, use the small synthetic tables: add `--raw testdata/mini_tables --tables /tmp/mini` to `build`
and `--tables /tmp/mini` to `info`.

## Claims

Turn SynPUF into claim files with synthetic units and modifiers and injected edits. This takes about a minute and 3 GB of temporary disk space:

```bash
.venv/bin/python tools/prep_claims.py
.venv/bin/python tools/gen_claims.py
```

The files land in `data/claims/`: `claims_1m.tsv`, `claims_small.tsv`, and a manifest of the injected edits for each.

## Tests

```bash
(cd engine && ./gradlew test)
.venv/bin/python -m pytest tools/tests
```
