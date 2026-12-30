## Evaluation Report — EVAL_CYCLES=2 (evaluation-4.md)

Reviewed commit: 8292767bb9c3d6f2ad2d3c3104793301d8df91e5 (merge of `main` at 74798d572). New since evaluation-3: D13 with V178, and two merges from main.
Raw output: `/home/matt/Development/helio/.concertino/runs/HEL-2276/evidence/.concertino/scratch/HEL-2276/`.

### Phase 1: Spec Review — PASS
- The owner's answer is built as written: one more read for each full 10,000 rows, sorted or filtered joint reads only; the filter check is remembered.
- Both merges: git's own merge plus one hand-made conflict (the HEL-1744 browser spec), which keeps main's matrix and this ticket's count of a joined insight. The
  second merge had no conflict. Nothing of either side is lost.
- Measurements as built (executor's figures, read, not repeated): 13.2 and 14.9 % of one processor for case (b), 11.7 and 13.1 % for case (a), each less the lower idle run; the stop line was 27 %.

### Phase 2: Code Review — PASS
- **Stale answers.** The mark (version, id of row 0) is read in one statement before the count. Checked in code and tests: previous release, delete, change in place with
  `raise`, second instance, write during the count, failed count. One gap is left and harmless: if the previous release writes rows into an EMPTY node during a count and they are then deleted, the
  mark is the old one again and an empty node keeps a wrong count.
- **The place among the 2.** Given back when weighing fails, when the budget refuses, and when the answer ends or is never read. A client that leaves during
  weighing is covered by the last case.
- **Prices.** Only Outputs on accessible pipelines reach the size query; foreign and unknown ones cost 1. The size is one backward index step per node.
- **Bucket.** Passing when full and going below zero is one atomic step, and the wait follows from the debt.
- **New table.** RLS forced with the four policies, granted to `helio_privileged`, foreign key with cascade; proven on the non-superuser migration run and on the RLS fixture. V178 is free on main.
- **Tests.** My run of 8 specs: 223 passed. Four deliberate faults (row id left out of the mark; every pipeline taken as accessible; place kept
  when weighing fails; no `raise` in the write): each fails the tests meant for it.
- **Full backend suite** (on e0ff54f62, log read): 16,954 passed, 1 failed, 27 canceled. `WideRowRunSameHashSpec`'s control measures processor time: 0.89 against 0.80 allowed.
  Not caused by this change: HEL-2309's suite shows the same test at 0.99 without it, and alone on this code it took 0.28 and 0.24 in my two runs. After the
  second merge `backend-merged` ran 135 tests, 0 failed.
- Other gate records on this commit, read: lint, typecheck, format, schemas, test-rules, scala-quality, frontend jest exit 0; `e2e-merged` 76 passed, 1 skipped.

### Phase 3: UI Review — PASS (sanity check only, as asked)
- Merged app, one dashboard: a table sorted by a person kept its sort after a run, and the new row stood first after 0.32 s, with one joint read and no console error.
- Over HTTP on 20,000 saved rows: 100 filtered reads (price 300) were answered and the next single read got `429` with `Retry-After: 5`. A second user's 200 filtered reads of the same Output cost 1 each.
- **Access, looked at twice.** On this dev server that second user was given the rows of the other user's Output. This is the local setup, not the change: the unchanged single
  routes `GET /api/outputs/:id` and `/rows` answer the stranger the same (`eval3/leak-out.txt`). They rely on row-level security, and the local database role is a superuser, which skips it. With real
  roles `SharedRunApiSpec` holds the opposite: a foreign Output is `404`, byte for byte as its single request, also after a grant is taken away (it passed in my run). So a local server
  can't show access to Outputs; the earlier live checks in evaluation-2 were of a pipeline read and the stream, which check access in the code.
- The other browser phases were not repeated.

### Overall: PASS

### Non-blocking Suggestions
- `design.md`, "For HEL-2258", item 4 is not true to the code: the test "be fresh when one saved row changes in place" does NOT go through the write function. It changes the row
  with SQL and calls `raise` itself, so it stays green if HEL-2258's write forgets the call. The tests that would notice are "give them a new version every time, and roll it back with them" and
  "be raised by a run, and by the backfill of an Output added later" (both fail without `raise`). Correct the line before HEL-2258 starts. Items 1, 2, 3 and 5 are right.
- Report `WideRowRunSameHashSpec`'s control as a flake: two lanes in two days.
