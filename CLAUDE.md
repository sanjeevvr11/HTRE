# CLAUDE.md: HTRE (Shaastra 2027 · EXL x IIT Madras · PS3)

> **Read this whole file before doing anything.** It is the single source of truth for this project:
> what we're building, how the domain works, how you must work with me, and the phase plan.
> If something here conflicts with a later chat instruction, the chat instruction wins. Update this file to match.

---

## 0. How you (Claude Code) must work with me

These rules matter more than any single feature.

### 0.1 Phase gating (strict)
- The build is split into **phases (Section 7)**. Work on **two phases at one go** (changed by chat, 2026-12-23):
  2+3, 4+5, 6+7, 8+9, then 10. Finish and report the first phase before starting the second.
- When both phases are done, **STOP**. Do not start the next pair, not even "just the scaffolding",
  until I reply with an explicit approval like `approved`, `go`, or `start phase N`.
- If I reply with fixes instead of approval, do the fixes inside the current phase, commit them,
  and give me an updated summary. Then stop again.

### 0.2 End-of-phase report (every phase)
When a phase is complete, do all of the following:
1. Run the full test suite and the phase's own checks. Everything must pass. If something fails, fix it or say clearly what is broken.
2. Write `docs/phases/PHASE-<N>.md` with the report below, commit it, and push.
3. Give me the report in chat, one message for the pair of phases. No git tags (dropped 2026-12-23). The report format:

```
## Phase <N> — <name> — DONE
### What was built
- ...
### Files added/changed (key ones only)
- ...
### Decisions & assumptions made (also logged in docs/ASSUMPTIONS.md)
- ...
### Known gaps / risks carried forward
- ...
### Test it locally (copy-paste, from repo root)
git pull
<exact commands, one per line>
### Expected output
<what I should see: test counts, sample lines, timings>
### Next phase preview
<one or two lines on Phase N+1. Not started.>
```

Write commands one per line, with a blank line between them (changed by chat, 2026-12-23), in messages and in the docs.
The test commands must work on a fresh clone after `git pull` on **macOS/Linux** (bash/zsh).
Mention a Windows (PowerShell/WSL) alternative wherever a command differs.

### 0.3 Git & commits
- The repo is owned by **sanjeevvr11**. Work and push through the collaborator account **dshreeramesh-R** (changed by chat, 2026-12-23).
  The commit author is Dhanyashree (chat, 2026-12-23): in the cloud, pass `--author` on each commit.
  Otherwise the git identity is whatever the machine already has configured.
  **Never** run `git config user.*`, never change the remote, never force-push, never rewrite history.
- **One commit per phase** (changed by chat, 2026-12-23): build the phase completely, then commit and push it once.
  While a phase is in progress, keep a backup of unpushed work outside the container. **Never** make empty, cosmetic-only or fake commits.
- Commit message format (Conventional Commits):
  `feat(engine): add PTP lookup with effective/deletion date check`
  Types: `feat`, `fix`, `test`, `perf`, `refactor`, `docs`, `chore`, `build`.
- **Hackathon rules call for a private repo.** It was public on 2026-12-23, and I approved pushing anyway (chat). Never change its visibility, add collaborators, or publish or paste the code anywhere else.
- Push to `origin main` when a phase is committed (`git push origin main`). If a push fails (auth, conflict), stop and tell me. Don't work around it.
- **Never commit**: anything under `data/raw/`, `data/processed/` or `data/tables/`, CMS zip/txt files, `.env`, API keys,
  build outputs, or large generated claim files. Keep `.gitignore` up to date.
  (The CMS PTP files include AMA CPT content under a click-through license, so we link to them and don't redistribute them.)

### 0.4 Engineering conduct
- Before any phase, check the environment once: `java -version`, `python3 --version`, `git remote -v`. Report anything missing.
- When a domain rule in Section 3 is uncertain or a source document contradicts it, **don't silently decide**.
  Log it in `docs/ASSUMPTIONS.md` (ID, assumption, source, how it's configurable) and tell me in the phase report.
- Keep the LLM **out of the claim-processing hot path**. It's only used in the rule editor (Phase 7).
- Prefer simple, readable code over clever code. Add tests alongside features, not at the end.
- Never use real patient data. DE-SynPUF is synthetic. Everything else we generate is synthetic too.
- When a step needs me (manual download, license click-through, installing Ollama), stop and give exact instructions.

---

## 1. Project summary

**HTRE (High-Throughput Rules Engine)** is a high-throughput, time-aware claims editing engine. It applies CMS NCCI coding edits
(PTP code-pair edits and MUE unit limits) to a stream of synthetic Medicare claim lines and explains every edit it fires.
It also includes a smart rule editor and a **Quarter Release Impact Analyzer**.

### Official PS3 requirements (from the organizer PDF, 17 Dec 2026)
- Smart rule creator/editor (not basic if-then): plain-language authoring, versioning,
  conflict/duplicate detection, impact simulation before go-live.
- Engine loads NCCI PTP + MUE tables, processes a claim stream, returns fired edits per line
  **with rule ID and table version used**.
- Quarter-aware storage: multiple table versions loaded side by side, chosen per line by **date of service**.
- Hot reload: load a new quarter's tables **while claims are processing**: no downtime, no dropped claims.
- Our own test suite + expected-edit test set → **precision and recall**.

### Hard constraints
- **1,000,000 claim lines in < 60 s on a laptop.** Our internal target is < 15 s including the real checks.
- Temporal correctness: a Q1-dated line uses Q1 tables even after Q3 is loaded.
- Modifier bypass must follow each PTP edit's modifier indicator.
- MUE must respect the adjudication indicator (MAI): per line vs per date of service.
- DE-SynPUF (2008–2010) lacks modifiers and units, and its dates don't match current tables. We map
  dates and add synthetic fields, and **document both**.

### Scoring (what we optimize for)
| Criterion | Weight |
|---|---|
| Edit accuracy (precision/recall incl. modifier exceptions & MAI) | 30% |
| Throughput (1M lines, laptop) | 25% |
| Hot reload & temporal correctness | 20% |
| Code quality & test coverage | 15% |
| Rule editor | 10% |

**Priority order when time is short:** correctness > benchmark > hot reload > tests > editor > UI polish.

### Our differentiators (novelty)
Baseline features (NL authoring, impact simulation, DOS-based versioning) already exist in commercial tools,
so we do NOT claim them as inventions. Our angle is **concrete, proof-style evidence**:
1. **Quarter Release Impact Analyzer**: diff two quarters' tables (pairs added/deleted, modifier
   indicator changes, MUE value/MAI changes), generate edge-case claims around each change, and replay
   a sample to show exactly which claims change outcome.
2. **Witness claims for rule conflicts**: for every conflicting or overlapping custom rule pair,
   produce the smallest concrete claim that triggers both, not just a generic warning.
3. **Boundary edge-case generator**: systematically generates claims at every decision boundary
   (modifier indicator × modifier present, effective/deletion dates, quarter edges, MUE value ±1,
   MAI grouping). Used as part of our expected-edit test set.

---

## 2. Tech stack

| Part | Choice | Why |
|---|---|---|
| Engine, API, hot reload | **Java 21**, Gradle (wrapper committed) | Fast, team knows Java, `AtomicReference` makes hot swap clean |
| Primitive collections | `fastutil` | Avoid boxing; `Long2ObjectOpenHashMap`, etc. |
| HTTP API + static UI hosting | `Javalin` + `Jackson` | Tiny, quick to set up |
| Tests (Java) | JUnit 5 + AssertJ | |
| Data prep, reference oracle, metrics | **Python 3.11+**: `polars`, `pyyaml`, `requests`, `pytest` | Fast to write; independent from the Java engine |
| UI | Plain HTML + vanilla JS, served by Javalin, fonts stored in `ui/fonts/` | No build step |
| LLM (rule editor only) | **Gemini** (`gemini-3.8-flash`, changed by chat, 2026-12-23), then **Ollama** local model (default `qwen2.5:7b-instruct`), then the template parser | Gemini needs a key in `GEMINI_API_KEY`, never in a file. Without it everything still runs free and offline |

Python deps live in `tools/requirements.txt`. Use a venv at `.venv/`.

---

## 3. Domain rules (implement exactly; log any deviation in ASSUMPTIONS.md)

### 3.1 Claim line model (normalized)
```
claim_id, line_no, bene_id, provider_id, claim_type (PRA | OPH),
dos (yyyy-mm-dd), hcpcs (5 chars), modifiers (0–4 two-char codes), units (int ≥ 1),
paid_amount (decimal, for impact $)
```
- `PRA` = practitioner (from SynPUF Carrier claims) → practitioner PTP/MUE tables.
- `OPH` = outpatient hospital (from SynPUF Outpatient claims) → outpatient hospital PTP/MUE tables.
- **Never mix** practitioner and hospital tables.

### 3.2 PTP (Procedure-to-Procedure) edits
- Source columns per row: Column 1 code, Column 2 code, prior-to-1996 flag, **Effective Date**,
  **Deletion Date** (`*` = no deletion), **Modifier Indicator** (0 / 1 / 9), PTP edit rationale.
- An edit fires when both the Column 1 and Column 2 codes appear for the **same beneficiary + same provider +
  same date of service**. In our data that's the same claim and DOS (assumption A-01).
- **The Column 2 line is the one flagged/denied.**
- Date check: applies if `effective_date <= dos` and (`deletion_date == *` or `dos <= deletion_date`).
  The deletion date is the last active day (A-02, changed in Phase 0 from `<` because the CMS files show it).
- Modifier indicator:
  - `0` → never bypassable. Fires even with 59/X-modifiers.
  - `1` → bypassable if an **NCCI-associated modifier** is on the pair (see below).
  - `9` → not applicable. Never fires (assumption A-03).
- NCCI-associated modifiers (configurable list, `config/ncci_modifiers.yaml`):
  anatomic `E1–E4, FA, F1–F9, TA, T1–T9, LT, RT, LC, LD, RC, LM, RI`;
  global surgery `24, 25, 57, 58, 78, 79`; other `27, 59, 91, XE, XS, XP, XU`.
- Which code must carry the modifier: default **either code of the pair** (assumption A-04, configurable `column2_only | either`).
- The same anatomic modifier on both codes does not bypass the edit unless one code also has another NCCI modifier (A-07, added in Phase 0).
- `59, XE, XP, XS, XU` are ignored on E&M codes (99202–99499) and 77427 (A-08, added in Phase 0).
- If several lines have the Column 1 code, one of them without a bypass is enough to fire (A-10, added in Phase 3).
- A bypassed edit is **not** a fired edit, but it is recorded in the trace with the reason.

### 3.3 MUE (Medically Unlikely Edits)
- Source columns: HCPCS code, MUE value, MUE Adjudication Indicator (MAI), rationale. **MUE files have no per-row
  effective dates**: the quarter file IS the version.
- `MAI 1` (line edit): if `units on the line > MUE value` → the line fires.
- `MAI 2` (DOS edit, policy) and `MAI 3` (DOS edit, clinical): sum units of the same HCPCS on the same DOS
  across the claim (assumption A-05: scope = same claim + DOS + provider). If the sum > MUE value → **all lines of that
  code/DOS group** fire, with one shared group ID.
- Units equal to the MUE value never fire. An MUE value of `0` means any unit fires.
- PTP and MUE are checked independently: a line with a PTP edit still counts its units (A-11, added in Phase 3).
- An MUE flag is a flag, not "pay the first N units". We don't do partial payment.

### 3.4 Temporal / versioning
- A **table version** = (table type, claim type, quarter), e.g. `PTP-PRA-2025Q2`, `MUE-OPH-2025Q3`.
- For each line, pick the version whose quarter contains the line's **DOS** (never processing date).
- Inside that version, PTP rows still apply their own effective/deletion dates (3.2).
- If no loaded version covers the DOS → emit a `NO_TABLE_VERSION` result for that line (never a silent pass).
- Loading a newer quarter must never change results for lines whose DOS falls in an older loaded quarter.

### 3.5 Output per line
```
claim_id, line_no, result (PASS | EDIT | NO_TABLE_VERSION),
edits: [{ edit_type (PTP|MUE|CUSTOM), rule_id, table_version (null for CUSTOM), detail, group_id? }],
trace (optional/debug): checked rules, bypassed rules + reason
```
`rule_id` formats: `PTP:<col1>:<col2>`, `MUE:<hcpcs>`, `CUSTOM:<rule_id>@v<version>`.

### 3.6 Date mapping & synthetic fields (DE-SynPUF)
- DOS = claim from-date (SynPUF has no line-level dates; assumption A-06).
- **Date shift:** add a fixed year offset so 2008–2010 maps onto the quarters we load (e.g. +17 years:
  2008→2025). Exact offset decided in Phase 0 based on which quarterly files we can get. Offset lives in `config/dataprep.yaml`.
- SynPUF HCPCS codes are old and loosely random. Natural edits turned out to be common (16.5% of the lines, Phase 3), but they do not
  cover every rule and have no known answer. We therefore:
  - add **units** (seeded RNG; mostly 1, a realistic tail, plus deliberate MUE violations),
  - add **modifiers** (seeded RNG; mostly none, some NCCI-associated, some non-NCCI like 26/TC),
  - **inject real PTP code pairs** from the loaded tables into a known fraction of claims.
  Every injection is recorded in a manifest, so it doubles as ground truth.
- All randomness uses a fixed seed from config. Document everything in `docs/DATA.md`.

---

## 4. Data sources (all public, free)

| Data | Source | Notes |
|---|---|---|
| NCCI PTP, practitioner & outpatient hospital, quarterly | CMS NCCI → "PTP Coding Edits" page (+ archive) | Zipped, split into code-range files, tab-delimited with header lines; AMA license click-through |
| NCCI MUE, practitioner & outpatient hospital (DME optional), quarterly | CMS NCCI → "Medically Unlikely Edits" page (+ archive) | |
| Quarterly version update changes | CMS NCCI → "Quarterly PTP and MUE Version Update Changes" | Useful to validate the release analyzer |
| DE-SynPUF | CMS "Medicare Claims Synthetic Public Use Files (DE-SynPUF)", Sample 1 | Carrier claims (1A/1B) + Outpatient claims |
| NCCI reference | CMS MLN901346 "How to Use the Medicare NCCI Tools", NCCI Policy Manual, NCCI FAQ library | Verify assumptions A-01…A-06 |

Rules:
- `tools/download.py` tries direct downloads and writes the exact URLs used to `data/SOURCES.md`.
  If a file is behind a license page, print exact manual steps and the target path in `data/raw/`.
- Use **at least 3 consecutive quarters** (target 4) of PRA tables, plus OPH if time allows. That's needed for
  side-by-side versions, the hot-reload demo (load the last quarter live) and the release analyzer.
- Rate-limit downloads, respect site terms.

---

## 5. Repository layout (target)

```
htre/
├─ CLAUDE.md
├─ README.md                    # judges run everything from here
├─ .gitignore
├─ config/
│  ├─ engine.yaml               # table paths, quarters to preload, thread count, modifier scope
│  ├─ dataprep.yaml             # seed, date offset, injection rates
│  └─ ncci_modifiers.yaml
├─ engine/                      # Java 21, Gradle
│  ├─ build.gradle.kts, settings.gradle.kts, gradlew*
│  └─ src/main/java/htre/
│     ├─ model/                 # ClaimLine, EditResult, TableVersion…
│     ├─ tables/                # PTP/MUE parsers, binary snapshot read/write
│     ├─ store/                 # VersionRegistry (immutable), RegistryHolder (AtomicReference)
│     ├─ engine/                # PtpChecker, MueChecker, CustomRuleChecker, ClaimProcessor
│     ├─ stream/                # claim reader, parallel pipeline, counters
│     ├─ reload/                # HotReloader (background load + atomic swap)
│     ├─ rules/                 # custom rule DSL, validator, versioning, conflict + witness finder, impact sim
│     ├─ release/               # quarter diff + impact analyzer
│     ├─ api/                   # web server, live stream run, made-up demo data
│     └─ cli/                   # Main: run, bench, reload-demo, rules, diff, serve, demo-data
│  └─ src/test/java/htre/   # JUnit tests
├─ tools/                       # Python
│  ├─ requirements.txt
│  ├─ prepare_data.py           # one command: download, table files, claim files
│  ├─ download.py
│  ├─ cms_tables.py             # reads raw CMS tables in Python, separate from the Java parser
│  ├─ claims_format.py          # claim file format and schema check
│  ├─ prep_claims.py            # SynPUF → normalized claim lines + synthetic fields + manifest
│  ├─ gen_claims.py             # scale to 1M+ lines
│  ├─ oracle.py                 # independent reference implementation (slow, simple)
│  ├─ edge_cases.py             # boundary edge-case generator
│  ├─ metrics.py                # precision/recall vs expected edits
│  ├─ accuracy.py               # runs the engine against every source of expected edits
│  └─ tests/                    # pytest
├─ testdata/
│  ├─ edge_cases/*.yaml         # hand-written cases with expected edits (committed, tiny)
│  └─ mini_tables/              # tiny synthetic PTP/MUE tables for unit tests (committed)
├─ ui/                          # static HTML/JS served by Javalin
├─ docs/
│  ├─ ASSUMPTIONS.md
│  ├─ DATA.md
│  ├─ RELEASES.md              # what each quarter changes, from the release analyzer
│  ├─ RULES.md                 # custom rule format and commands
│  ├─ ARCHITECTURE.md
│  ├─ ACCURACY.md
│  ├─ BENCHMARK.md
│  ├─ AI_DISCLOSURE.md
│  ├─ DEMO.md                  # 5-minute demo
│  └─ phases/PHASE-<N>.md
└─ data/                        # git-ignored except SOURCES.md and .gitkeep
   ├─ raw/  processed/  tables/  claims/
   └─ SOURCES.md
```

---

## 6. Key design decisions (follow unless a phase report proposes a change I approve)

- **Code encoding:** HCPCS (5 alphanumeric chars) → `int` via base-36 packing (fits in 32 bits). PTP key = `(col1 << 32) | col2` as `long`.
- **Table snapshots:** parse CMS text once and write a compact binary snapshot per version to `data/tables/`. Engine startup and hot reload read snapshots (fast).
- **VersionRegistry** is immutable: `TreeMap<quarterStart, TableSet>` per claim type. **RegistryHolder** wraps it in an `AtomicReference`.
  Each claim reads the registry **once** at the start of processing, so a claim never sees a half-swapped state.
- **Hot reload:** a background thread builds a new registry (old versions + new quarter), then does a single atomic `set`. No locks on the read path.
  Counters `claims_in`, `claims_out`, `lines_in`, `lines_out` must be equal at the end of any run.
- **Parallelism:** partition by claim (never split a claim across threads). Fixed thread pool sized from config (default = cores).
- **Input format for the benchmark:** pre-converted compact binary or tight TSV, read with a fast hand-rolled parser. The benchmark reports
  (a) end-to-end time incl. reading and (b) pure check time, clearly labelled, and always includes the real PTP + MUE checks.
- **The oracle is independent:** `tools/oracle.py` is written from Section 3 directly, in Python, **without reading or porting the Java code**.
  Expected edits come from: hand-written edge cases + the injection manifest + oracle output on a sample. Engine output is never its own answer key.

---

## 7. Phase plan

Each phase lists the goal, the work, the acceptance criteria (all must pass) and rough time. Times assume one 24-hour build.

### Phase 0: Scaffold, data acquisition, domain verification (~1.5 h)
- Repo skeleton (Section 5), `.gitignore`, Gradle wrapper + empty Java app that prints version, Python venv + `requirements.txt`.
- `tools/download.py` for PTP, MUE (PRA + OPH, ≥3 consecutive quarters, target 4) and DE-SynPUF Sample 1 Carrier + Outpatient.
- Decide quarters + date offset; record them in `config/` and `docs/DATA.md`.
- Read the CMS NCCI references and confirm or adjust assumptions **A-01…A-06** in `docs/ASSUMPTIONS.md`.
- Peek at the raw file layouts (headers, delimiters, date formats) and document them in `docs/DATA.md`.
- **Accept:** `./gradlew build` passes; `python tools/download.py --check` lists every required file as present or gives manual steps;
  ASSUMPTIONS.md has all six entries with a source for each.

### Phase 1: Table parsers + versioned storage (~2 h)
- Java parsers for PTP and MUE raw files (handle header lines, `*` deletion dates, MAI text like "2 Date of Service Edit: Policy").
- HCPCS int encoding + tests. Binary snapshot writer/reader. `VersionRegistry` + lookup by DOS.
- CLI: `htre tables build` (raw → snapshots) and `htre tables info` (row counts per version, memory estimate).
- Tiny committed `testdata/mini_tables/` for unit tests.
- **Accept:** row counts match the raw files (log both); lookups by DOS pick the right quarter at boundaries (Mar 31 vs Apr 1);
  unit tests for parsing edge cases pass.

### Phase 2: Claim stream preparation (~1.5 h)
- `prep_claims.py`: SynPUF Carrier → PRA lines, Outpatient → OPH lines; normalize to the 3.1 schema; apply the date offset.
- Add synthetic units/modifiers and inject PTP pairs + MUE violations (seeded); write `manifest.jsonl` of every injection.
- `gen_claims.py`: produce `claims_1m` (≥1,000,000 lines) and `claims_small` (~10k lines) in the engine's input format.
- **Accept:** line counts printed; schema validation passes; the same seed reproduces identical files (hash check);
  DATA.md documents every transformation and rate.

### Phase 3: Core engine (~3 h)
- `PtpChecker`, `MueChecker` (MAI 1/2/3 + grouping), modifier bypass per 3.2, NO_TABLE_VERSION handling, trace.
- `ClaimProcessor` + parallel pipeline + counters. CLI: `htre run --in <file> --out <file>`.
- Unit tests for every rule in Section 3 using `mini_tables`.
- **Accept:** all unit tests pass; `claims_small` runs end to end; the output has rule_id + table_version on every edit; in == out counters.

### Phase 4: Independent oracle + expected-edit set + metrics (~2.5 h)
- `tools/oracle.py` (independent, per 6). `testdata/edge_cases/*.yaml` with **≥ 40 hand-written cases** covering at least:
  PTP same vs different DOS; modifier indicator 0/1/9 × NCCI modifier / non-NCCI modifier / none; modifier on col1 vs col2;
  effective-date and deletion-date boundaries; quarter boundaries; a Q1 claim after a later quarter is loaded; DOS outside loaded quarters;
  MUE MAI1 at value / value+1; MAI2/3 multi-line sums; MUE value 0; PRA vs OPH routing; duplicate lines.
- `tools/metrics.py`: precision/recall/F1 overall and per edit type (PTP, MUE-MAI1, MUE-MAI2/3, bypass), plus a list of mismatches.
- **Accept:** engine vs edge cases = 100%; engine vs oracle on `claims_small` reported; every mismatch explained or fixed.

### Phase 5: Throughput (~2 h)
- Profile and optimize (fast parser, primitive maps, no per-line allocation in the hot path, tuned thread count).
- `htre bench --in claims_1m` → prints lines/sec, end-to-end and check-only times, machine info. Save results to `docs/BENCHMARK.md`.
- **Accept:** 1M lines < 60 s end to end on my laptop (target < 15 s); results identical to the unoptimized run (diff/hash).

### Phase 6: Hot reload + temporal correctness demo (~2 h)
- `HotReloader`: watch a folder or take a CLI/API trigger; build the new registry in the background; atomic swap; log the version change.
- `htre reload-demo`: stream claims continuously (throttled), load the newest quarter mid-run, then print counters and per-version line counts.
- Concurrency tests: many reloads during a run; assert no dropped or duplicated lines and that old-quarter lines keep their version.
- **Accept:** in == out across reloads; Q-old lines unchanged before vs after; lines in the new quarter switch from NO_TABLE_VERSION to real results only after the swap.

### Phase 7: Smart rule editor backend (~3 h)
- Custom rule DSL (JSON, schema-validated). Example:
  `{ "id":"R-101", "when":{"hcpcs_in":["97110"], "units_gt":4, "claim_type":"PRA", "dos_from":"2025-04-01"}, "action":"FLAG", "message":"..." }`
- Versioning: every save creates `v<n>`; rules have draft/active status; history kept.
- Conflict & duplicate detection with **witness claims** (smallest concrete claim that triggers both rules),
  found by enumerating boundary values of each condition, so no SMT solver is needed. Also flags unreachable rules.
- Impact simulation: run a draft rule over `claims_small` (or a sample of 1M) → lines hit, claims hit, $ affected, examples.
- Plain-language → DSL: Gemini, then Ollama (`/api/generate`, JSON output), validated against the schema; on failure fall back to the template parser
  (patterns: "flag <code> above <n> units", "deny <code> with <code> unless modifier <m>", "from <date>").
- Custom rules run in the engine via `CustomRuleChecker`, compiled to plain predicates (no LLM at runtime).
- **Accept:** tests for DSL validation, versioning, conflict witnesses (with known conflicting pairs), impact numbers vs brute force;
  NL works with Ollama up and degrades gracefully with it down.

### Phase 8: Quarter Release Impact Analyzer + edge-case generator (~2.5 h)
- `htre diff --from 2025Q2 --to 2025Q3`: added/deleted PTP pairs, modifier indicator changes, MUE value and MAI changes, with counts.
  Cross-check counts against the CMS "Version Update Changes" files where available.
- `tools/edge_cases.py`: for each change, generate boundary claims and the expected outcome under both versions.
- Replay: run a sample of claims under both versions, report claims whose outcome changes, with examples and $ impact.
- Add generated edge cases to the expected-edit set and rerun metrics.
- **Accept:** diff report reproducible; generated edge cases pass on the engine; metrics updated in the report.

### Phase 9: UI (~2 h)
Single page served by Javalin: a home page, a sign-in with only a name (no accounts), and four views (redesigned from a Claude Design file, 2026-12-23):
1. **Stream**: start/stop a run, live counters (in/out, lines/sec), edits by type, a "load next quarter" button (hot reload live).
2. **Claim inspector**: look up a claim, show each line's result, rule_id, table_version and trace.
3. **Rule editor**: plain-language box → DSL preview → validate → conflicts with witness claims → impact simulation → publish (versioned).
4. **Release analyzer**: pick two quarters → diff summary, changed-outcome claims, edge cases.
- **Accept:** works on a fresh clone with one command; no console errors; usable for a 5-minute demo.

### Phase 10: Docs, disclosure, final verification (~1.5 h)
- README: what it is, setup, one-command data prep, run, bench, reload demo, UI, tests, results table (accuracy + throughput).
- `docs/AI_DISCLOSURE.md`: Claude (Claude Code) used for code generation; the Gemini and Ollama models for NL rule drafting; how outputs were
  verified (oracle, edge cases, tests).
- `docs/ARCHITECTURE.md` with a diagram (Mermaid). Final `BENCHMARK.md`. Updated ASSUMPTIONS.md and DATA.md.
- Fresh-clone dry run following the README exactly. Fix anything that breaks.
- A 5-minute demo script in `docs/DEMO.md`.
- **Accept:** fresh clone → README steps → everything runs; all tests green; final numbers in the README.

---

## 8. Definition of done (whole project)
- [x] 1M lines processed in < 60 s on a laptop, with the real checks, documented in BENCHMARK.md (the laptop run uses made-up tables of CMS size, because CMS blocks its network)
- [x] Precision/recall reported per edit type against an independent expected-edit set
- [x] Correct version per line by DOS; hot reload with in == out proven by tests and the demo
- [x] Modifier bypass and MAI handled per Section 3, with tests
- [x] Rule editor: NL → DSL, versioning, conflict witnesses, impact simulation (not yet tried with the real Gemini or Ollama models)
- [x] Release Impact Analyzer working on real consecutive quarters
- [x] README reproducible end to end; AI use disclosed; assumptions and data transformations documented

## 9. Current status
- Phase: **all phases done** (10 approved by chat, 2026-12-23). The web page was redesigned after that
- Last report: `docs/phases/PHASE-10.md`
- Open: a test of the rule editor with a real Gemini key and with a real Ollama model, and the AMA license question for the organizers
