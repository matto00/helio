## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: f2f763c0e48e98d85b3d2b03fc8ffb8cffefed38. Base: ed3de9e817d526f75b3065b17c3eec04ff837a70, resolved live
with resolve-review-base.sh. It equals the origin/main tip. Commits reviewed: 508224618 (measurement), 24b4cd53a (red),
35b7e6b81 (implementation), f2f763c0e (orchestrator spec narrowing).

### Phase 1: Spec Review — FAIL

What I checked:
- **AC1, page size: PASS.** `BigQueryPageSize` is byte-based and adaptive, seeded from the column count (D1-D3). It is used
  at all four `maxResults` sites (`BigQueryReader.scala:149, 163, 165, 205`). The incomplete-job poll now uses
  `want - held.size`.
- **AC2, 50 x 25,000 in query and table mode: PASS for Latin-1 strings of 8 characters or fewer.** T1 passes in both modes:
  25,000 rows, truncated, every reply under 8 MiB. My own run shows 6 requests in each mode, asking
  1001,4871x4,4516 in query mode and 1001,4882x4,4472 in table mode.
  - Owner ruling 2 also says nulls read 50 x 25,000. That is covered only by the estimate test (`MarginSpec` "hold 25,001
    rows of 50 null columns"). No read test covers it. Non-blocking: no spec scenario names nulls.
- **AC3, limits unchanged: PASS.** No limit constant is touched. `BigQueryPageMessage` and `BigQueryTotalMessage` are
  unchanged.
- **Owner ruling 1, "a read really over 192 MB is still refused": PASS.** T2 (1 x 8,000 chars, 41 small pages) and T3
  (50 x 100 chars, 20 pages) end with the total-size message in both modes, and no further page is requested.
- **Owner ruling 2 boundary: PASS.** The MAXROWS lines in my own run match `measurements.md` and the README: S8 25,001,
  N50 25,001, S9 24,670, S12 24,670, W8 24,670, NUM50 23,259. `MaxLiveCells` and `MaxPostWalkCells` are stated in
  `measurements.md` for the PR.
- **Tasks: PASS.** Every task is checked and matches the diff.
- **Scope: PASS.** There is no scope creep, and none of the HEL-2216 or HEL-2221 files are touched. The `PageResponse`
  field is defaulted, and every existing call site compiles unchanged.
- **CONSTRAINTS C1/C2/C3: PASS**, except item 2 under Issues below:
  - C3.1: T2 is at 8,000 chars and asserts in code that its first page is under 8 MiB and its priced total is over 192 MB.
  - C3.2: the `BigQueryRowEstimateSpec` property is re-expressed against an independent walk.
  - C3.3: long text is priced by the plain string rule. The "200,000" wording is corrected in the shape name and in
    `measurements.md`.

Issues:
1. **The orchestrator's scenario in f2f763c0e is not asserted by any read test.** The scenario is "Eight characters beyond
   Latin-1 meet the total": in either mode, 25,001 rows of 50 non-Latin-1 8-character values, and the read fails with the
   total-size message.
   - The only W8 assertion is inside the reporting test `BigQueryRowEstimateMarginSpec` "report the most rows ...", which
     checks `fits should be < s.count`. That is the estimate side only.
   - No read in either mode serves W8 cells and checks the message.
   - The explicit refusal test at `BigQueryRowEstimateMarginSpec.scala:63` lists only `S9`, `S12` and `NUM50`.
   - The nine-character sibling scenario does have a read test in both modes (T1b), so this one is held to the same bar.
2. **A planning artifact disagrees with the implementation.** `design.md:94` (D5) says "long numbers keep >= 2 B per
   digit". The implementation prices `BigNumberBase` 150 + 1 B per character above 18 digits
   (`BigQueryRowEstimate.scala`, `numberHeap`). `measurements.md` states that rule ("150 + digits above 18 digits"), and
   the test asserts only `>= 400L` for 400 digits (`BigQueryRowEstimateSpec.scala`, "price a long number by its digits").
   The 1 B/digit price is heap-safe: a 400-digit `BigDecimal` keeps about 0.42 B a digit in its magnitude array, and
   the `numbers` shape (a 37-character NUMERIC) keeps 1.44x. Only the design text is wrong.

### Phase 2: Code Review — FAIL

**My own gate run:** `cd backend && sbt testFull` in 10 shards (`HELIO_TEST_SHARD_INDEX=0..9 HELIO_TEST_SHARD_COUNT=10
HELIO_TEST_JVM_XMX=2g nice -n 19 sbt -J-Xmx3g testFull`). Every shard exited 0 with ScalaTest summary failed=0,
aborted=0, unreadable=0: **14,498 succeeded, 0 failed** (22 gated cancels). The raw output is in
`/home/matt/Development/helio/.concertino/scratch/HEL-2218/eval1/shard-0.txt` .. `shard-9.txt`.
- The new and changed specs ran in shards 2, 4, 5, 6 and 9.
- No frontend file changed, so the npm gates do not apply.
- `npm run check:scala-quality` is clean, `npm run check:openspec` is clean, and `openspec validate` (non-strict) is valid.

**Skipped hooks (CON-185): disclosed.** All four commits say `-n` was used and why (the CON-313 rendered-script eslint
failure), and which hook steps were run by hand.

**Heap readings, re-derived from the raw evidence.** Script:
`/home/matt/Development/helio/.concertino/scratch/HEL-2218/eval1/allreadings.cjs`. It covers every file in
`.concertino/runs/HEL-2218/evidence/`: 11 runs per shape (3 main HELIO_MEASURE runs, 3 refit HELIO_MEASURE runs, 2 red,
2 green, 1 shard), and 8 for W8.
- **Every shape keeps >= 1.10 at its highest reading across all 11 runs.** None is dropped. The lowest is `wide` at
  1.1066 (highest reading 13,962,992 B, heap-impl-run-2). The others: L40 1.1081, S8 1.1085, S12 1.1087, W8 1.1090,
  S9 1.1092, NUM50 1.1152, N50 1.1166, long text 1.1172, nulls 1.1689, timestamps 1.3720, narrow 1.3739,
  numbers 1.4437, nested 3.93.
- **The CI guard's constants match the raw HELIO_MEASURE runs exactly.**
  - `BigQueryMeasuredShapes.RefitRuns`: all 14 values equal the per-shape maximum of heap-impl-run-1..3.
  - `MainRuns`: all 13 MiB figures equal the per-shape maximum of heap-run-1..3 (S8 166.05, N50 89.69, nulls 15.40,
    narrow 3.91, numbers 10.01, ...), plus half a print unit.
  - One caveat (non-blocking): the highest S12 reading in the evidence is 184,020,680 B, in red-run-2 (a run without
    HELIO_MEASURE). That is above the guard's S12 constant of 183,956,931. The ratio is still 1.1087, so nothing is
    breached. The design counts only HELIO_MEASURE runs.
- My own 10-shard run printed lower or equal readings for every shape (wide 1.1106, S8 1.1094).
- Frozen fixtures: the 13 shapes in `BigQueryMeasuredShapes` match `BigQueryReadHeapSpec` at 508224618 character for
  character. W8 is appended.

**Red first: PASS.**
- 24b4cd53a (21:40) comes before 35b7e6b81 (22:01). It adds tests and `red-run.txt` only, with no main code.
- `red-run.txt` shows 11 failures for the stated reasons:
  - T1, T1b, T2 and T3 in both modes fail with the page-limit message after 1 request asking 10,000 rows.
  - The 66-column default read fails (1 request, asked 1001).
  - The S8 and N50 budget-fit tests fail (S8 priced 261,422,138 B = 249.3 MiB, as design T6 predicted).
  - T4 and the 50-column default read are green as labelled guards.

**Mutations: PASS.** Each of the 8 raw mutation files shows the named tests red (9, 6, 3, 10, 5, 13, 2 and 2 failures).

**`BigQueryReadTotalLimitSpec` (20 to 40 pages, page-one floor): not weakened.**
- Test 1 still proves HEL-2211's claim. 40 pages x 5 rows = 200 rows is under the 1,000-row cap, so without the total
  check the read would succeed and `refused(...)` would fail. With the refit (about 7.3 MB a page) the limit fires near
  page 26-27, under the `< 39` bound.
- Test 2 keeps the exact `atPageTwo.get shouldBe pageOne` assertion, which is the real HEL-2211 check: page one is
  counted before page two is asked for. Only the secondary floor moved, from `RestRowEstimate` (13 MB, no longer below
  the estimate) to the cells' own characters (6.5 MB), which really is a floor of the heap.
- Non-blocking: test 1's bound could be tightened to about `< 30`.

**HEL-2215 / HEL-2211 not regressed: PASS.**
- `RestRequestIssuer`'s only change is the `entity.data.length` argument. `SchemaCharge` and the parse charging are
  untouched.
- `BigQueryHeldRows` accounting is unchanged.
- Every connectors and engine spec passes in my run.

**D6 trace: spot-checked.** `EnginePreReadOps.scala:71` and `BigQueryConnectorDriver.scala:253` both use
`bigQueryClaimBytes(cap + 1)` = `min(192 MB, restClaimBytes)`, as `measurements.md` says.

**README: accurate.** The figures (1,001 seed, 64 B a cell, 66 columns, 24,670, 23,259, Latin-1 or nulls) match the
code and my run.

**File sizes: PASS.** No file this change creates or grows is near 400 lines (largest: `BigQueryReader.scala` 219,
`BigQueryWideReadSpec.scala` 145).

Issues:
3. **Inline FQN, against CONTRIBUTING.md "Imports & Qualifiers" ([mechanical]).** At `BigQueryPagedStub.scala:38`:
   `val sb = new java.lang.StringBuilder()`. Scala's own `StringBuilder` supports every call used there
   (`append(Char)`, `append(String)`, `toString`), so no import is needed at all. The checker does not flag
   `java.lang.*`, and older files have the same pattern, but the rule is "never inline when an import would do", and this
   is a new file.
4. **Wrong number in a comment (C3.3, "wording corrected").** At `BigQueryMeasuredShapes.scala:41-42` the comment says
   rows 1-9 are 200,000 characters and rows 10-40 are 300,000, "(10,800,000 in all)". The real total is
   9 x 200,000 + 31 x 300,000 = **11,100,000**. That is what `BigQueryReadHeapSpec` asserts (`chars.sum shouldBe 11100000L`)
   and what `measurements.md` says. C3 required this wording to be corrected, and the correction brought in a new wrong
   figure.

The remaining checklist items pass:
- DRY: the shapes are shared by the heap spec and the margin guard.
- Readable: constants are named and commented.
- Modular: the pure rule is its own object.
- Type safety, security and error handling: a page over the limit is refused as before, and `-1` bodyBytes leaves the
  seed size in place.
- Tests are meaningful (the mutations prove it).
- There is no dead code and no over-engineering.

### Phase 3: UI Review — N/A

Backend-only change. No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file is touched. No server
or database was started.

### Overall: FAIL

### Change Requests
1. **Assert the f2f763c0e scenario with a read in both modes.** In `BigQueryWideReadSpec.scala`, add a `Table(50, 25001,
   (r, c) => f"r$r%05dЖ${c % 10}%d")` (W8's cell) to the `modes` loop, as T1b does for S9. Serve it at row cap 25,000, then
   assert `refusedWith(out, SourceReadLimits.BigQueryTotalPrefix)` and `replies.map(_.bytes.toLong).max should be <
   PageLimit`. Also add `"W8"` to the key list at `BigQueryRowEstimateMarginSpec.scala:63` and to that test's name, so the
   estimate side is a real assertion and not only a reporting loop. Red on main: a 10,000-row W8 page is over 8 MiB, so
   main fails with the page message.
2. **Fix the long-text total in the comment.** At `BigQueryMeasuredShapes.scala:41-42`, change "(10,800,000 in all)" to
   "(11,100,000 in all)".
3. **Make the design match the long-number price.** At `design.md:94` (D5), replace "long numbers keep >= 2 B per digit"
   with the rule as implemented: a number beyond 18 digits is priced `BigNumberBase` (150) + 1 B per character, x 1.10.
   Name it for the PR as a change from HEL-2211's 2 B per character. Alternatively, restore 2 B per digit in code and
   test. Either way, the design, the code and `BigQueryRowEstimateSpec` must say the same thing.
4. **Remove the inline FQN.** At `BigQueryPagedStub.scala:38`, use `new StringBuilder()` (Scala's) instead of
   `new java.lang.StringBuilder()`.

### On the stop points (24,670 / 23,259 against the owner's "about 24,900 / 23,600")

This is reported for the orchestrator. It is not a policy decision.
- **The data forces part of the gap.** The owner's figures came from the design-5 skeptic's minimal fit (R 115, FE 73,
  SB 40, NB 80), which was made on the main-run readings. Under that fit, the later refit-run `wide` reading
  (13,962,992 B, 0.3% above main's 13.27 MiB) prices at about 1.098, below 1.10. So the owner's figures cannot be met
  with the margin over all runs.
  - The smallest fit that holds `wide` needs RowBase + 50 x FieldEntry >= about 3,777 (against the executor's 3,818).
  - That would give about **24,807** rows for S9/S12/W8 and about **23,530** for NUM50.
- **The rest is the cushion design D5 asked for.** The remaining gap (about 137 rows, 0.6%, for S9; about 271 rows,
  1.2%, for NUM50) is the "visible cushion above the fitted ratios so the live check cannot flicker". The executor chose
  about 1% (RowBase 118, FieldEntry 74, NumberBase 81).
- **The cushion sits above the noise I see.** The largest run-to-run spread in the evidence is `wide`: 13,913,288 to
  13,962,992 B, 0.36%. The cushion left on `wide` is 0.6%, which is wider than that spread. So a cushion is justified
  by the data, and its exact size (about 1% rather than about 0.4%) is a judgment call.
- Both directions are conservative, and the PR must state the boundary (NOTE_FOR_FINAL).

### Non-blocking Suggestions
- `BigQueryRowEstimate.scala:79`: the literal `'ÿ'` would read better as a named constant (for example
  `MaxLatin1 = 'ÿ'`).
- `BigQueryMeasuredShapes.Readings` could also take the highest reading of the non-HELIO_MEASURE runs (S12
  184,020,680 B in red-run-2). The guard would then hold the highest reading in the whole evidence set. The margin holds
  either way.
- A read test for N50 (50 nulls at 25,000 rows, both modes) would make the nulls half of owner ruling 2 a read
  assertion, not only an estimate assertion.
- `tasks.md`: `openspec validate --strict` warns that tasks 2.x and 3.x sit under group 1. Making "### Backend" and
  "### Tests" into "## 2." and "## 3." headings clears it.
- `BigQueryReadTotalLimitSpec` test 1: `pagesRequested should be < 30` would be a tighter bound than `< 39`.
