# Custom rules

A custom rule flags claim lines that the CMS tables do not cover. Rules are written as JSON, or drafted from plain language.

## Format

```json
{
  "id": "R-101",
  "when": {"hcpcs_in": ["97110"], "units_gt": 4, "claim_type": "PRA", "dos_from": "2026-04-01"},
  "action": "FLAG",
  "message": "More than 4 units of therapeutic exercise"
}
```

`id`, `when`, `action` (`FLAG` or `DENY`) and `message` are required. A line is hit if it meets **all** conditions in `when`, which needs at least one:

| Condition | The line is hit if |
|---|---|
| `hcpcs_in` | its code is in the list. Ranges such as `99202-99215` are allowed |
| `with_hcpcs_in` | another line of the same claim, provider and date of service has one of these codes |
| `units_gt`, `units_lt` | it has more, or fewer, units than this |
| `modifiers_any` | it has at least one of these modifiers |
| `modifiers_none` | it has none of these modifiers |
| `claim_type` | it is `PRA` (practitioner) or `OPH` (outpatient hospital) |
| `dos_from`, `dos_to` | its date of service is on or after, or on or before, this day |

A misspelled or unknown field is an error. How custom rules work next to the CMS checks is in [A-12](ASSUMPTIONS.md).

## Versions

Every save adds a version (`v1`, `v2`, …) and never changes an old one. A new version is a draft. Publishing makes it active and retires the version that was
active before. You can publish an old version again. Rules are kept in `data/rules/`, one file per rule, with every version and change.

## Checks

`htre rules check` compares the rules in pairs, using the active version of each rule or the latest draft. It also runs after every save.

| Finding | Meaning |
|---|---|
| `CONFLICT` | both rules hit the same line, and one says FLAG and the other DENY |
| `DUPLICATE` | both hit exactly the same lines, with the same action |
| `COVERED` | the other rule already hits every line of this rule |
| `OVERLAP` | both hit some lines, with the same action |
| `UNREACHABLE` | no line can ever meet the conditions |

Each finding about two rules comes with a **witness claim**: the smallest claim on which both rules hit line 1. It is found by trying the boundary values
of the conditions, and then it is checked with the same code that runs in the engine.

## Plain language

`htre rules draft "TEXT"` asks a local [Ollama](https://ollama.com) model (`config/engine.yaml`). The answer must follow the rule format. It is also
compared with the request: the codes must be the same, and every modifier, unit limit and year must be in the text. If Ollama is not running or its draft is
rejected, a parser for fixed phrases takes over:

- `flag 97110 above 4 units`, also `over`, `more than`, `at least`, `below`, `under`, `up to`
- `deny 97140 with 97530 unless modifier 59`
- `with modifier LT`, `for practitioners`, `for outpatient hospitals`
- `from April 1, 2026`, `after`, `until`, `before`, also with dates such as `2026-04-01`

It refuses a request with words it does not know. The result is always a draft, so a person must publish it. No model is used while claims are processed.
A changed meaning, such as "above" read as "below", can pass these checks, so read the draft before you publish it.

## Commands

| Command | What it does |
|---|---|
| `htre rules draft "TEXT" [--id ID]` | drafts and saves a rule. With `--id`, it becomes a new version of that rule |
| `htre rules save FILE` | saves a rule from a JSON file |
| `htre rules list`, `htre rules show ID` | show all rules, or every version of one |
| `htre rules check [ID]` | runs the checks above |
| `htre rules simulate ID --in FILE [--version N]` | lines and claims hit, amount paid for them, and examples |
| `htre rules publish ID [--version N]`, `htre rules retire ID` | switch a version on, or the rule off |
