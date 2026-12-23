# HTRE: High-Throughput Rules Engine

HTRE checks Medicare claim lines against the CMS NCCI coding edits and explains every edit it fires. It was built for Shaastra 2027, problem statement 3
(EXL x IIT Madras).

- **Code pairs (PTP) and unit limits (MUE)** are checked with the official rules for modifiers and adjudication indicators.
- **The date of service picks the tables.** Several quarters are loaded side by side, and every edit names its rule and table version.
- **A new quarter loads while claims are running,** without stopping or losing a line.
- **Rule editor:** write a rule in plain language, see which other rules it conflicts with, and simulate it before publishing.
- **Release analyzer:** see what a new quarter changes, and which claims get another result.

All claims are synthetic. No real patient data is used.

## Results

| | Data | Result |
|---|---|---|
| Speed on a laptop (Apple M4 Pro) | 1,000,000 made-up lines, made-up tables as large as the CMS ones | **0.42 s** in a new process (median of 5 runs) |
| Speed on a 4-core cloud machine | 1,000,002 SynPUF lines, CMS tables | **1.6 s** in a new process, 3.2 s from start to finish of the program (medians) |
| Precision and recall against a second implementation | 215,129 edits on 1,000,002 lines, CMS tables | **100% and 100%** |
| Hand-written edge cases | 75 cases, made-up tables | **75 right** |
| Edge cases around rules that changed in 2027Q1 | 276,576 generated claims, CMS tables | **All right** |
| Changes found in 2027Q1 | 12 change lists published by CMS | **All 12 identical** |

The time limit is 60 s. The times include reading the file, all checks and writing every result. They leave out loading the tables, unless they say "from start to finish".
[BENCHMARK.md](docs/BENCHMARK.md) and [ACCURACY.md](docs/ACCURACY.md) explain the numbers and what they do not prove.

## Quick start, without CMS data

You need Java 21, Python 3.11 or newer, and git. This takes a few minutes and works anywhere, because it uses made-up tables and claims.
Run the commands one at a time, in the repo folder.

**1. Build the engine and run its tests**

```bash
cd engine

./gradlew build installDist

cd ..
```

**2. Open the web page**

```bash
engine/build/install/htre/bin/htre serve
```

Open http://localhost:8080, select *Open engine* and type any name. There is no password. The four views are the live stream, the claim inspector, the rule editor
and the release analyzer. Stop the page with Ctrl+C. [DEMO.md](docs/DEMO.md) is a 5-minute tour. Without CMS data the page says that it shows made-up data.
Only your own computer can open it. If the port is taken, add `--port 8081`.

**3. Measure the speed with 1,000,000 lines**

```bash
engine/build/install/htre/bin/htre bench --made-up
```

**4. Load a quarter while claims are running**

```bash
engine/build/install/htre/bin/htre demo-data

engine/build/install/htre/bin/htre reload-demo --in data/demo/claims/claims_demo.tsv --tables data/demo/tables --quarters 2026Q1 --load 2026Q2 --load-after 1
```

It ends with `0 wrong lines`, after comparing every line with a run on the old tables and a run on all tables.

**5. See what a new quarter changes**

```bash
engine/build/install/htre/bin/htre diff --from 2026Q1 --to 2026Q2 --in data/demo/claims/claims_demo.tsv --tables data/demo/tables
```

**6. Check the accuracy and run the Python tests**

```bash
python3 -m venv .venv

.venv/bin/pip install -r tools/requirements.txt

.venv/bin/python tools/accuracy.py --edge-cases-only

.venv/bin/python -m pytest tools/tests
```

**On Windows,** use WSL. Without WSL, use `.\gradlew.bat`, `engine\build\install\htre\bin\htre.bat` and `.venv\Scripts\python` instead.

## With the CMS data

This needs about 5 GB of free disk space and 5 to 10 minutes. The code pair files contain AMA CPT content, so CMS asks you to accept a license first. Read it on
[a CMS download page](https://www.cms.gov/license/ama?file=/files/zip/medicare-ncci-2026q4-practitioner-ptp-edits-ccipra-v323r0-f1.zip).

**CMS refuses downloads from some places.** We saw "Access Denied" from a network in India, also in a browser. If you get a 403 error, use the quick start above.

**1. Prepare everything with one command**

```bash
.venv/bin/python tools/prepare_data.py --accept-ama-license
```

This downloads the tables and the DE-SynPUF claims, writes fast table files, and makes `claims_1m.tsv` and `claims_small.tsv` in `data/claims/`.
[DATA.md](docs/DATA.md) describes every file and every change we make to the claims.

**2. Use it**

Check 1,000,002 lines and write one JSON result per line:

```bash
engine/build/install/htre/bin/htre run --in data/claims/claims_1m.tsv --out data/claims/results.jsonl
```

Measure the speed:

```bash
engine/build/install/htre/bin/htre bench --in data/claims/claims_1m.tsv
```

Load 2027Q1 while claims are running:

```bash
engine/build/install/htre/bin/htre reload-demo --in data/claims/claims_1m.tsv
```

Compare 2026Q4 with 2027Q1, and with the lists from CMS:

```bash
engine/build/install/htre/bin/htre diff --from 2026Q4 --to 2027Q1 --in data/claims/claims_1m.tsv
```

Check the accuracy against every source of expected edits:

```bash
.venv/bin/python tools/accuracy.py
```

Open the web page, now with the CMS tables:

```bash
engine/build/install/htre/bin/htre serve
```

`htre` without a command lists all commands and options. Add `--trace` to `run` to see why each rule fired or not.

## Custom rules

Write a rule on the web page, or here:

```bash
engine/build/install/htre/bin/htre rules draft "deny 97140 with 97530 unless modifier 59 from April 1, 2026"

engine/build/install/htre/bin/htre rules check

engine/build/install/htre/bin/htre rules publish R-101
```

`draft` prints the ID of the new rule. A published rule runs in every `htre run`, unless you add `--no-rules`. Plain language works without any AI model, with
[fixed phrases](docs/RULES.md). For free wording, there are two models, tried in this order:

1. **Gemini** needs a key in the environment variable `GEMINI_API_KEY`. The text of your request then goes to Google. [RULES.md](docs/RULES.md#gemini-key) shows how to set it.
2. **[Ollama](https://ollama.com)** runs on your own computer. Install it and get the model once:

```bash
ollama pull qwen2.5:7b-instruct
```

## Documents

| | |
|---|---|
| [ARCHITECTURE.md](docs/ARCHITECTURE.md) | How the parts work together |
| [ASSUMPTIONS.md](docs/ASSUMPTIONS.md) | How we read the CMS rules, with sources |
| [DATA.md](docs/DATA.md) | Files, date shift and synthetic fields |
| [ACCURACY.md](docs/ACCURACY.md) | Precision and recall, and how they were measured |
| [BENCHMARK.md](docs/BENCHMARK.md) | Speed, and what is included |
| [RELEASES.md](docs/RELEASES.md) | What each quarter changes |
| [RULES.md](docs/RULES.md) | The format of custom rules |
| [DEMO.md](docs/DEMO.md) | A 5-minute demo |
| [AI_DISCLOSURE.md](docs/AI_DISCLOSURE.md) | How AI was used |
