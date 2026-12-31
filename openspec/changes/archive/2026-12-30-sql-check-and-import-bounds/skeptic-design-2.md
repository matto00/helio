## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Details are in the run's private notes (`skeptic-design-2/notes.md`).

### What I verified (with evidence)

- `prior-reports.sh`: count=1. I read the report and its private notes in full.
- Design decision 1: compared with the guard and the lexer in the worktree (the guard is identical to main). Sound.
- Design decisions 2 to 4: compared with the import, layout write, layout repair, proposal and output-control code. The planned
  places cover every caller I found, and the limit stays out of paths that only read a stored panel.
- Specs: compared the `read-only-sql-guard` delta with the main spec; only the column-label clause and two scenarios differ.
  `openspec validate --strict` passes. The main specs for layout validation and layout repair need no delta.
- Existing tests that read the layout messages check only parts the plan keeps.
- Public text rule: read every planning file in this folder; all use neutral words.

### Stated selection criterion

"One rule for all dialects of the shared guard; no per-dialect branch." and, for tests, "Tests at the cheapest level."

### Prior change requests

- skeptic-design-1.md #1: "Design decision 4 and task 2.6: extend them to `DashboardLayoutRepair` as described in section 7, item 1." —
  RESOLVED (decision 4: "`DashboardLayoutRepair` uses the same bounded message (ten problems shown), and `LayoutValidator.describe`
  shortens a long id"; task 2.7)
- skeptic-design-1.md #2: "Design decision 3 and task 2.4: extend them to the two comparisons in section 7, item 2, or report those to the owner." —
  RESOLVED (decision 3: "looks items up by panel id (its completeness and moved-item checks)"; task 2.7)
- skeptic-design-1.md #3: "Design decision 2 and task 2.1: state the input of the layout id limit precisely and test it, as in section 7, item 3." —
  RESOLVED (decision 2: "over the trimmed ids of all breakpoints together"; task 2.3 with its test for padded ids; the
  `request-name-limits` delta)
- skeptic-design-1.md #4: "Spec delta for `read-only-sql-guard`: use a `MODIFIED` requirement, so the main spec holds one rule for column labels
  (section 7, item 4)." — RESOLVED (the delta is `MODIFIED`, and the clause now reads "as the grammar reads it")

### Criterion drift

Unchanged.

### Verdict: CONFIRM

### Non-blocking notes

- In the `read-only-sql-guard` delta, "directly preceded by the keyword `AS` that introduces it" would be more exact, in the words
  of design decision 1.
- Task 2.7: test the size of the message with a long id, not only its wording.
- Task 2.7: build the lookup for the completeness check from the items of live panels only.
