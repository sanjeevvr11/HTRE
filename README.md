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

## Web page

```bash
(cd engine && ./gradlew run --args="serve")
```

Open http://localhost:8080. The page streams claims and loads a new quarter while they run, looks up claims, writes custom rules and compares quarters.
Without the CMS files it shows made-up tables and claims, so it works right after cloning. Add `--port 8081` or `--demo` after `serve` to change the port
or to use the made-up data anyway. Only your own computer can open the page.

## Data

```bash
.venv/bin/python tools/download.py          # files that need no license
.venv/bin/python tools/download.py --check  # what is present, and how to get the rest
```

If CMS answers with 403, it refuses your network or location. The web page and `htre bench --made-up` work without these files.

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

## Run

```bash
engine/build/install/htre/bin/htre run --in data/claims/claims_1m.tsv --out data/claims/results.jsonl
```

Each claim line gives one JSON result, in input order, with the rule and table version of every edit. Add `--trace` to see why each matching rule
fired or not. `--quarters 2026Q1,2026Q2` picks other table versions than `preload_quarters` in `config/engine.yaml`.

## Benchmark

```bash
engine/build/install/htre/bin/htre bench --in data/claims/claims_1m.tsv
```

1M lines take about 0.5 s end to end on 4 cloud cores, and 1.2 s on the first run. See [docs/BENCHMARK.md](docs/BENCHMARK.md).

Without the CMS files, use made-up tables and claims of the same size. This measures speed, not accuracy:

```bash
engine/build/install/htre/bin/htre bench --made-up
```

## Hot reload

```bash
engine/build/install/htre/bin/htre reload-demo --in data/claims/claims_1m.tsv
```

This streams claims for about 10 s and loads 2027Q1 after 3 s without stopping. Then it compares every line with a run on the old tables and a run on all tables.

## Custom rules

```bash
engine/build/install/htre/bin/htre rules draft "deny 97140 with 97530 unless modifier 59 from April 1, 2026"
engine/build/install/htre/bin/htre rules check
engine/build/install/htre/bin/htre rules simulate R-101 --in data/claims/claims_small.tsv
engine/build/install/htre/bin/htre rules publish R-101
```

A published rule runs in every `htre run`, unless you add `--no-rules`. The format and all commands are in [docs/RULES.md](docs/RULES.md).

## What a new quarter changes

```bash
engine/build/install/htre/bin/htre diff --from 2026Q4 --to 2027Q1 --in data/claims/claims_1m.tsv --out data/claims/diff.json
```

This lists every changed rule, compares the changes with the lists that CMS publishes, and shows which claims get another result. Our numbers are in
[docs/RELEASES.md](docs/RELEASES.md).

## Accuracy

```bash
.venv/bin/python tools/accuracy.py --edge-cases-only   # hand-written and generated cases, no CMS data needed
.venv/bin/python tools/accuracy.py                     # adds injected claims, the oracle and the changes in 2027Q1
```

The engine agrees with the oracle on all 215,129 fired edits of the 1M-line file. [docs/ACCURACY.md](docs/ACCURACY.md) has the numbers and what they do not prove.

## Tests

```bash
(cd engine && ./gradlew test)
.venv/bin/python -m pytest tools/tests
```
