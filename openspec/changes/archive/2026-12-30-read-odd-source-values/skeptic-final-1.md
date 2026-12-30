## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `aaba594df6aa57c69a0b0e67d52456d6485a486d` against the live base `a7b51de65f8130ca24cbd6ad9ef8124a9aba1b3a`.

### What I verified (with evidence)

**Gates**
- Backend suite: not run again (owner's rule). Its log names commit `ed8e5eb64`, command `cd backend && sbt testFull`, 17037 succeeded, 0 failed,
  27 cancelled, 1610 suites, `exit status: 0`. The log holds the 10 new SQL cases and the 3 null-item guards.
- `git diff --stat ed8e5eb64 HEAD`: only `concertino.config.json` (branch naming, linked modules) and this change's `tasks.md`. No code or test differs.
- jest log (14689 frontend tests) and build log, same commit: `exit status: 0`.
- Run by me on HEAD with `run-gate.sh --fresh`: lint and format, both pass. So the spot check is not needed (no call answered `REUSED`).
- Run by me on HEAD: `SqlNonFiniteNumberSpec`, `RestPreviewColumnsSpec`, `SqlReadShapesSpec`: 29 passed, 0 failed, 3 suites, exit 0
  (`/home/matt/Development/helio/.concertino/runs/HEL-2328/evidence/.concertino/scratch/HEL-2328/skeptic-specs.log`). Jest on the preview and service tests: 44 passed.

**HEL-2328, criterion by criterion**
- Such a row is read, and the plan says what is shown and why: `SqlRowReader.scala:116`, design D1. Met.
- All readers agree: `SqlRowReader.read` has one caller, `SqlClaimedRead.scala:59`, and no other SQL reader calls `getDouble`. The new spec compares
  preview, schema and engine load with the same expected rows. Met.
- Real PostgreSQL: the spec starts an embedded one. `red-backend.txt` shows all 10 cases failing with "SQL execution failed" on the old line. Met.
- Long decimals checked and left out, with measurements: design D3. Finite values are unchanged (`SqlReadShapesSpec` digests R1 to R8 pass). Met.

**HEL-2329, criterion by criterion**
- Reproduced first: `red-frontend.txt`, `TypeError: Cannot convert undefined or null to object`, 3 tests failing. Met.
- The page shows the other rows: seen in the running app on port 7760, with the preview request answered in the browser as
  `[{id:1,name:"Ada"},null,{id:3,name:"Cy"}]`. Cells: 1 Ada / — — / 3 Cy, no console error
  (`/home/matt/Development/helio/.concertino/runs/HEL-2328/evidence/.concertino/scratch/HEL-2328/skeptic-null-item.png`). Met.
- The null item counts as a row in the preview and in a run: the 3 guards check the rows and `availableRowCount`. Both mutations of `flattenedRows`
  turn them red (`mut-drop-null.txt`, `mut-empty-row.txt`). Met.
- Tests cover it: the service test, and the page test with the real service and hook. Met.

**Other**
- `fetchRestPreview` has one production caller, `useSourcePreview`, so no other page reads the raw nulls.
- No new text, control, migration or browser test; run rows, run registry, `ci.yml` and nightly untouched. Scala quality check passes.
- Design: the empty row uses the grid's own missing-value mark. No style changed.

### Verdict: CONFIRM

### Non-blocking notes
- Put the kept, always empty `value` column in the PR text: a table panel over objects with a null item has it, the preview does not (design D2).
- A preview of only nulls shows a thin line and no words. A reply of only plain values gives the same column-less grid, and this ticket forbids new text.
- I created no database row: I used the evaluator's recorded throwaway user. Servers and the sbt server are stopped.
