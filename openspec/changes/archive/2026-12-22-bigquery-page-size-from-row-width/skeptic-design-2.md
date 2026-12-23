## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: ed3de9e817d526f75b3065b17c3eec04ff837a70 (main plus the untracked change dir). Inputs read in full: ticket.md
(with the owner ruling), proposal.md, design.md, tasks.md, specs/bigquery-connector/spec.md, skeptic-design-1.md, the
lane constraints and driver brief, and HEL-2211's archived measurements.md.

### What I verified (with evidence)

- **Owner ruling folded in: yes.** ticket.md records `b-tighten-row-estimate`. D5 and tasks C1 carry the 1.10x margin,
  both limits unchanged, and the stop rule at 201,326,592 B (`SqlReadBudgetMb` 192 x 1,048,576, SourceReadLimits.scala:274-275).
- **Round 1 CRs:** CR1 (green shape and AC2) is answered by the refit. CR2 (top-level `cols`, `max(1, cols)`) is in D3.
  CR3 (T4 labelled a guard, with the retry mutation) is in the test plan. CR4 (T2 fixture and red on main) is in the test
  plan. Note 1 (polls change) is in D3. Note 2 (exact sizes in the unit spec) is in D7/T5.
- **Pre-implementation sanity estimate (D5 stop rule).** HEL-2211's wide shape retained 13.28 MB / 2,000 rows = 6,963 B
  per row. At 1.10x over 25,001 rows that is 191.5 MB. That reading does not carry over directly, though. HEL-2211's
  strings were `v<i>-<c>` with i <= 2,000, so at most 8 characters, and every one fit a 24 B byte[]. At 25,001 rows, rows
  10,000+ with columns 10+ have 9 characters, which pads to a 32 B byte[]. Computed over the 25,001 x 50 grid, that adds
  about 197 B per row (node script in this lane's scratch). Adjusted: about 7,159 B per row retained, x 1.10 x 25,001 =
  about 196.9 MB. That **fits under 201.3 MB, but with only about 2.2% headroom.** The fit can reach that point: under
  `R + n*P + 2*chars`, the wide-50 shape is the one that binds (P about 136 B with R = 256). Every other HEL-2211 shape
  keeps at least 1.10 at that price. Nulls: 256 + 1,360 = 1,616 against 1.1 x 805. Numbers: about 762 against 578.
  Narrow: about 402 against 228. So the refit is feasible on paper, and the stop rule may well fire on ordinary heap
  variance (HEL-2211's own repeat peak readings differed by 7%). The stop rule is honest and is the right exit.
- **Heap measurement workable under the 2g test JVM: yes.** Raw 25,001 x 50 page: about 110 B per cell (JsObject + Map1
  + JsString + String + byte[]) plus the row wrapper, so about 140 MB. Built rows are about 180 MB. Peak live is about
  330 MB, well under 2 GB. The spec builds every shape even without `HELIO_MEASURE` (BigQueryReadHeapSpec.scala:20-22,
  51-59), so CI pays that build too. That is acceptable.
- **D3 seeds: no first page asks for more rows than today.** Today the request is `min(want, 10000)`
  (BigQueryReader.scala:86). The new seed is at most 1,000. The table seed at 50 columns is floor(4,194,304 / 3,200) =
  1,310, then capped at 1,000. `max(1, cols)` removes the divide-by-zero. A top-level count with RECORD as one cell is
  sound because D2 measures the real width after the first reply. **But see CR3:** 1,000 is not what a default read asks
  for today.
- **Fixture arithmetic (compact JSON, `{"f":[{"v":"..."},...]}`, computed by script):**
  - T1, the main first page (rows 1..10,000 of `v<row>-<col>`) is 8,434,700 B against 8,388,608 (`8m`). It is over by
    46 KB (0.55%), so it is red on main with the page message, but only just. After the fix, the first page is 1,000
    rows (about 0.85 MB), and then pages of about 4,600 rows fit under 4 MiB.
  - T2 (1 x 5,000 chars): each row is about 5,015 B on the wire. Main's 10,000-row page is about 50 MB, so main gives
    the page message (red). After the fix, the first page is about 5.0 MB (fits). At at least 10,000 B per row by
    characters alone, the total fires near 19,500 rows whatever the per-field price. Holds.
  - T3 (50 x 100 chars): each row is about 5,458 B on the wire. The first sized page is about 5.5 MB (fits), and the
    total fires near 20,100 rows. **But on main it asks for 10,000 rows (about 54.6 MB) and fails with the page message,
    so it is red on main, not a "guard on main"** (CR4).
  - T4: the guard holds on main (one row over 8 MiB, page message, one data request). The retry mutation turns it red
    on the request count.
- **D6, after `fetchInUnit`: no BigQuery-specific later refusal.**
  - `rootClaim` is `bigQueryClaimBytes(cap + 1)` = min(201,326,592, 25,001 x 8,192 = 204,808,192) = 201,326,592
    (EnginePreReadOps.scala:65-72, SourceReadLimits.scala:142, :222). That is below the 352 MiB pool (`groupClaim` caps
    at its capacity).
  - Charges beyond the allotment grow non-waiting (SourceRowsPool.scala:225-231). They are never re-charged after the
    read (BigQueryConnectorDriver.scala:248-258).
  - `flattenedRows` and `detectColumns` give 50 columns against the 750,000 limit (SchemaReadLimits.scala:9).
  - The generic run limits are not BigQuery's: a frame of 25,000 x 50 is 1.25M live cells. With one row-preserving step
    that is 2.5M against `MaxLiveCells` 2.6M (EngineTreeWalkOps.scala:326-329, RunLimits.scala:20). A post-walk with a
    terminal plus a separate retained Output frame of that size is about 5.6M against `MaxPostWalkCells` 3.9M. A CSV of
    the same shape meets the same limits, so this is out of scope (see notes).
- **HEL-2215 (ed3de9e81) not regressed by the plan.** Its diff is route-level (`SchemaHold`, `SchemaJsonStream`,
  `SchemaShells`, route groups) plus `SchemaReadLimits`. D6 leaves `SchemaCharge`, `SchemaReadLimits` and the issuer's
  scan unchanged. The issuer's parse-density estimate (RestRequestIssuer.scala:176-183) stays where it is. The defaulted
  `bodyBytes` field is safe (round 1's `git grep` of `PageResponse(`, still the same HEAD).

### Verdict: REFUTE

### Change Requests

1. **D5 leaves the refitted constants with no CI guard. Its wording implies there is one.**
   - BigQueryReadHeapSpec asserts its ratio only under `HELIO_MEASURE=1` (BigQueryReadHeapSpec.scala:20-22, :58, :74).
     Its own comment names `BigQueryRowEstimateSpec`'s RestRowEstimate property as "the CI guard" (l.20-21), and D5
     removes exactly that property. Its replacement, "estimate >= the refit's own structural floor", is undefined, and
     read literally it tests the constants against themselves. After this change, nothing in `sbt testFull` or CI fails
     if someone lowers the per-field or per-row price below the measured margin. The mutation "refit constants below the
     1.10x margin" is red only under the opt-in flag.
   - Required: add a deterministic CI test that pins, for every measured shape, `schemaBytes + sum(rowBytes)` >= 1.10 x
     the retained bytes recorded in measurements.md. The test holds those readings as constants and cites the file.
   - Define "structural floor" in the design or drop it.
   - Correct "the margin asserted in BigQueryReadHeapSpec" to say it is opt-in.
   - State that the margin mutation is shown red by the pinned test (CI) and by the heap spec under `HELIO_MEASURE=1`.
2. **The owner-required red for the over-price is not a failing test on unchanged code.**
   - The ruling says "show red first that today's estimate over-prices it at 50 columns". D5's red is "record today's
     ratios", which is evidence, not a red: a >= 1.10 assertion is green on main, where the lowest ratio is 1.49.
   - T1's "also red on main with only the page fix" cannot be observed on main, because T1 fails first with the page
     message.
   - Required: a deterministic unit test, `schemaBytes + 25,001 x rowBytes(50 short columns, v<row>-<col>)` <=
     201,326,592. It is red on main (at least 9,656 B per row, so at least 241 MB) and green after the refit. That also
     makes the stop rule mechanical rather than a judgment.
   - Together with CR1, the window is then pinned from both sides in CI.
3. **D3's seed of 1,000 makes every default read on more than 1,000 rows take two data requests, and the design
   contradicts itself about it.**
   - The run reads `maxRows + 1` (BigQueryConnectorDriver.scala:251-253), and `DefaultRowCap` is 1,000
     (SourceReadLimits.scala:15). So a default read has want = 1,001 and asks for 1,001 in one request today
     (BigQueryReader.scala:86). The design's Context says this.
   - D3 then says "1,000 is what a default-cap read asks for today" and caps the seed at 1,000. That splits the most
     common BigQuery read into a 1,000-row page plus a 1-row page: one more slot and reservation round trip, and in query
     mode one more `getQueryResults`.
   - Required: derive the seed cap as `SourceReadLimits.DefaultRowCap + 1`, never a literal. Fix the sentence. Make T5
     assert that a default-cap read of a narrow result is one data request in both modes.
4. **T3 is mislabelled.** With a stub that honours `maxResults`, unchanged code asks for 10,000 rows of about 5,458 B
   (about 54.6 MB) and fails with `BigQueryPageMessage`. So T3 is red on main for the page limit, not a "guard on main".
   Relabel it: "red on main (page message); as a guard of the refit, red under the mutation that drops the budget check".
   The test plan's labels are what the evaluator audits, and the next reader should not have to re-derive them.

### Non-blocking notes

- T1's red margin is thin: 8,434,700 B against 8,388,608, 0.55% over for rows 1..10,000 in compact JSON. Keep the stub
  compact. T1's red run should assert the page message explicitly, so that a fixture tweak cannot silently turn the red
  green on main.
- The refit should take the highest retained reading of at least 3 runs of the 25,001-row shape (raw output saved
  whole), not one run. At about 2% headroom, a single low reading would set constants that a re-run under the opt-in
  flag puts below 1.10.
- T1 reads 25,001 x 50 rows through about 7 sized pages inside the 30 s deadline. Under `nice -n 19` on a desktop with
  three lanes, this deserves a timing line in the evidence. If the driver allows the deadline to be injected, prefer a
  test-only longer deadline over a flaky test.
- D6 trace (above): no BigQuery-specific later refusal. The PR should claim that the connector read returns 25,000 rows,
  not that any pipeline over it runs. The generic run cell limits (`MaxLiveCells` 2.6M, `MaxPostWalkCells` 3.9M) bound a
  pipeline over a 1.25M-cell frame whatever the source.
- No gate defect: no mtime-ordering evidence at this gate.
