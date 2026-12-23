## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD: 56c87fa3aeb548000e5e0b7fa74af982f734c551. Base: ed3de9e817d526f75b3065b17c3eec04ff837a70, resolved live; it
is unchanged. The cycle-2 delta is f2f763c0e..56c87fa3a, one commit.

That commit touches only test files under `backend/src/test/.../connectors/` and documents in the change dir. No main
source file changed since cycle 1. It changes four test files:
- `BigQueryWideReadSpec`
- `BigQueryRowEstimateMarginSpec`
- `BigQueryMeasuredShapes`
- `BigQueryPagedStub`

### Phase 1: Spec Review — PASS

Cycle 1's change requests:
1. **CR1 (W8 read in both modes): done.** `BigQueryWideReadSpec` now serves `Table(50, 25001, f"r$r%05dЖ${c % 10}%d")`
   (W8's cell) in the `modes` loop.
   - It asserts `refusedWith(out, BigQueryTotalPrefix)` and that every reply is under 8 MiB.
   - `"W8"` is now in the refusal list and the test name of `BigQueryRowEstimateMarginSpec`.
   - **Red on main is shown:** `evidence/w8-on-main-code.txt` lines 333-361. Both modes fail with the page message after
     1 data request (`Tests: succeeded 0, failed 2`).
   - **The test discriminates:** W8 cells have the same length as S8 cells, and S8 x 25,001 fits. So if the Latin-1
     width check (`width`) were dropped, W8 would price as S8, the read would succeed, and this test would fail.
   - The spec scenario "Eight characters beyond Latin-1 meet the total" is now asserted by a read in both modes.
2. **CR3 (long-number price): done.** `design.md` D5 now states the code's rule: 150 B + 1 B per raw character over 18
   digits, the dearer of that and the string rule. `measurements.md` matches.

The remaining Phase 1 items stand as in evaluation-1, since main code is unchanged:
- The acceptance criteria and owner rulings 1 and 2 are met.
- Tasks match the diff.
- There is no scope creep.
- Constraints C1-C3 are honoured.

Issues: none.

### Phase 2: Code Review — PASS

**Fresh gate evidence:**
- **Affected specs, re-run whole this cycle.** I ran every spec that uses the changed test files:
  `HELIO_TEST_JVM_XMX=2g nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.BigQuery*"`.
  - Result: exit 0, 148 succeeded, 0 failed; ScalaTest summary failed=0, aborted=0, unreadable=0.
  - Raw output: `/home/matt/Development/helio/.concertino/scratch/HEL-2218/eval1/cycle2-bigquery.txt`.
  - `git grep` confirms that only the BigQuery specs use `BigQueryPagedStub` and `BigQueryMeasuredShapes`.
  - The run printed `PAGES W8 query mode: 7 data requests`, `PAGES W8 table mode: 7 data requests` and `MAXROWS W8: 24670`.
  - The lowest live heap ratio was L40 at 1.1082, so no reading went above the guard's constants.
- **Full suite.** Main code is byte-identical to cycle 1, so my cycle-1 run of `sbt testFull` in 10 shards (14,498
  succeeded, 0 failed; `.../eval1/shard-0.txt` .. `shard-9.txt`) still covers it.
- **Other checks:** `npm run check:scala-quality` is clean, `npm run check:openspec` is clean, and `openspec validate`
  reports the change as valid.

Cycle 1's change requests:
- **CR2: done.** `BigQueryMeasuredShapes.scala:41` now gives the long-text total as 11,100,000
  (9 x 200,000 + 31 x 300,000).
- **CR4: done.** `BigQueryPagedStub.scala:38` uses Scala's `StringBuilder`. Its `append(Char)`, `append(String)` and
  `toString` calls behave the same, and every stub test is green.

**Skipped hooks (CON-185):** the cycle-2 commit discloses `-n` and why (CON-313).

Issues: none blocking.

### Phase 3: UI Review — N/A

Backend-only change. No UI trigger paths are touched, and no server or database was started.

### Overall: PASS

### Non-blocking Suggestions
- `BigQueryWideReadSpec.scala:24`: `private val hundred =Table(` is missing a space after `=`.
- `BigQueryMeasuredShapes.scala:41-42`: the nested parentheses "(11,100,000 (9 x 200,000 + 31 x 300,000)\n in all)"
  read awkwardly. "(9 x 200,000 + 31 x 300,000 = 11,100,000 in all)" would read better.
- Evaluation-1's non-blocking suggestions still apply:
  - name the `'ÿ'` literal as a constant;
  - optionally fold the non-HELIO_MEASURE S12 reading (184,020,680 B) into `Readings`;
  - add an N50 read test;
  - fix the tasks.md group headings;
  - tighten `BigQueryReadTotalLimitSpec`'s `< 39` bound.
- For the PR: say why the stop points are 24,670 and 23,259, not the owner's "about 24,900 / 23,600". Evaluation-1
  breaks the gap down:
  - The later `wide` reading forces about 24,807 / 23,530.
  - The rest is the ~1% cushion that design D5 asked for.
