# Benchmark

**1,000,002 claim lines take about 1.6 s in a new process, and about 3.2 s from start to finish of the program, with Java startup and loading the tables.** The limit is
60 s. This is our 4-core cloud container with the CMS tables. The team laptop takes 0.42 s in a new process with made-up data of the same size, tables already loaded.

## What is measured

`htre bench` runs the same code as `htre run` and always does the real PTP and MUE checks.

| Number | Includes | Leaves out |
|---|---|---|
| End to end | Reading and parsing the file, checking every line, writing every JSON result to disk | Loading the tables |
| Since the program started | All of that for the first run, plus Java startup and loading the tables | Nothing |
| Checks only | PTP and MUE checks on claims already in memory. Results are counted | Reading, parsing and writing |

It also stops with an error if a run loses a line or writes different results than the first run.

## Results on 2026-12-23

- **Machine:** cloud container, Intel Xeon at 2.10 GHz, 4 logical cores, Linux, Java 21, 3.6 GB heap
- **Input:** `claims_1m.tsv`, 75.1 MB, 1,000,002 lines in 414,143 claims, with 2026Q1 to 2026Q4 loaded (16 tables)
- **Found:** 82,417 PTP edits, 114,237 MUE edits and 15,981 bypasses

| 4 threads, 7 runs | First run | Median | Median lines per second |
|---|---:|---:|---:|
| End to end | 1.22 s | 0.48 s | 2.07 million |
| Checks only | 0.21 s | 0.17 s | 5.73 million |

From program start to the last result of the first run: 2.75 s, of which 1.20 s is loading the tables.

| Threads (5 runs each) | End to end, median | Checks only, median |
|---:|---:|---:|
| 1 | 1.49 s | 0.74 s |
| 2 | 0.77 s | 0.38 s |
| 3 | 0.51 s | 0.27 s |
| 4 | 0.43 s | 0.17 s |
| 8 | 0.52 s | 0.20 s |

One thread per core is best, which is the default (`threads: 0` in `config/engine.yaml`). Times vary by about 10 to 20% between runs.
Memory is not a limit: a 1 GB heap gives the same speed.

## On the laptop, with made-up data

CMS refuses downloads from the laptop's network, so this is `htre bench --made-up`, described below. Measured on 2026-12-23.

- **Machine:** Apple M4 Pro, 12 logical cores, macOS, Java 21, 6.4 GB heap
- **Input:** 1,000,000 made-up lines, 58.6 MB, with four quarters loaded (16 tables in 0.26 to 0.33 s)

Five runs, each in a new process (12 threads). This is the number to quote:

| | Fastest | Median | Slowest | Median lines per second |
|---|---:|---:|---:|---:|
| End to end | 0.36 s | 0.42 s | 0.58 s | 2.40 million |
| Checks only | 0.06 s | 0.06 s | 0.06 s | 16.8 million |

An earlier measurement with five runs in one process shows how much faster it gets once Java has warmed up:

| 12 threads, 5 runs | First run | Median | Median lines per second |
|---|---:|---:|---:|
| End to end | 0.50 s | 0.15 s | 6.72 million |
| Checks only | 0.07 s | 0.06 s | 16.5 million |

Every run read and wrote 1,000,000 lines, and the results have the same SHA-256 (`78c78558…`) as on the cloud container. These times come from the program's own timer.

## Without the CMS files

`htre bench --made-up` measures the same steps on made-up data, for machines that cannot get the CMS files. It writes 1.73 million practitioner and
1.4 million hospital code pairs per quarter, 15,000 unit limits and 1,000,000 claim lines to a temporary folder. The sizes are those of the CMS tables, and
the codes and edits are random. Always report such a number as made-up data. It says nothing about accuracy.

Both kinds on the same cloud container, one after the other, 4 threads, 5 runs:

| Data | End to end, median | Checks only, median | PTP and MUE edits |
|---|---:|---:|---:|
| Made up | 0.58 s | 0.30 s | 104,250 and 135,556 |
| CMS tables, `claims_1m.tsv` | 0.60 s | 0.29 s | 82,417 and 114,237 |

## Checked from outside the program

Measured again on 2026-12-23, because one good run proves little. Every run was a new process on the same kind of cloud container, with four quarters loaded.

| | Runs | Fastest | Median | Slowest |
|---|---:|---:|---:|---:|
| `htre`'s own timer: read, check, write | 20 | 1.09 s | 1.6 s | 2.01 s |
| Wall-clock time of the whole `htre run`, timed by the shell | 12 | 2.33 s | 3.2 s | 7.08 s |
| The same, with an empty file cache and the results flushed to disk | 3 | 3.79 s | 3.89 s | 4.01 s |

- **The 1.22 s and 2.75 s above are real, but on the fast side.** The container shares its processors, so times vary. The slowest run was the first one after the machine started.
- **Nothing is skipped.** A separate Python script paired every input line with its result: 1,000,002 different lines, in the same order, none missing or added. The oracle, which needs
  41 s for the same file, finds the same 196,654 edits.
- **Not every line has tables.** 99,338 lines have a date outside the four quarters, so they are read, looked up and reported as `NO_TABLE_VERSION`. With all five quarters only 19,030 are left,
  and a run takes about 15% longer.
- **One thread alone** needs 2.44 s for the same work, with identical output. That is about 5,000 processor cycles per line.

## What made it faster

| `htre run`, first run, 4 threads | Time |
|---|---:|
| Before (Phase 3) | 2.0 to 2.1 s |
| After | 1.4 to 1.5 s |

- **Parsing moved to the worker threads.** Before, one thread split every row into strings and the others waited for it. Now that thread only cuts the file into chunks
  of whole claims.
- **Rows are parsed from bytes,** without a string per column.
- **Same results:** the output for `claims_1m` is byte-identical before and after, with four quarters (SHA-256 `b97621a9…`) and with five quarters and the trace.

Profiling now shows the PTP table lookup as the largest part, about a third of the time. We stopped there: more speed would need more complex code and the target is
already met many times over. The engine still creates small objects per line. Avoiding them was in the plan, but they are not where the time goes.

## Run it again

```bash
(cd engine && ./gradlew installDist)
engine/build/install/htre/bin/htre bench --in data/claims/claims_1m.tsv
```
