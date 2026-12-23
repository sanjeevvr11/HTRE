## Phase 9 — UI — DONE

### What was built
- `htre serve`: a web page with four tabs, and the JSON API behind it.
- **Stream:** start and stop a run, live counters and speed, edits by type, lines by quarter, and a button that loads the next quarter while claims run.
- **Claim inspector:** look up a claim or type your own, and see the result, rule, table version and trace of every line.
- **Rule editor:** plain language to a draft, checks with witness claims, simulation, then save and publish. A published rule also applies to a running stream.
- **Release analyzer:** what changes between two quarters, which claims get another result, and the edge-case claims of each changed rule.
- Made-up tables and 150,000 made-up claims, so that the page works on a fresh clone without the CMS files. The page says so in a banner.

### Files added/changed (key ones only)
- `engine/src/main/java/htre/api/`: `App`, `Server`, `Workspace`, `StreamRun`, `DemoData`
- `engine/src/main/java/htre/cli/ServeCommand.java`
- `engine/src/test/java/htre/api/ServerTest.java`
- `ui/`: plain HTML, CSS and JavaScript, with no build step and nothing loaded from other websites

### Acceptance checks
- **One command:** a copy of the repo without any data started the page with the command below.
- **No console errors:** a scripted Chromium walk through all four tabs had none, with CMS data and with made-up data.
- **Tests:** all 304 Java and 96 Python tests pass. The 7 new ones talk to a running server.
- **Nothing else changed:** the 1M-line output has the same hash as before, `accuracy.py` says `Everything matches.`, and `reload-demo` finds 0 wrong lines.

### Decisions & assumptions made (also logged in docs/ASSUMPTIONS.md)
- No new domain assumptions.
- The server only answers this computer and refuses requests from other websites, because it has no login.
- "Reset tables" goes back to the quarters from the start, so that the live load can be shown again. It keeps the custom rules.

### Known gaps / risks carried forward
- The browser walk is not part of the test suite. It was only run in Chromium.
- The speed in the Stream tab includes the limit you choose. `htre bench` measures the real one.
- From before: the laptop benchmark and a test with a real Ollama model are open, the repo is public, and the AMA license question for the organizers is open.

### Test it locally (copy-paste, from repo root)
```bash
git pull
(cd engine && ./gradlew build installDist)
(cd engine && ./gradlew run --args="serve")
```
Open http://localhost:8080, and stop with Ctrl+C. On Windows, use WSL, or `.\gradlew.bat` in place of `./gradlew`.

### Expected output
- `BUILD SUCCESSFUL` with 304 Java tests
- `open http://localhost:8080 (stop with Ctrl+C)`
- Stream tab: press Start, then the button that loads the next quarter. Lines of that quarter move from "No table version" to "Checked", and at the end lines in equals lines out.

### Next phase preview
Phase 10 is the final docs, the AI disclosure, a demo script and a dry run from a fresh clone. Not started.
