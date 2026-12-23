## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed tree: ed3de9e817d526f75b3065b17c3eec04ff837a70 (main plus the untracked change dir). Inputs read in full: ticket.md
(with the owner ruling), proposal.md, design.md, tasks.md, specs/bigquery-connector/spec.md, skeptic-design-1.md,
skeptic-design-2.md, the lane constraints and the driver brief, HEL-2211's archived measurements.md,
BigQueryReadHeapSpec.scala, BigQueryRowEstimate.scala, BigQueryHeldRows.scala and BigQueryTypes.scala.
Arithmetic script: /home/matt/Development/helio/.concertino/scratch/HEL-2218/skeptic3-arith.cjs (re-runnable, `node <file>`).

### What I verified (with evidence)

**Round 2 change requests**

- **CR1 (CI margin guard): fixed in substance.** D5 now has a "CI margin guard (runs without `HELIO_MEASURE`)". For
  every measured shape it requires `estimate(shape)` >= 1.10 x the highest retained reading. The readings are held as
  named constants copied from measurements.md, with the run each came from. The "structural floor" wording is gone
  (`grep -n "structural floor"` over design/tasks/proposal/spec: 0 hits). The "asserted in BigQueryReadHeapSpec"
  wording is gone too. The mutation "refit price below the 1.10x margin" is in the list, and the CI guard now turns
  it red. Task 3.2 carries the guard.
- **CR2 (red on main for the over-price): fixed.** T6 / task 1.7 is `schemaBytes + 25,001 x rowBytes(50-short-column
  row)` < 201,326,592 B. On main a 9-character cell is priced 188 + 18, so rowBytes = 256 + 50 x 206 = 10,556 B, and
  x 25,001 = 263.9 MB. That is red on main. The test uses the same `take` arithmetic as the read
  (`counted + bytes > budgetBytes`, BigQueryHeldRows.scala:58, schema charged first at l.33), so it matches the real
  refusal. Together with CR1, the price is pinned from both sides in CI, and the stop rule reads as "T6 still red after
  a margin-respecting refit".
- **CR3 (seed cap): fixed, but the claim is too broad (CR3 below).** `SeedCap = SourceReadLimits.DefaultRowCap + 1`
  (1,001), "derived, never a literal" (D3, task 2.2). T5 asserts that a default read is one data request in both modes,
  and the mutation "seed cap 1,000" is listed.
- **CR4 (T3 label): fixed.** T3 is now "red on main, with the page message: main asks for 10,000 rows of about 5,458 B,
  about 54.6 MB". My script agrees: 5,457 B per row. After the fix, the first page is 1,001 x 5,457 = 5.46 MB (fits),
  and the total fires near 20,100 rows, since characters alone are at least 10,000 B per row.

**T1 fixture arithmetic** (`r<5-digit row>c<2-digit col>`, 9 characters, compact JSON)

- A cell `{"v":"r00001c01"}` is 17 B. A row is 6 + 50 x 17 + 49 + 2 = 907 B, plus a comma between rows.
- The 10,000-row page is 9,080,021 B (with about 20 B of envelope) against 8,388,608 B. It is over by 691 KB (8.2%), so
  T1 is red on main with the page message.
- The design's "the margin is small, about 2%" is wrong for this fixture. About 2.3% is the figure for an 8-character
  cell (8,580,021 B). See the notes.
- After the fix: the first page is 1,001 rows (about 0.91 MB). The sized page is floor(4,194,304 / 908) = 4,619 rows
  (4,614 with the envelope ceiling), not "about 4,000". That makes 1 + 6 = 7 data requests for 25,001 rows, against 3
  today. The count of 7 is right.
- Five-digit row numbers cover 25,001 rows, and two-digit column numbers cover 50 columns.

**Same shape across D5, T1 and T6: yes.** D5 defines the "50-short-column shape" as 25,001 rows of 9-character strings
`r<5-digit row>c<2-digit col>`. T1 says "the 50-short-column shape (9 characters every cell)". T6 / task 1.7 say
"rowBytes of the 50-short-column row". Task 1.1 gives the same pattern. Because every cell has the same width, every
row has the same rowBytes, so 25,001 x one row is exact.

**But the 9-character choice moves the D5 sanity estimate over the budget (CR1 below).**

- On the heap, a built STRING cell keeps the wire `String`: `JsString(raw) => scalar(...)` returns `JsString(raw)`
  (BigQueryTypes.scala:109, 119), and `row` stores it (l.138-140).
- Under compressed oops, the String's `byte[]` is 16 + n bytes, padded to 8. That is 24 B for n <= 8 and 32 B for
  n = 9..16.
- HEL-2211's wide shape was `v$i-$c` with i <= 2,000 (BigQueryReadHeapSpec.scala:37), so at most 8 characters
  (`v2000-50`), and every cell had a 24 B array. It retained 13.28 MB / 2,000 = 6,963 B per row.
- A uniform 9-character fixture adds 8 B to every cell: +400 B per row, so about 7,363 B per row.
- At 1.10x, 25,001 rows cost 202,489,758 B. That is **100.6% of 201,326,592 B**. The most a row can retain and still fit
  at the margin is 7,320 B (script).
- D5's "about 196.9 MB of 201.3 MB (2.2% headroom)" was computed in round 2 for the old mixed-width fixture. It is stale.
  On paper, the plan as written now meets its own stop rule. Taking the highest of three or more readings only pushes the
  number up.
- For comparison, a fixed 8-character cell (for example `r<5-digit row><2-digit col>`) gives a 10,000-row page of
  8,580,021 B (2.3% over, still red on main) and a predicted 191.5 MB (95.1%).

**Measurement plan and stop rule: one route to pass by selection is still open (CR2 below).**

- "At least 3 times, fit to the HIGHEST retained reading of each shape" closes the "pick the low run" route only if
  every run counts. As written, an executor could run five times and keep three. Nothing ties the readings to every
  run made, or to later `HELIO_MEASURE` runs (for example the green run with the live check at 1.10).
- The stop rule forbids trimming the margin, picking a lower reading and moving the limit. It does not forbid changing
  the fixture after a reading: narrower cells (see the 8-versus-9-character arithmetic above), fewer rows, or another
  column type. It also does not forbid changing the measurement method (GC passes, sleep, what counts as the baseline).
  At a margin of about 1%, either change decides the outcome.

**D3 default-read claim (CR3 below).**

- The table seed is floor(4,194,304 / (max(1, cols) x 64)). That is >= 1,001 only for cols <= 65. At 66 columns it is
  992, so a default table-mode read of 66 or more columns takes two data requests.
- Today, a default read is `min(1,001, 10,000)` = 1,001 rows in one request.
- D3 ("A default read (want = 1,001) therefore asks for exactly what it asks for today, in one data request") and the
  spec scenario "A default read is still one request" ("in either mode", no width qualifier) are both unconditional.
  The same requirement's text says table mode asks for fewer when the column count says so. So the scenario contradicts
  its own requirement for wide tables, and no implementation of D3 can meet it.
- Query mode is fine: its seed is SeedCap.

**Other checks**

- D6 and the HEL-2215 non-regression are unchanged since round 2, and I found nothing new.
- The 25,001 x 50 heap shape is built in CI without the flag (BigQueryReadHeapSpec.scala:51-59 builds every shape). The
  peak is about 330 MB (round 2's arithmetic), which the 2g test JVM holds.
- BigQueryReadHeapSpec.scala:20-21 still names `BigQueryRowEstimateSpec`'s property as "the CI guard". Task 3.2 removes
  that property, so the comment has to change with it (note 2).
- No placeholders, TODOs or deferred decisions found in the five artifacts.
- No gate defect: no mtime-ordering evidence is involved at this gate.

### Verdict: REFUTE

### Change Requests

1. **D5's sanity estimate is stale for the fixture now in the plan, and on paper the plan reaches its own stop rule.**
   - Recompute the D5 estimate for the uniform 9-character fixture. Each cell's `byte[]` is 32 B, not 24 B
     (BigQueryTypes.scala:109, 119, 138-140), so about 7,363 B per row retained. At 1.10 x 25,001 that is about
     202.5 MB against 201.3 MB, or 100.6%.
   - Then decide the fixture width now, before any measurement, and write the reason into design.md.
   - Option (a): keep 9 characters, state that the stop rule is predicted to fire, and either raise the stop now
     (cheaper than a red-first execution cycle) or say why the prediction may be wrong.
   - Option (b): move to fixed 8-character cells, for example `r<5-digit row><2-digit col>`. The 10,000-row page is
     8,580,021 B (2.3% over 8 MiB, still red on main), and the prediction is about 191.5 MB (95.1%). State the reason:
     the width at which a 10,000-row page first passes 8 MiB. Update T1, task 1.1, D5's shape definition and the
     "about 2%" and "about 4,000 rows a page" figures to match.
   - Either option is a planning decision. The width choice is load-bearing for the owner's stop rule, so it must be
     made and disclosed here, not discovered after measuring.
2. **Close the selection routes in the measurement plan and the stop rule.**
   - Every `HELIO_MEASURE=1` run made on the measured shapes is saved whole and counts. "The highest reading" means the
     highest over all of them, at least 3, never a chosen subset.
   - A later `HELIO_MEASURE` run that reads higher (green, mutation or re-run) replaces the CI guard's constant, and T6
     is judged again against it.
   - Extend the stop rule: once the first reading is taken, the 50-short-column shape (cell width, row count, column
     count and type), the other shapes and the measurement method (`usedAfterGc`, the baseline, the raw-page drop) are
     frozen. Changing any of them to make T6 pass is a breach, exactly as trimming the margin would be.
3. **Qualify the default-read claim to the column counts where it holds.**
   - D3's sentence "A default read ... in one data request" and the spec scenario "A default read is still one request"
     hold in table mode only up to 65 top-level columns (floor(4,194,304 / (66 x 64)) = 992 < 1,001).
   - Either qualify both, for example "a table of at most 65 top-level columns, and any query", with T5's stub fixture
     naming its column count, or state and accept that a default table read of 66 or more columns takes two requests.
   - As written, the scenario contradicts the requirement text above it, and a literal evaluator cannot pass it.

### Non-blocking notes

- T3 could also name the guard mutation round 2 suggested: drop the budget check, and T3 turns red on the request
  count or message.
- Task 3.2 should say that BigQueryReadHeapSpec's header comment (l.20-21, "The property test in
  `BigQueryRowEstimateSpec` is the CI guard") is rewritten to name the new CI margin guard.
- T6 uses `<` while the read refuses at `counted + bytes > budgetBytes`, so `<=` would mirror the code. `<` is the
  stricter of the two, so this is harmless.
