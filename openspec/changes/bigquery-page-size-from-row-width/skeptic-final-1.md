## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 56c87fa3aeb548000e5e0b7fa74af982f734c551. Base resolved live with `resolve-review-base.sh`: ed3de9e817d526f75b3065b17c3eec04ff837a70 (origin/main, unchanged).
Backend-only change: no servers and no DB were started.

### What I verified (with evidence)

**Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/bigquery-page-size-wide-rows/HEL-2218`.

**Diff read in full** (`git diff ed3de9e81...HEAD -- backend/src/main` plus every changed test file):
- `BigQueryPageSize.scala` (new, 44 lines) is the pure rule. `widest` keeps a running maximum of ceil(bodyBytes / rows) and ignores a reply with no rows or with bodyBytes < 0. `rows` sizes a page as `clamp(target / perRow, 1, min(remaining, 10000))` once a width is known. Before that it uses `min(SeedCap, target / (cols x 64))` in table mode and `SeedCap` in query mode, clamped to the rows still wanted. `target` is pageLimit / 2. `SeedCap` is `DefaultRowCap + 1`, so it is derived, not a literal.
- `BigQueryReader.scala`: `perRow` is updated in `send` for every Right reply. The rule is used at all four `maxResults` sites. The incomplete-job poll now asks for `want - held.size`, not `want`. `pageLimit` comes from `issuer.defaultLimit` (`BigQueryConnectorDriver.scala:179`), so 8 MiB is not hardcoded a second time.
- A page over the limit is still mapped to `BigQueryPageMessage` with no retry. No code path re-requests after a Left.
- `BigQueryRowEstimate.scala` is the heap-following price (`HeapMargin = 1.10`). Strings are priced by Latin-1 or UTF-16 width. A number costs `max(numberHeap, stringHeap)`. A record or repeated cell uses the string rule over `textBound` at 2 B a character. Pass-through values still use the `RestRowEstimate` walk. `schemaBytes` is unchanged.
- I checked the pricing against `BigQueryTypes.scala:104-128`:
  - BOOL always builds a shared `JsBoolean`, so pricing it at 0 is correct.
  - An INT64 that fails to parse stays a `JsString`, which the `max` covers.
  - FLOAT64 or NUMERIC that fails to parse becomes `JsNull`, so the price is over, not under.
  - The JSON type and other types stay `JsString`, priced by the string rule.
- The limits are unchanged. Neither `SourceReadLimits` nor `application.conf` is in the diff. `BigQueryReadBudgetBytes` and the issuer's default limit are read, not redefined.

**Acceptance points of owner ruling 2. Each has a test, and I checked that each is red without the fix.**
- **Page sizing, both modes, 50 x 25,000 Latin-1 8-character cells (T1).**
  - The test asserts that the stub's 10,000-row page is over 8 MiB, that 25,000 rows come back truncated, and that every reply is under 8 MiB.
  - It is red on main in both modes (`red-run.txt`). Mutations 1, 4 and 7 turn it red.
  - My run: S8 query mode took 6 requests (asked 1001, 4871 x 4, 4516). Table mode took 6 (1001, 4882 x 4, 4472).
- **9 or more characters (T1b, S9), both modes: total-size message, every reply under 8 MiB.** Red on main with the page message.
- **Non-Latin-1 8-character cells (W8), both modes: total-size message.** Red on main code (`evidence/w8-on-main-code.txt`, failed 2). The test discriminates: without the width check, W8 would price as S8 and read.
- **Numeric 50 columns.** This is checked at the estimate level only: NUM50 x 25,001 is over the budget, and `MAXROWS NUM50: 23259`. There is no stub read test for it (see the notes). The total-size path does not depend on the type, and S9 and W8 prove it end to end.
- **A read really over 192 MB is refused across many small pages (T2 and T3, both modes).**
  - T2 asserts in code that its first page is under 8 MiB and that its priced total is over 192 MB.
  - It sends 41 requests and is refused with the total-size message. `noFurtherPageAfterRefusal` checks that no request arrives after the refusal and that the stub never served every row.
  - T3 sends 20 requests. Both are red on main with the page message.
- **A one-row page over 8 MiB is refused and not retried (T4, labelled guard).** It returns `BigQueryPageMessage` after exactly 1 data request. Mutation 8 (retry on the page message) turns it red.
- **Limits unchanged:** confirmed in the diff (above).
- **Nulls (N50) read 50 x 25,000.** The estimate test "hold 25,001 rows of 50 null columns" was red on main (`red-run.txt`) and is green now. There is no read test.
- **Default read is one request.** It is a labelled guard, green on main. Mutation 5 (seed cap 1,000) turns it red. A 66-column default table read takes 2 requests (992, then 9), as the design states.

**Fresh gate run (my own).** I ran `HELIO_TEST_JVM_XMX=2g nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.BigQuery* ...RestRequestIssuer* ...RestPagedFetch*"`.
- Exit 0. `Tests: succeeded 151, failed 0`.
- Raw output: `/home/matt/Development/helio/.concertino/scratch/HEL-2218/skeptic-final-run-1.txt`.
- The PAGES and MAXROWS lines match `measurements.md` exactly: S9, S12 and W8 at 24,670, NUM50 at 23,259, S8 and N50 at 25,001.
- Full suite: the evaluator's 10-shard `testFull` (`scratch/HEL-2218/eval1/shard-0..9.txt`) covers 14,498 succeeded and 0 failed. I read the summary line of each shard myself. Every shard ran after 35b7e6b81 (the last commit that changed main code), so it covers HEAD's main code.

**The margin holds at the highest reading over every run, including runs not in `Readings`.**
- **Readings I took from every file that prints them.** That is 10 exact readings for each of the 14 shapes, plus 3 main runs printed in MiB:
  - `heap-run-1..3`;
  - `heap-impl-run-1..3`;
  - `green-run-1..3`;
  - `scratch/HEL-2218/probe-heap-1.txt`;
  - the evaluator's `cycle2-bigquery.txt` and `shard-9.txt`;
  - my own run.
- **The lowest estimate/max ratio over all of them, per shape:**

  | Shape | Ratio |
  | ----- | ----- |
  | wide | 1.1066 |
  | L40 | 1.1071 (my run read 42,826,536 B) |
  | S8 | 1.1085 (main-run MiB bound) |
  | S12 | 1.1087 (green-run-1 read 184,016,648) |
  | S9 | 1.1089 |
  | W8 | 1.1090 |
  | NUM50 | 1.1152 (probe-heap-1 read 194,050,344) |
  | N50 | 1.1171 |
  | long text | 1.1174 |
  | nulls | 1.1701 |
  | timestamps | 1.3720 |
  | narrow | 1.3777 |
  | numbers | 1.4456 |
  | nested | 3.926 |

  Every shape is at least 1.10 at its highest reading anywhere.
- **No fitting by run selection.** `BigQueryMeasuredShapes.Readings` is the maximum of the three main runs (the printed MiB value plus half a unit) and the three heap-impl runs. I reproduced each of those maxima from the raw files, and they match the constants exactly.
- **Some readings are not in the constants.** These come from the non-`HELIO_MEASURE` runs: green runs, the probe, the evaluator's runs and mine. Some of them are higher than the constants: S12, S9, NUM50 and L40. The design's "every HELIO_MEASURE=1 run" wording makes leaving them out literally compliant. Because the ratio holds at those readings anyway, this is a note, not a refusal.
- **The CI guard would catch a lowered price.**
  - `BigQueryRowEstimateMarginSpec` holds its own `Margin = 1.10`, not `HeapMargin`, against the recorded constants.
  - Mutation 6 (`HeapMargin` 1.05) turned 13 tests red (`evidence/mutation-6-margin-1.05.txt`).
  - With about 0.7-0.9% of cushion on the 50-column shapes, lowering a per-field constant by a few bytes also fails, for example FieldEntry 74 to 70 (about 2.8% on S8).

**Fixtures frozen.** The 13 original shapes in `BigQueryMeasuredShapes` keep the same generators as `BigQueryReadHeapSpec` at 508224618. W8 is only appended. The long-text change is a name and comment fix, which is C3's wording correction; its generator `("t"+i)*100000` is unchanged.

**Standing constraints:**
- **C1:** met. The refit follows a fresh measurement and keeps at least 1.10 on every shape. S8 x 25,001 = 193,019,402 B < 201,326,592 B, so the stop rule did not fire.
- **C2:** the code side is met. The PR still has to state the boundary (see below).
- **C3 is met:**
  1. T2 uses 8,000 characters and asserts that the first page is under 8 MiB and that the priced total is over the budget (`BigQueryWideReadSpec`, T2 block).
  2. The `BigQueryRowEstimateSpec` examples and the generated-shape property are re-expressed against the spec's own `walk` model. That model uses its own constants (map entry 56, row 96, JsNumber 80), not `RestRowEstimate` and not the code's constants.
  3. Long text is priced by the plain string rule. Its "200,000" wording is corrected in the shape name and `measurements.md`, and `BigQueryReadHeapSpec` asserts the character total of 11,100,000.

**Shared REST change (`PageResponse.bodyBytes`).**
- It is a defaulted third field of value -1, set only in `RestRequestIssuer.scala:164`.
- `git grep PageResponse -- backend/src` turns up construction (two-arg) and pass-through only. No code pattern-matches a two-field `PageResponse` (that would not compile) or compares a whole issued `PageResponse` for equality.
- REST and Sheets callers ignore the field. The full suite is green.

**HEL-2211 and HEL-2215 not regressed.**
- `BigQueryReadTotalLimitSpec`, `BigQuerySameHashSpec`, `BigQueryHeldRowsSpec` and `BigQueryReadReleaseSpec` are green in my run.
- HEL-2215's issuer, parse and schema charging is not in the diff.

**`BigQueryReadTotalLimitSpec` is not weakened in substance.**
- `AllPages` 20 to 40, with `< AllPages - 1`, keeps the same relative bound: the cheaper price needs about 26 pages.
- The page-two test's floor is now the characters, which the old `RestRowEstimate` floor would exceed under the new price. It still asserts exactly that `atPageTwo shouldBe pageOne`, which is the property it guards: the rows are charged before page two is requested.

**Hygiene.**
- Every changed Scala file is at most 259 lines (`wc -l`).
- No inline fully-qualified names: `git grep` over the changed `.scala` files, excluding imports and packages, gives zero hits.

### Verdict: CONFIRM

### Stop points versus the owner's figures (24,670 / 23,259 against "about 24,900 / 23,600")

**This is within what the owner approved. It does not need a new ruling.**
- The owner's binding terms were a heap-following refit at 1.10 or more, a margin never trimmed, and both limits unchanged. "About 24,900 / 23,600" was an estimate at the exact fitted ratio.
- Two things move the boundary, both in the conservative direction:
  - the later, higher `wide` reading, which forces about 24,807 / 23,530 (evaluation-1);
  - the cushion that design gate 5 required so that the live check cannot flicker.
- The gap is about 0.9% and 1.5% of rows. Fewer rows are admitted, never more, and no limit or margin moved.

**The PR must state:**
1. The exact boundary at row cap 25,000 with 50 columns:
   - Latin-1 strings of up to 8 characters, and nulls, read 25,000 rows, truncated.
   - 9 or more characters stop at 24,670 rows with the total-size message.
   - 8-character strings containing any character above U+00FF also stop at 24,670 rows with the total-size message (see the next section).
   - 25 INT64 + 25 FLOAT64 columns stop at 23,259 rows.
2. Why these figures differ from the owner's ~24,900 / ~23,600: the cushion above 1.10 and the later `wide` reading. The figures are conservative, and the limits and margin are unchanged.
3. That the engine's `MaxLiveCells` (2,600,000) and `MaxPostWalkCells` (3,900,000) are unchanged and can still stop some pipeline shapes. For example, a pipeline that keeps a second full-size Output frame is over `MaxPostWalkCells` (measurements.md D6, which is read from code and was not run).
4. The extra round trips: 6 requests instead of 1 for S8. A default table read of 66 or more columns takes 2 requests. None of this was measured against real BigQuery.
5. The `-n` commit disclosure (CON-313), as the commits already say.

### Surface to the owner (not blocking): the "8 characters or fewer" narrowing

- Owner ruling 2 reads "50 x 25,000 reads for strings of 8 characters or fewer". The orchestrator narrowed the spec scenario to Latin-1 values (f2f763c0e) without a further ruling.
- **The narrowing is forced by the owner's own constraints:**
  - W8, an 8-character cell with U+0416, measured 183.97 MB retained, the same as S9 (a UTF-16 array of 32 B).
  - At 1.10 that comes to about 202.4 MB, which is over 201,326,592 B.
  - Only the declined options would have admitted W8 at 25,000 rows: the 1.05 margin or the 224 MB limit.
- So it belongs in the class the owner accepted as stopping, and I do not treat it as an escalation.
- It is still a literal departure from the ruling's wording. The PR body and the hand-back to the driver must say it explicitly, so the owner sees it.

### Non-blocking notes

- **Readings above the guard's constants.** Several non-`HELIO_MEASURE` readings are above `Readings`:
  - S12 184,016,648 (green-run-1);
  - S9 183,978,176 (green-run-3);
  - NUM50 194,050,344 (probe-heap-1);
  - L40 42,826,536 (my run, scratch `skeptic-final-run-1.txt`).

  Each still clears 1.10. Folding the highest reading of every run into `Readings` would make the guard match "highest over all runs" in spirit. Alternatively, `measurements.md` could say that non-`HELIO_MEASURE` readings exist and clear the margin.
- **No stub read tests for NUM50 and N50.** Their acceptance rests on estimate-level tests plus the type-independent read path that S8, S9 and W8 prove. A NUM50 read test would need the stub to serve INT64 and FLOAT64 schemas.
- `BigQueryRowEstimate.scala`: the `'ÿ'` literal would read more clearly as a named constant, or as `'ÿ'`.
- `BigQueryWideReadSpec.scala:24`: `private val hundred =Table(` is missing a space.
- Evidence note: none of this verdict rests on file mtimes. Every claim above rests on file contents: readings, test summaries and line numbers.
