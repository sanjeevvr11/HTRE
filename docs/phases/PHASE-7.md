## Phase 7 — Smart rule editor backend — DONE

### What was built
- **Custom rules** in JSON, checked strictly, with every version and change kept.
- **Checks between rules:** conflicts, duplicates, covered rules, overlaps and rules that can never fire. Each pair comes with the smallest claim that triggers both.
- **Impact simulation** of a draft: lines and claims hit, amount paid, and examples.
- **Plain language to rule** with a local Ollama model, or with fixed phrases if there is none.
- **Active rules run in the engine** next to the PTP and MUE checks, as plain comparisons without a language model.

### Files added/changed (key ones only)
- `engine/src/main/java/htre/rules/`: `RuleJson`, `RuleStore`, `CompiledRule`, `WitnessFinder`, `RuleAnalyzer`, `ImpactSimulator`
- `engine/src/main/java/htre/rules/draft/`: `RuleDrafter`, `OllamaClient`, `TemplateDrafter`
- `engine/src/main/java/htre/engine/CustomRuleChecker.java`, `engine/src/main/java/htre/cli/RulesCommand.java`
- `docs/RULES.md`: the format and all commands

### Acceptance checks
- **Witness claims:** known pairs give the expected finding. For 400 random rule pairs, the finder also agrees with trying every claim of a small world, on whether a
  witness exists and on its smallest number of lines.
- **Impact numbers:** they match counting by hand on 3,000 random claims. On `claims_1m`, "flag 97110 above 4 units" hits 769 lines of 733 claims, $30,425.63 paid,
  and a separate count with `awk` gives the same.
- **Ollama down:** the fixed phrases take over, and the output says so.
- **Ollama up:** tested only with a stand-in server that answers in the format of Ollama's API, including wrong, invented and late answers.
- **No side effects:** without active rules, `claims_1m` gives the same SHA-256 as before.
- **Tests:** all 288 Java and 84 Python tests pass, and `tools/accuracy.py` says "Everything matches."

### Decisions & assumptions made (also logged in docs/ASSUMPTIONS.md)
- **A-12** lists how custom rules work next to the CMS checks. The main one: a line without loaded tables stays `NO_TABLE_VERSION`, even if a custom rule hits it.
- **A conflict does not block publishing.** It is shown with its witness claim, and the person decides.
- **The accuracy check leaves custom rules out,** because its answer key covers only the CMS rules.

### Known gaps / risks carried forward
- **No test with a real model yet.** Ollama cannot run in the cloud container, so please try it once on the laptop with the steps below.
- The checks on a model's draft do not catch every change of meaning, so a person must read it before publishing.
- Rules are compared with each other, not with the CMS tables.
- From before: the laptop benchmark is not measured yet, the repo is public, and the AMA license question for the organizers is open.

### Test it locally (copy-paste, from repo root)
```bash
git pull
(cd engine && ./gradlew build installDist)
engine/build/install/htre/bin/htre rules draft "flag 97110 above 4 units"
engine/build/install/htre/bin/htre rules draft "deny 97110 to 97140 above 5 units for practitioners"
engine/build/install/htre/bin/htre rules simulate R-101 --in data/claims/claims_1m.tsv
engine/build/install/htre/bin/htre rules publish R-101
engine/build/install/htre/bin/htre run --in data/claims/claims_small.tsv --out data/claims/results_small.jsonl
engine/build/install/htre/bin/htre rules retire R-101
```
On Windows, use WSL, or `.\gradlew.bat` and `engine\build\install\htre\bin\htre.bat`.

To try it with a real model, install Ollama from https://ollama.com/download, then:
```bash
ollama pull qwen2.5:7b-instruct
engine/build/install/htre/bin/htre rules draft "please watch physicians who bill 97110 with at least 5 units"
```

### Expected output
- `BUILD SUCCESSFUL` with 288 Java tests
- `saved as R-101 v1, DRAFT`, and for the second rule `CONFLICT: R-102 says DENY and R-101 says FLAG` with a claim of 97110 and 6 units
- `lines hit:  769`, `claims hit: 733` and `$30,425.63`
- `custom rules: [CUSTOM:R-101@v1]` in the run
- With the model: `drafted by OLLAMA`. The first answer can take a while, because the model has to load.

### Next phase preview
Phase 8 is the Quarter Release Impact Analyzer with generated edge cases, and Phase 9 is the UI. Not started.
