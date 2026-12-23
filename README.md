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

## Tests

```bash
(cd engine && ./gradlew test)
.venv/bin/python -m pytest tools/tests
```
