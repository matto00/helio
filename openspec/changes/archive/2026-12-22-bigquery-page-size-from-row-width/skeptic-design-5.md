## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed tree: 508224618b004797b1b7b9058fe83ae9d6425f20 (ed3de9e81 plus the measurement-only commit, which touches only
`BigQueryReadHeapSpec.scala`, +15/-1), plus the untracked change dir.

I read these in full:
- ticket.md (owner rulings 1 and 2), proposal.md, design.md, tasks.md, specs/bigquery-connector/spec.md, skeptic-design-4.md
  and workflow-state.md
- the lane constraints and the driver brief p2218.txt
- heap-run-1..3.txt
- BigQueryReadHeapSpec.scala at HEAD, BigQueryRowEstimate.scala, BigQueryTypes.scala:58-142, BigQueryRowEstimateSpec.scala,
  and BigQueryReader.scala's `maxResults` sites (l.86, 121, 149, 151, 191)

Arithmetic (re-run each with `node <file>`):
- /home/matt/Development/helio/.concertino/scratch/HEL-2218/skeptic5-arith.cjs: fit feasibility and the per-shape ratios
- /home/matt/Development/helio/.concertino/scratch/HEL-2218/skeptic5-t2.cjs: T2 under the refit

### What I verified (with evidence)

**Round 4 CR3: the boundary went to the owner with measured numbers before execution. Fixed.**
- events.jsonl line 16 is `escalation.raised` id `...-3edbc6`. Its question carries the measured numbers: "9-12 character
  strings are 0.5% over and 50 numeric columns 6% over".
- Line 18 is `escalation.answered` `a-refit-with-margin-accept-boundary`, `answer_source: human`, channel chat.
- Line 17 is an `answer_discarded` 31 ms after the raise, before the human answer. It does not affect the ruling.
- ticket.md "Owner ruling 2" and constraint C2 record the answer.

**Round 4 CR2: every fixture is written out. Fixed.**
- D5 writes out S8, S9, S12, N50, NUM50 and L40: values, row counts and types.
- They match `BigQueryReadHeapSpec.scala:34-45` at 508224618 character for character:
  - S8 `f"r$r%05d$c%02d"`
  - S9 `f"r$r%05dc$c%02d"`
  - S12 `f"row$r%05dc$c%02dx"`
  - NUM50: odd columns INT64 `(r*100+c)`, even columns FLOAT64 `f"$r.$c%02d"`
  - L40: 5,000 rows, padded to 40
- The test plan writes out T1, T1b and T2-T6 (cell pattern, width, row count, row cap and modes).

**Round 4 CR1: the price follows the heap. Sound, and feasible at the measured numbers.**
- Measured numbers (MiB from the runs, x 1,048,576 / rows; highest of 3 runs):
  - S8 6,964, S9 7,357, S12 7,358, N50 3,762, NUM50 7,760, L40 8,556
  - wide 6,957, narrow 205, numbers 525, timestamps 223, nulls(10) 807
  - The 3 runs agree to within 0.06%. D5's figures are right.
- The measurements confirm D5's structure against BigQueryTypes' built shapes:
  - A row is a `VectorMap` keyed by the schema's shared `f.name`, so there is no per-row key string (BigQueryTypes.scala:138).
    The FieldEntry is about 74 B: N50 at 50 fields and nulls(10) at 10 fields both fit `R + k x 74`.
  - A STRING cell is `JsString(raw)` around the wire string (l.109): StringBase 40 B, plus `align8(16 + n)`.
    The 8-vs-9 step is +8 B a cell: S8 to S9, (7,357 - 6,964) / 50 = 7.9 B.
    S12 equals S9 (same 32 B array). L40 fits `align8(56)` to within 0.1%.
  - INT64 and FLOAT64 are `JsNumber(BigDecimal)` (l.105-106) at about 80 B a cell: (7,760 - 3,762) / 50 = 80.
- Feasibility. I searched integer (RowBase, FieldEntry, StringBase, NumberBase) for the smallest S8 price at which every
  measured shape keeps price/retained >= 1.10 at its highest reading:
  - Result: R 115, FE 73, SB 40, NB 80. S8 x 25,001 = 191,557,662 B = **95.15%** of 201,326,592, which matches D5's prediction.
  - Ratios: S8 1.1002, S9 1.1013, S12 1.1011, N50 1.1011, NUM50 1.1007, L40 1.1012, wide 1.1013, narrow 1.356,
    numbers 1.204, timestamps 1.364, nulls 1.152, long text 1.1005.
  - Max rows under 192 MB: S9/S12 24,848, NUM50 23,569, L40 21,367, S8 26,275, N50 48,606.
    That matches owner ruling 2 ("about 24,900", "about 23,600").
- S9 over and NUM50 over are forced by the margin, so the fit cannot be bent to pass them:
  - S9: 1.10 x 7,357 x 25,001 = 202.3M > 201.3M
  - NUM50: 1.10 x 7,760 x 25,001 = 213.4M
  - So T1b's assertion and "Nine-character values ... meet the total" hold for any fit that keeps the margin.
- **The long-text "anomaly" is not an anomaly. It is a misread fixture.**
  - The fixture is `("t" + i) * 100000` for i in 1..40 (BigQueryReadHeapSpec.scala:55). Rows 1-9 hold 200,000 characters,
    but rows 10-40 hold `"t10"`... x 100,000 = **300,000 characters**.
  - Average 277,500 characters a row. Retained 277,610 B a row = **1.0004 B/char**, exactly `align8(16 + n)` with w = 1.
  - The existing estimate agrees: 21.19 MiB / 40 = 555 KB = 2 B x 277,500.
  - Under the plain string rule the shape keeps 1.1005. No per-character term is needed.
  - The plan to probe first (task 2.5, before 2.6a) is still right: systematic-debugging requires the probe, and it will
    find this in minutes. The design's statement "1 string of 200,000 characters ... about 1.39 B/char" is a false
    premise. It must not become a fitted constant (condition 3).
- HEL-2211's shapes all keep >= 1.10 under the fit, narrow included (1.356).
- Nested keeps a large margin under "string rule over textBound with w = 2" (about 2.2 x textBound, which is not less than
  today's 2 x textBound).

**The stop rule and the CI guard are still mechanical. Verified.**
- T6 (S8 budget-fit < 201,326,592) and the CI margin guard (estimate >= 1.10 x recorded reading, every shape) cannot both
  be green unless a margin-held fit exists.
- `HeapMargin = 1.10` is named and never lowered.
- New higher readings replace the constants and re-judge the stop rule. At 4.85% S8 headroom, run noise (0.06%) cannot
  fire it.

**HEL-2211 and HEL-2215 are not regressed by the plan as designed.**
- The 192 MB total (`BigQueryHeldRows`) and the 8 MiB page limit are unchanged.
- T3 (50 x 100 characters: 1.1 x (115 + 50 x 233) = 12,942 B a row, 323.6M at 25,001 rows; 1,001-row page about 5.5 MB)
  proves a read really over 192 MB is refused after sized pages.
- HEL-2215's `SchemaCharge` / `SchemaReadLimits` live in schema inference (SchemaUnit, JsonFlattener, RestSchemaInference),
  not in the BigQuery row path. D6 leaves them untouched, and T1 runs the whole read in both modes, so any per-page charge
  would surface there.
- The incomplete-job poll at BigQueryReader.scala:149 (`page(want)`, not `want - held`) is named in D3.

**New defects introduced by the refit (both settleable by the executor; see the verdict).**
- **T2 no longer reaches the total.** 1 column of 5,000 characters x 25,001 rows was sized against today's 2 B/char.
  - Under any margin-held heap price it is about 5,769 B a row, so **144.2M < 201.3M**: the read succeeds and T2 goes red
    after implementation (skeptic5-t2.cjs).
  - The window that works for one column (first 1,001-row page under 8 MiB and 25,001 rows over 192 MB) is about
    7,100-8,300 characters, for example 8,000: 226.7M and a first page of 8,020,012 B.
  - 10,000 characters overshoots: its 1,001-row first page is 10.0 MB, so T2 would get the page message.
- **D5 says BigQueryRowEstimateSpec's other examples "stay", but they cannot under the new price.**
  - "price a very large cell" asserts `>= 2,000,000` for 1,000,000 `x` characters (BigQueryRowEstimateSpec.scala:86).
    The heap-following Latin-1 price is about 1.1M.
  - The "named shapes" and "record" examples (l.67-79) use `holds`, i.e. `>= RestRowEstimate.bytes(built)` (l.15-18).
    That is the same 188 B-per-value oracle D5 itself says no longer holds by design.
  - So the removal must cover these assertions, and the corner shapes they guarded need another CI oracle:
    - long numbers (400 and 60+40 digits)
    - control characters
    - passed-through arrays and objects
    - non-Latin-1 text
    - missing cells
  - The measured-shape guard does not cover any of them.

**Other checks**
- No TODO/TBD/"figure out" in the four artifacts (grep). The two "later" hits are substantive.
- Task order: 1.8 (measurement) is done; 2.5 (probe) comes before 2.6a (fit).
- No gate defect: no mtime-ordering evidence is involved.

### Verdict: CONFIRM

These are carry-forward conditions, binding on execution, and the final gate will check them.

**Explicit statement for the orchestrator:** I would REFUTE only on conditions 1 and 2. Both can be settled by the
executor during implementation without a design or product decision: each has a single, derivable resolution, written
below. The design decision this round was meant to settle is sound and feasible: a heap-following price, the 1.10x
margin and the accepted boundary. So I do not send this to the owner.

### Carry-forward conditions (binding on the executor; the evaluator and final skeptic verify)

1. **T2 fixture width (design.md test plan T2; task 1.3).**
   - Replace 5,000 characters with a width that, under the fitted price, both:
     - (a) keeps the first 1,001-row reply under 8 MiB;
     - (b) prices 25,001 rows over 201,326,592 B.
     About 8,000 characters at the measured fit.
   - T2 asserts both preconditions in code, so it cannot pass vacuously, and asserts that more than one sized page was
     requested before the refusal.
   - It is still red on main (a 10,000-row page of about 80 MB gives the page message).
   - Record the change and its reason in measurements.md and the PR. This is a test-oracle correction forced by the
     owner-ruled refit, not a fixture moved to make a test pass.
2. **BigQueryRowEstimateSpec (D5's "other examples stay"; task 3.2).**
   - The `holds` examples (l.67-79) and the `>= 2,000,000` example (l.84-87) are re-expressed against the new price:
     - the large cell asserts `>= HeapMargin x (StringBase + align8(16 + 1,000,000))`;
     - the corner shapes (400-digit and 60.40-digit numbers, control characters, a non-Latin-1 string, passed-through
       array and object, missing cells) assert `estimate >= HeapMargin x` an independent layout walk of the BUILT row.
       Recommended: keep the 4,000-shape generated property against that built-row walk, so the raw-side estimate is
       still checked to mirror `BigQueryTypes`' build on unmeasured shapes.
   - Long numbers keep a digit term at least as large as today's 2 B/digit unless a measured long-number shape says
     otherwise (no measured shape exceeds 33 digits).
   - An INT64 that fails to parse falls back to `JsString(raw)` (BigQueryTypes.scala:105) and must be priced by the
     string rule.
   - The PR names every assertion changed or removed.
3. **Long text.** The probe (task 2.5) should confirm the fixture holds 300,000 characters in 31 of its 40 rows (1.0004
   B/char). Price long text with the plain string rule. Add no per-character term fitted to 1.39. Correct the "200,000"
   wording in measurements.md, and in the CI-guard constant's name or comment.

### Non-blocking notes

- The fit's ratios land at 1.1002-1.1013. With `HELIO_MEASURE=1` the live check at >= 1.10 could flicker on a re-run.
  Round each fitted constant up a little, so every shape clears 1.10 by a visible cushion (S8 has 4.85% budget headroom).
  This keeps `HeapMargin` at 1.10 and the method unchanged.
- proposal.md "What Changes" still says "a 50-column, 25,000-row read fits" with no width. Qualify it with "8-character
  values, or nulls", as the spec does.
- Update the header comment at BigQueryReadHeapSpec.scala:19-21 ("The property test in `BigQueryRowEstimateSpec` is the
  CI guard") to name the new CI margin guard.
- No measured shape has non-Latin-1 text (w = 2). It rests on the JVM compact-strings fact, which is fine. A measured
  UTF-16 shape would cost one more frozen fixture and close it.
