# A 5-minute demo

It works on made-up data, so it needs no CMS files. All codes start with X or Y and mean nothing. With CMS data prepared, use the codes in brackets.

## Before you start

Build once:

```bash
cd engine

./gradlew installDist

cd ..
```

Start the page. `--demo` makes sure that it shows made-up data:

```bash
engine/build/install/htre/bin/htre serve --demo
```

Open http://localhost:8080. The home page explains the project in one screen. Select *Open engine*, type any name and select *Enter demo*. There is no
password and no account: the name is only shown in the corner.

Keep a second terminal open in the repo folder for the last step.

## 1. Load a quarter while claims run (90 seconds)

*Live stream*

1. Choose 20,000 lines per second and select *Start*. It runs for about 19 seconds.
2. Point at 2026Q2 under "Lines by quarter of service": **"No table version"**. The engine never lets a line pass without a table.
3. Select the amber button *Load 2026Q2 now*. The chart marks the moment.
4. The 2026Q2 lines now count as checked. The 2026Q1 lines do not change.
5. At the end, **lines in equals lines out**.

**Say:** "Each claim reads the tables once, and the swap is one step. So nothing stops, and nothing is lost."

## 2. Explain one result (60 seconds)

*Claim inspector*

1. Pick the example **PTP edit**. It shows the rule and the table version.
2. On the tab *Try your own claim*, check `X1001` and `X1002` on the same date (CMS: 97150 and 97110). The second line gets an edit.
3. Type modifier `59` on the second line and check again. Now it is **bypassed**, and the page says why.

**Say:** "Every result names its rule and table version, so an auditor can follow it."

## 3. Write a rule in plain language (90 seconds)

*Rule editor*

The editor has four steps: Describe, Review, Simulate, Publish.

1. Type `flag X4001 above 2 units` (CMS: `flag 97110 above 4 units`) and select *Draft rule*. Go through *Simulate* to *Publish* and select *Save and publish*.
2. Start a new rule and draft `deny X4001 to X4004 above 3 units for practitioners` (CMS: `deny 97110 to 97140 above 5 units for practitioners`).
3. *Review* finds a **conflict** and shows the smallest claim that triggers both rules.
4. *Simulate* it, to see the lines, claims and dollars before anyone publishes it.

**Say:** "We do not only warn about a conflict. We show a claim that proves it."

## 4. What does a new quarter change? (45 seconds)

*Release analyzer*

1. Compare 2026Q1 with 2026Q2 (CMS: 2026Q4 with 2027Q1).
2. On the tab *Effect on claims*, check the claims with both quarters, to see which ones get another result.
3. On the tab *Changed rules*, open a rule, to see claims at its edges before and after.

**Say:** "For 2027Q1 our list of changes is identical to all 12 lists that CMS publishes."

## 5. Speed (15 seconds)

In the second terminal:

```bash
engine/build/install/htre/bin/htre bench --made-up
```

It needs about 15 seconds, most of it for writing the test data. Start it before you talk about the release analyzer.

**Say:** "A million lines take well under a second on our laptop. The limit is 60."

## Questions you may get

| Question | Answer |
|---|---|
| Is this real data? | The page shows made-up data here. We also ran CMS tables with a million synthetic SynPUF claim lines. See [ACCURACY.md](ACCURACY.md) |
| How do you know it is right? | A second implementation, hand-written cases and the lists from CMS agree with it. They share our reading of the rules, which is in [ASSUMPTIONS.md](ASSUMPTIONS.md) |
| Does AI decide about claims? | No. It can only draft custom rules, and a person publishes them. See [AI_DISCLOSURE.md](AI_DISCLOSURE.md) |
| Why not run the CMS tables here? | CMS refuses downloads from some networks, and the code pair files have a license |
