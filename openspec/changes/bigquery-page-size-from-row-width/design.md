## Context

`BigQueryReader.page(want)` is `math.min(want, 10000)` (BigQueryReader.scala:86), the `maxResults` of `jobs.query`
(l.121), of the `getQueryResults` poll (l.149) and page (l.151), and of `tabledata.list` (l.191). The default row cap is
1,000 (`SourceReadLimits.DefaultRowCap`): a default read asks for 1,001 rows and is unaffected. The ceiling is 25,000
(`RowCapCeiling`), so a raised cap asks for 10,000-row pages: 50 short columns make a page of about 10 MB.

Every reply goes through `RestRequestIssuer.issuePage` with `reads` on and `limit = defaultLimit`
(`RestResponseReads.maxStrictBytes` = Pekko's default `max-to-strict-bytes = 8m`; application.conf does not set it). A
body over it is mapped to `SourceReadLimits.BigQueryPageMessage`. The issuer's parse-density check does not bind first
(design gate 1: about 79 MB of parse estimate for a 4 MiB page against a 384 MiB budget).

The 192 MB total is `BigQueryHeldRows` (HEL-2211), which charges `BigQueryRowEstimate.rowBytes` per raw row: 256 B per
row, 188 B per schema field (the `restRowBytes` value and key prices) and 2 B per character. At 50 columns that is at
least 9,656 B per row: 25,001 rows (the run reads `maxRows + 1`) cost 241 MB or more (design gate 1), though HEL-2211's
own measurement shows the wide shape over-priced 1.49x. Owner rulings: tighten the estimate here (escalation 1, b).

## Goals / Non-Goals

**Goals:** per owner ruling 2 (ticket.md); pages under 8 MiB for ordinary rows; a heap-following estimate >= 1.10x
every measured shape; both limits and messages unchanged; a read really over 192 MB still refused. Red first.

**Non-Goals:** retrying or splitting a refused page; changing any limit or the pool size; real-BigQuery measurement;
REST, SQL or Sheets estimates (`restRowBytes` is not changed; only `BigQueryRowEstimate` is refitted).

## Decisions

**D1. Byte-based, adaptive page size, seeded from the column count.** A column-count-only size must assume a cell
width; it is wrong for long strings, and RECORD/REPEATED columns have no fixed width. The bytes a row takes are known
after every reply, so they are used; the column count only seeds the first page.

**D2. The measure is the reply's own byte size per row, kept as a running maximum.** `perRow = max over replies with
rows of ceil(bodyBytes / rowCount)`. The whole body counts whitespace, the schema and every other field, so it over-
estimates whether BigQuery pretty-prints or not. The maximum never shrinks, so the size cannot climb back after a
narrow page. `PageResponse` gains `bodyBytes: Long = -1L`, set by the issuer from `entity.data.length` (gate 1: no code
matches, copies or compares a whole `PageResponse`). A reply with no rows does not change `perRow`.

**D3. Page size.** `TargetPageBytes = defaultLimit / 2` (derived from the issuer, never a second hardcoded 8 MiB).
- After a reply with rows: `clamp(floor(TargetPageBytes / perRow), 1, min(want - held, 10000))`.
- Before one (every request until then, the incomplete-job polls included, which change from `page(want)`):
  `clamp(min(SeedCap, seedRows), 1, want - held)` with `SeedCap = SourceReadLimits.DefaultRowCap + 1` (1,001, derived,
  never a literal). Table mode: `seedRows = floor(TargetPageBytes / (max(1, cols) x 64))`, where `cols` is the number
  of TOP-LEVEL schema fields (one `{"v": ...}` cell each on the wire; a RECORD is one cell, its width measured by D2).
  Query mode has no schema before the first reply: `seedRows = SeedCap`. No first page asks for more rows than today.
  A default read (`want` = 1,001) is one data request, as today, in query mode and in table mode up to 65 top-level
  columns (floor(4,194,304 / (65 x 64)) = 1,008). A default table read of 66 or more columns takes two or more data
  requests (at 66: 992 rows, then 9): accepted, because those tables are the ones whose 1,001-row page can pass 8 MiB.
- 50 short columns (8-character cells, 858 B a row compact): first page 1,001, then about 4,880 rows a page: about 6
  data requests for 25,001 rows vs 3 today (the exact counts are recorded by T1).

**D4. A page still over the limit is refused as today.** `BigQueryPageMessage`, no retry, no split; a one-row page
over 8 MiB fails on its request.

**D5. Refit `BigQueryRowEstimate.rowBytes` to a fresh measurement (owner ruling).**
- Method: HEL-2211's, unchanged (`BigQueryReadHeapSpec`: retained heap after a double GC minus the heap before the raw
  page is built, raw page dropped before the reading), same JVM flags (`nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`).
- Fixtures, FROZEN before the first reading (in `BigQueryReadHeapSpec` at 508224618; never changed after), 25,001 rows
  each unless said: S8 = 50 STRING `f"r$row%05d$col%02d"` (8 chars, the "50-short-column shape"); S9 = 50 STRING
  `f"r$row%05dc$col%02d"` (9 chars, the boundary shape); S12 = 50 STRING `f"row$row%05dc$col%02dx"`; N50 = 50 STRING all
  null; NUM50 = odd columns INT64 `(row*100+col).toString`, even columns FLOAT64 `f"$row.$col%02d"`; L40 = 5,000 rows, 50
  STRING of `f"r$row%05dc$col%02d"` padded with `x` to 40. The 8-vs-9 boundary is a JVM fact (a built STRING cell keeps
  the wire string, `BigQueryTypes.scala:109,138-140`; its byte array is 24 B to 8 chars, 32 B from 9 to 16).
- Every `HELIO_MEASURE=1` run is saved whole (numbered, plain redirect) and counted, none dropped; each shape's reading
  is the highest over ALL runs. A later run that reads higher replaces the guard's constant, and T6 and the stop rule
  are judged again.
- Measured (commit 508224618, `.concertino/runs/HEL-2218/evidence/heap-run-1..3.txt`, highest of 3 runs, B/row):
  S8 6,964; S9 7,357; S12 7,358; N50 3,762; NUM50 7,760; L40 8,556; plus the HEL-2211 shapes re-read in the same runs.
  Owner ruling 2 (escalation 2, `a-refit-with-margin-accept-boundary`): refit at >= 1.10x, accept that S9/S12 stop near
  24,900 rows and NUM50 near 23,600 with the total-size message; S8 and N50 read 25,000.
- Fit: a price that FOLLOWS THE HEAP (gate 4 CR1 option a), not one linear 2 B/char + flat per-field price:
  `rowBytes = ceil(HeapMargin x (RowBase + sum over schema fields of (FieldEntry + cellHeap)))`, `HeapMargin = 1.10` a
  named constant, never lowered. `cellHeap`: null 0; boolean 0 (shared instances); a STRING (and any scalar kept as
  text, a timestamp's ISO text priced at >= 32 characters) = `StringBase + align8(16 + n x w)` with `w` = 1 when every
  char is <= U+00FF (compact Latin-1) else 2; an INT64/FLOAT64/NUMERIC built as `JsNumber` = a per-kind constant plus a
  term in its digits (from the measured NUM50 and numbers shapes; long numbers stay priced by their digits); a RECORD or
  REPEATED cell = the string rule over `textBound`'s character bound with `w` = 2 (unchanged conservatism); anything
  passed through unchanged = `RestRowEstimate`'s walk (unchanged). From the readings: N50 gives FieldEntry about 75 B;
  S8/S9 give StringBase + array 64 / 72 B (24 B / 32 B arrays). The executor fits `RowBase`, `FieldEntry`, `StringBase`
  and the number constants so EVERY shape (new and HEL-2211) has estimate/retained >= 1.10 at its highest reading.
  Long text: gate 5 found the fixture `("t"+i)*100000` makes most rows 300,000 characters (1.0004 B/char), so it is
  priced by the plain string rule; the executor confirms this with a probe and corrects the "200,000" wording in the
  shape name/comment and `measurements.md`. Constants get a visible cushion above the fitted 1.1002-1.1013 ratios so
  the live check cannot flicker. A non-Latin-1 50-column shape (8 chars incl. `Ж`, 25,001 rows) is ADDED to the
  measured table (existing shapes stay frozen) to cover `w` = 2. `schemaBytes` is unchanged.
- Expected outcomes, asserted (owner ruling 2): S8 x 25,001 under 201,326,592 B (fits); S9, S12 and NUM50 x 25,001
  over (total-size message); the exact max rows per shape are written in `measurements.md` and the PR.
- CI margin guard (runs without `HELIO_MEASURE`): for every measured shape, `estimate(shape)` >= 1.10 x that shape's
  highest retained bytes, the readings held as named constants copied from `measurements.md` (with the run they came
  from). Lowering a price below the margin fails CI. `BigQueryReadHeapSpec`'s live check moves to >= 1.10 as well.
- `BigQueryRowEstimateSpec`'s property "estimate >= `RestRowEstimate.bytes` of the built row" no longer holds by design
  (`RestRowEstimate` prices 188 B per value) and is removed; the CI margin guard replaces it as the CI check of the
  price. Its other examples are re-expressed against an independent heap walk of the built row (gate 5 condition 2),
  with the generated-shape property kept against that walk; a 1,000,000-character Latin-1 cell is priced at >= 1.10 x
  its array; a long number (over 18 digits) is priced 150 B plus 1 B per character of its raw text, above its measured heap (evaluation 1 CR3: the code's rule, heap-safe; the 2 B/digit wording was dropped); an INT64 that fails to parse is priced as a string. The PR says so.
- Stop rule: if no heap-following fit with the 1.10x margin over the highest reading of all runs (new runs included)
  lets the S8 budget-fit test pass, stop and report the numbers to the orchestrator. Never trim the margin, drop or
  re-pick a run or reading, change a frozen fixture or the method, or move the limit. Prediction at the measured
  numbers: S8 about 1.10 x 6,964 x 25,001 = 191.5M B (95.1%).

**D6. The fetched rows are not refused later.** The executor traces what happens to a BigQuery result after
`fetchInUnit` (the run path through `EngineSourceLoadOps`, `EnginePreReadOps.rootClaim`, the rows pool) and reports
any later charge or limit a 50 x 25,000 result would meet. A later refusal is a finding raised to the orchestrator.
HEL-2215's parse and schema charging (`SchemaCharge`, `SchemaReadLimits`, the issuer's scan) is not changed.

**D7. Shape.** The pure page-size rule is a small new object (for example `BigQueryPageSize`) with its own unit spec that
asserts exact sizes. `BigQueryReader` keeps `perRow` per read (one instance serves one read) and uses the rule at all four
`maxResults` sites. The driver's `issue` passes `bodyBytes` through. Every file this change creates or grows stays
under ~400 lines.

## Test plan (red first unless labelled guard)

- T1 (red): stub honouring `maxResults`, compact JSON, the 50-short-column shape (8 characters every cell, so every
  page has the same width), 25,001 rows, row cap 25,000; query and table mode return 25,000 rows, truncated, every
  reply body under 8 MiB; data-request counts recorded before/after. The test asserts that the stub's 10,000-row page
  is over 8 MiB (8,580,021 B, 2.3% over, so it is checked, not assumed). Red on main with the page message; red with
  only the page fix (total message).
- T1b: S9 cells, 25,001 rows, row cap 25,000, both modes: fails with the total-size message (owner ruling 2).
- D6 scope: the claim is that the connector read returns 25,000 rows. The engine's general run limits (`MaxLiveCells`,
  `MaxPostWalkCells`) apply to any source of this size and are not changed or claimed.
- T2 (red): total limit across small sized pages: stub honouring `maxResults`, 1 STRING column `f"r$row%05d"` padded
  with `x` to 8,000 characters (gate 5: 5,000 no longer reaches the total under the refit; 10,000 makes the first page
  over 8 MiB), 25,001 rows, row cap 25,000, both modes: fails with `BigQueryTotalMessage`, no further page requested;
  the test asserts in code that its first page is under 8 MiB and its priced total over 192 MB. Red on main (page
  message on a 10,000-row page).
- T3 (red on main, with the page message: main asks for 10,000 rows of about 5,458 B, about 54.6 MB): 50 STRING
  columns of `f"r$row%05dc$col%02d"` padded with `x` to 100 characters, 25,001 rows, row cap 25,000 (at least 250 MB by
  characters; about 5.5 MB a 1,001-row page, so the first page fits): fails with the total message in both modes.
- T4 (guard, labelled): one row of one STRING cell of 9,000,000 `x` characters (one reply over 8 MiB), row cap 25,000,
  both modes: page message, one data request. Mutation: retry once with `maxResults=1` on the page message.
- T5: unit spec of the page rule with exact sizes (seed per mode, zero-field schema, running maximum, clamps 1 / rows
  wanted / 10,000), plus stub tests with S8 cells and 2,000 rows available at the default row cap (1,000): ONE data
  request in query mode and in table mode at 50 columns (guard on main, labelled); at 66 columns in table mode, two.
- T6 (red): the budget-fit test (`schemaBytes + 25,001 x rowBytes(S8 row)` < 201,326,592 B; fails on main at 249.3 MiB)
  and the CI margin guard of D5 (estimate >= 1.10 x the recorded highest reading for every measured shape).
- Mutations, each turning a test red: rule back to `min(want, 10000)`; target = full limit; running max replaced by last
  page; seed without the `SeedCap`; seed cap 1,000 (the default read takes two requests); refit price below the 1.10x
  margin; `bodyBytes` not set (-1).

## Risks / Trade-offs

- More round trips (D3); each takes and returns one slot within the 30 s deadline. Not measured against real BigQuery.
- A lower estimate lets more BigQuery rows share the 352 MB rows pool; the measured margin is the safety.

## Planner Notes

- Self-approved: D1 over the column-count option; `PageResponse` gains a defaulted field.
- Owner-ruled (escalation 1, option b): refit the row estimate here, margin >= 1.10x, limits unchanged.
- Owner-ruled (escalation 2, option a): heap-following refit at >= 1.10x; 8-character strings and nulls read 50 x 25,000,
  longer strings and numbers stop earlier with the total-size message; the PR states the boundary and that the engine's
  `MaxLiveCells` / `MaxPostWalkCells` can still stop some pipeline shapes. 1.05x, a 224 MB limit and page-fix-only
  were declined. Design gates 1-4's change requests are folded into D3, D5 and the test plan.
