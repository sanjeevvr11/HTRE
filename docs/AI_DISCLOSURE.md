# Use of AI

## While building

- **Claude (Claude Opus 5.6, in Claude Code) wrote almost all of this repository:** the Java and Python code, the tests, the web page and these documents.
  Each such commit has a `Co-Authored-By: Claude` line, whoever is named as its author.
- **Claude Design made the look of the web page.** The team edited the design there, and Claude Code built the page from it.
- **Claude (Claude Code) drafted the pitch deck and its speaker notes,** and the team edited them.
- **ChatGPT reviewed the slides** and suggested changes. The team decides which ones to use.
- **The team** provided the brief in [CLAUDE.md](../CLAUDE.md), made the decisions about scope, data and process, approved each pair of phases, and ran the build, tests and
  benchmark on its own laptop.
- **The answer key also comes from AI.** `tools/oracle.py` was written by Claude in a separate session that got only the written rules and did not open the
  engine's code. This catches coding mistakes. It does not catch a rule that both sessions read wrongly.

## While running

- **No AI checks claims.** Every edit comes from the CMS tables or from a published custom rule, and the same input always gives the same result.
- **The rule editor can use a language model** to turn a sentence into a draft rule. It tries `gemini-3.8-flash` from Google first, then `qwen2.5:7b-instruct` in a local
  [Ollama](https://ollama.com), and then a parser for fixed phrases, which is not AI.
- **Gemini is off unless a key is set.** With a key, the text of the request goes to Google, which may use it to improve its products on the free tier. Claims, tables and other
  rules are never sent. Without a key, nothing leaves the computer.
- **A draft is checked** against the rule format and against the words of the request. A person reads it and publishes it.
- **Not tested with the real models:** the tests use a stand-in server that answers like Gemini and Ollama. The real Gemini service accepted the form of our request, but we had no key to
  get an answer from it. We have not measured how good the drafts of either model are.

## How the results were checked

| Check | Result on 2026-12-23 |
|---|---|
| Engine against the oracle on 1,000,002 lines with CMS tables | 215,129 edits, no difference |
| 75 hand-worked edge cases, never taken from engine output | All right |
| 276,576 generated edge cases for rules that changed in 2027Q1 | All right |
| Changes in 2027Q1 against 12 lists published by CMS, which no AI wrote | Identical |
| Unit and integration tests | All pass |

The CMS lists check how we read the tables. How we read the CMS rules is written down with sources in [ASSUMPTIONS.md](ASSUMPTIONS.md), so that people can check it.
