## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Details are in the run's private notes (`skeptic-design-1/notes.md`), by section number.

### What I verified (with evidence)

- `prior-reports.sh` lists no earlier report (count=0).
- Design decision 1: checked against the lexer, the guard and the servers. The rule is sound, and I found no plain read that it
  newly refuses (section 4).
- Design decision 4: the bound and the equality with the pairwise result hold, with one wording correction (section 5).
- Import route: read from the route to the repository; the planned changes cover it (section 6).
- Layout repair: read and probed; the plan is incomplete there (sections 1 and 2).
- Public text rule: read every planning file in this folder; all use neutral words.
- Specs: compared the `read-only-sql-guard` and `request-name-limits` deltas with the main specs (request 4).

### Stated selection criterion

"One rule for all dialects of the shared guard; no per-dialect branch." and, for tests, "Tests at the cheapest level."

### Verdict: REFUTE

### Change Requests

1. Design decision 4 and task 2.6: extend them to `DashboardLayoutRepair` as described in section 7, item 1.
2. Design decision 3 and task 2.4: extend them to the two comparisons in section 7, item 2, or report those to the owner.
3. Design decision 2 and task 2.1: state the input of the layout id limit precisely and test it, as in section 7, item 3.
4. Spec delta for `read-only-sql-guard`: use a `MODIFIED` requirement, so the main spec holds one rule for column labels
   (section 7, item 4).

### Non-blocking notes

- One more spelling could be handled in the same helper; optional (section 4).
- "Exactly the former list" in decision 4 needs a word about the number type; the pairwise version in the test must use `Long`
  sums too (section 5).
- Keep the id limit out of every path that only reads a stored panel (`duplicateIdCheck` has several callers).
