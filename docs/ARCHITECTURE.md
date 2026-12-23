# Architecture

```mermaid
flowchart LR
  subgraph prepare["Prepare once (Python and Java)"]
    CMS["CMS files<br/>PTP and MUE"] -->|"htre tables build"| SNAP["Table files<br/>one per version"]
    SYN["DE-SynPUF claims"] -->|"prep_claims, gen_claims"| TSV["Claim file"]
  end
  subgraph engine["Engine (Java)"]
    READ["Reader<br/>cuts chunks of whole claims"] --> WORK["Workers<br/>parse and check"]
    WORK --> WRITE["Writer<br/>keeps the input order"]
    HOLD["RegistryHolder<br/>current tables and rules"] -->|"read once per claim"| WORK
    RELOAD["HotReloader<br/>background thread"] -->|"one atomic swap"| HOLD
    EDITOR["Rule editor<br/>publish or retire"] -->|"one atomic swap"| HOLD
  end
  SNAP --> RELOAD
  SNAP -->|"at start"| HOLD
  TSV --> READ
  WRITE --> OUT["One JSON result<br/>per line"]
  MODELS["Gemini or Ollama<br/>optional"] -->|"drafts only"| EDITOR
  OUT --> METRICS["metrics.py"]
  ORACLE["oracle.py<br/>second implementation"] --> METRICS
```

## How a claim is checked

1. **Reading:** one thread cuts the file into chunks and never splits a claim. Worker threads parse the rows, so parsing runs in parallel too.
2. **Tables:** the worker reads the current registry once per claim. For each line it picks the tables of the claim type and of the quarter that contains the date of
   service. If that quarter is not loaded, the line gets `NO_TABLE_VERSION`.
3. **Code pairs:** codes with the same provider and date are looked up in both directions. A match can be bypassed by a modifier, or it flags the column 2 line.
4. **Unit limits:** units are compared per line (MAI 1), or added up per code, provider and date (MAI 2 and 3).
5. **Custom rules:** the active rules run as plain Java conditions.
6. **Writing:** results are written in input order, with the rule ID and table version of each edit.

## Why it is fast

- **Codes are numbers.** A five-character code fits in an `int`, and a code pair in a `long`. A pair is found with one hash lookup among about 1.7 million.
- **Each table holds only the edits of its quarter.** That is a third less than the CMS files.
- **No locks while checking.** Tables never change after they are loaded.

## Why a reload is safe

`VersionRegistry` cannot be changed. A reload builds a new one in the background, with the old tables and the new quarter, and then replaces the reference in one
step. A claim that already started keeps the registry it had. So no claim sees half a quarter, and older quarters keep their results. Custom rules sit in the
same registry and are swapped in the same way.

## Where the code is

| Package in `engine/src/main/java/htre/` | Job |
|---|---|
| `model` | Claims, codes, modifiers, quarters, results |
| `tables` | Reads CMS files, writes and reads the table files |
| `store` | The registry and its holder |
| `engine` | PTP, MUE and custom rule checks |
| `stream` | Reader, workers, writer, counters |
| `reload` | Loads a quarter in the background |
| `rules` | Custom rules: format, versions, conflicts with witness claims, simulation, drafts from text |
| `release` | Compares quarters, replays claims, builds edge-case claims |
| `api` | Web server and the page's data |
| `cli` | The `htre` commands |

The Python code in `tools/` prepares the data and measures accuracy. `oracle.py` applies the same written rules with its own code and its own table reader.
The web page in `ui/` is plain HTML, CSS and JavaScript, without a build step. It loads nothing from the internet: its fonts are in `ui/fonts/`.

## Limits

- Pairs and units are compared within one claim, while CMS looks at all claims of a day ([A-01 and A-05](ASSUMPTIONS.md)).
- One process on one machine. Claims are independent, so a file could be split over several machines.
- The web server has no login and only answers the computer it runs on. The name typed on the first screen is only shown, not checked.
