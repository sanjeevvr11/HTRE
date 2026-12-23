# Assumptions

Checked against CMS documents on 2026-12-23. "Status" says what the source supports, not just what we chose.

| ID | Assumption | Status | Configurable |
|---|---|---|---|
| A-01 | "Same beneficiary, provider and date" means the same claim, provider and date | Our simplification | No |
| A-02 | A PTP edit still applies on its deletion date (`dos <= deletion_date`) | **Changed**: the PTP files show this | `ptp.deletion_date_inclusive` in `config/engine.yaml` |
| A-03 | Modifier indicator 9 never fires | Confirmed | No |
| A-04 | An NCCI-associated modifier on either code bypasses an indicator 1 edit | Confirmed | `ptp.modifier_scope` in `config/engine.yaml` |
| A-05 | MAI 2 and 3 sum units over the same claim, provider, date and code | Method confirmed, claim scope is our simplification | No |
| A-06 | The date of service is the claim from-date | Confirmed as the only choice SynPUF allows | No |
| A-07 | The same anatomic modifier on both codes does not bypass an edit by itself | **New rule from CMS**, not in CLAUDE.md section 3.2 | `ptp.same_anatomic_modifier_blocks_bypass` |
| A-08 | 59 and X{EPSU} are ignored on E&M codes and 77427 | **New rule from CMS**, not in CLAUDE.md section 3.2 | `ptp.ignore_59_x_on_em` |
| A-09 | A quarter's PTP table needs only the edits that can apply in that quarter | Follows from CLAUDE.md section 3.4 | No |
| A-10 | If several lines have the column 1 code, one of them without a bypass is enough to fire the edit | Our reading, CMS does not say | No |
| A-11 | PTP and MUE are checked independently, so a line denied by a PTP edit still counts its units for the MUE | Our reading, CMS does not say | No |
| A-12 | Custom rules run next to the CMS checks and never replace them | Our choice, the problem statement does not say | No |
| A-13 | Two quarters are compared by the rules active in them, and claims are replayed with moved dates | Our choice | No |

## A-01: pairs are matched inside one claim

- **Source:** the [NCCI FAQ library][faq] says edits apply to services "reported by the same provider/supplier for
  the same beneficiary on the same date of service". The [Claims Processing Manual, Chapter 23][c23], section 20.9.1.1,
  is more exact: "same beneficiary, same NPI, and same date of service".
- **Difference:** CMS does not limit this to one claim. We do, so that claims can be processed in parallel.
- **Size of the gap:** in SynPUF Sample 1 Carrier, about 1,660 of 4.74 million combinations of beneficiary, first-line
  provider and date (0.04%) appear on more than one claim.
- **Provider is per line:** Carrier claims carry an NPI on each line, and 6,191 of 4.74 million claims (0.13%) name more
  than one. The engine must compare the line's provider, not only the claim ID.

## A-02: the deletion date is the last active day

This changes the original rule in CLAUDE.md, which was `dos < deletion_date`.

- **The CMS text is ambiguous:** the [NCCI FAQ library][faq] says an edit and its indicator "are active between the effective
  date and termination date", without saying whether the last day counts.
- **The files settle it:** in all 40 PTP files, every deletion date that differs from the effective date is the last day of a
  quarter (`1231`, `0331`, `0630` or `0930`). New edits start on the first day of a quarter.
- **Cross-check:** with `dos <= deletion_date`, comparing the 2026Q4 and 2027Q1 tables gives exactly the pairs in CMS's own
  2027Q1 lists of additions, deletions and indicator changes, for both PRA and OPH.
- **Effect:** the old rule would have missed deleted edits on the last day of their final quarter.

## A-03: modifier indicator 9

- **Source:** the [Policy Manual, Chapter I][ch1] says 9 "is used for all code pairs that have a deletion date that is the
  same as the effective date". The [FAQ library][faq] says such an edit is not active.
- **In the files:** this holds for every row. All rows with indicator 9 have equal dates, and all rows with equal dates have 9.
  Because of A-02, the engine must skip these rows by indicator. The date check alone would make them active for one day.

## A-04: which code carries the modifier

- **Source:** [MLN1783722][m59] says "We allow modifiers 59, XE, XP, XS, or XU on Column 1 or Column 2 codes". This has
  applied to dates of service since July 1, 2019 ([CR 11168][cr]).
- **All NCCI modifiers:** the [Claims Processing Manual, Chapter 23][c23], section 20.9.1.1, says an indicator 1 edit may be
  bypassed if an NCCI PTP-associated modifier "is appropriately appended to one of the codes". The same section gives the
  modifier list in `config/ncci_modifiers.yaml` and says other modifiers never bypass an edit.
- **Not modelled:** whether the modifier is clinically appropriate. Real claims review would check that.

## A-05: summing units

- **Source:** the [FAQ library][faq] says that for a date of service MUE, "all UOS for the HCPCS/CPT code reported by the same
  provider/supplier for the same beneficiary for the same date of service are summed", and that if the sum is over the
  MUE value, "all UOS for the code on the current claim are denied". This matches flagging every line in the group.
- **Difference:** CMS sums over every claim for that date. We sum within one claim, as in A-01.
- **MAI 1:** the [Policy Manual][ch1] confirms the line check: "If the UOS exceed the MUE value, all UOS on that claim line
  are denied".

## A-06: date of service

- **Source:** the [DE-SynPUF codebook][codebook] lists only claim-level dates, `CLM_FROM_DT` and `CLM_THRU_DT`. It has no
  line dates, modifiers or units.
- **Effect:** 5.2% of Carrier claims and 12.1% of Outpatient claims span more than one day. All their lines get the from-date.

## A-07: the same anatomic modifier on both codes

- **Source:** the [Claims Processing Manual, Chapter 23][c23], section 20.9.1.1: "If the 2 codes of a code pair edit have the
  same NCCI PTP-associated anatomic modifier, the edit will not be bypassed unless an additional NCCI PTP-associated
  modifier is appended to 1 of the codes".
- **Example:** LT on both codes still fires. LT on one and RT on the other, or LT on both plus 59 on one, is bypassed.
- **Status:** the default is on, because CMS states it plainly.

## A-08: 59 and X{EPSU} on E&M codes

- **Source:** the same section says 59, XE, XP, XS and XU "shall not be used" with 77427 or Evaluation & Management
  services, and that the contractor "must process the claim as if the modifier were not present".
- **Our reading:** E&M means CPT 99202 to 99499. CMS does not give a code range there, so this range is our choice.
- **Status:** the default is on.
- **Per line:** the modifiers are dropped only on the E&M or 77427 line. 59 on the other code of the pair still bypasses the edit.

## A-09: rows left out of the PTP snapshots

- **Reason:** a claim line only ever uses the table of the quarter that contains its date of service. A row that was deleted before that
  quarter, or starts after it, can never fire there. About 30% of the PRA rows are like this.
- **What is dropped:** those rows, and rows with modifier indicator 9 (A-03). A row deleted on a day inside the quarter is kept, whatever
  `ptp.deletion_date_inclusive` says.
- **Effect:** results are the same, with less memory. The trace cannot say "this pair had an edit, but it was deleted in 2019".

## A-10: several lines with the column 1 code

- **Question:** the column 1 code is on two lines, one with a bypassing modifier and one without. Does the edit fire on the column 2 line?
- **Our choice:** yes. The column 2 line is compared with each column 1 line, and it is flagged if any of those pairs is not bypassed.
- **Reason:** take RT and LT lines of the column 1 code, and an RT line of the column 2 code. The LT line would bypass the edit, but the two services on the
  right side still overlap, which is what the edit is about (A-07).
- **Each column 2 line is judged alone,** by its own modifiers. The same rule is reported once per line.

## A-11: PTP and MUE do not affect each other

- **Our choice:** both checks see every line as billed. A line can have a PTP edit and an MUE edit at once.
- **Reason:** the engine reports flags, not payments, so no line is removed before the next check. This also keeps the result independent
  of the order of the checks.

## A-12: custom rules next to the CMS checks

The problem statement does not define these points, so they are our choices.

- **Independent checks:** a custom rule sees every line as billed, whatever the PTP and MUE checks found. All matching rules fire.
- **Missing tables:** custom rules also run on a line whose quarter is not loaded. The line keeps the result `NO_TABLE_VERSION`, so a custom edit never
  hides that the CMS checks did not run.
- **DENY and FLAG** are recommendations in the `detail` text. The result is `EDIT` in both cases, because the engine does not decide payment.
- **"Together with another code"** (`with_hcpcs_in`) means another line with the same claim, provider and date of service, as in A-01.
- **"Unless modifier 59"** looks at the line that the rule would hit, not at the other line of the pair.
- **`table_version` is null** for custom edits. Their version is in the rule ID, such as `CUSTOM:R-101@v2`.

## A-13: comparing two quarters

- **What counts as a change:** a pair gains, loses or changes its modifier indicator, or a code gains, loses or changes its MUE value or MAI. A changed rationale
  text does not count, because it never changes a result.
- **Which day is compared:** CMS edits start and end only at quarter edges (`docs/DATA.md`), so any day of a quarter gives the same rules.
- **Replaying claims:** each claim is checked twice, with its dates moved into the older and into the newer quarter. Lines on the same day stay together and
  lines on different days stay apart. This shows what the new rules would do to the same work, whatever date the claim had.
- **Paid amounts** are the SynPUF payments of the changed lines. They show the size of the effect and are not a savings estimate.

[faq]: https://www.cms.gov/medicare/coding-billing/national-correct-coding-initiative-ncci-edits/medicare-ncci-faq-library
[ch1]: https://www.cms.gov/files/document/01-chapter1-ncci-medicare-policy-manual-2026-final.pdf
[m59]: https://www.cms.gov/files/document/mln1783722-proper-use-modifiers-59-xe-xp-xs-xu.pdf
[cr]: https://www.cms.gov/regulations-and-guidance/guidance/transmittals/2019downloads/r2259otn.pdf
[c23]: https://www.cms.gov/manuals/downloads/clm104c23.pdf
[codebook]: https://www.cms.gov/files/document/de-10-codebook.pdf-0
