## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed tree: ed3de9e817d526f75b3065b17c3eec04ff837a70 (main plus the untracked change dir). I read these in full:
ticket.md (with the owner ruling), proposal.md, design.md, tasks.md, specs/bigquery-connector/spec.md, skeptic-design-3.md,
workflow-state.md, the lane constraints and the driver brief p2218.txt. I read these code files: BigQueryRowEstimate.scala,
BigQueryTypes.scala:90-150, SourceReadLimits.scala:232 and :277-289, BigQueryReadHeapSpec.scala:1-80, and HEL-2211's
archived measurements.md.

Arithmetic scripts (re-runnable with `node <file>`):
- /home/matt/Development/helio/.concertino/scratch/HEL-2218/skeptic3-arith.cjs (round 3)
- /home/matt/Development/helio/.concertino/scratch/HEL-2218/skeptic4-arith.cjs (this round)

### What I verified (with evidence)

**Round 3 CR1: cell width chosen before measuring, with a written reason. Fixed as written, but it exposes a new problem (CR1 below).**

- D5 fixes the AC shape as 8-character cells `r<5-digit row><2-digit col>`, 25,001 rows. It gives the byte[] reason:
  24 B up to 8 characters, 32 B from 9.
- The 9-character shape is kept as a measured, reported boundary shape, tested by T1b and task 1.1b.
- Figures checked with skeptic3-arith.cjs:
  - 8-character cell `{"v":"r0000101"}` = 16 B. Row = 6 + 800 + 49 + 2 = 857 B, plus a comma, so **858 B a row**.
  - 10,000-row page = **8,580,021 B** (20 B envelope assumed), 2.28% over 8,388,608 B. Red on main holds. T1 asserts
    the overage rather than assuming it, which is right, because the real envelope (query-mode schema) only adds to it.
  - Sized page: floor(4,194,304 / 858) = 4,888, or 4,882 with the envelope ceiling. So 1 + 5 = **6 data requests**
    against 3 today. D3's "about 4,880 a page, about 6 requests" is right.
- **Is the 8-character fixture honest, or chosen to pass? Both.** The planner picked the widest cell that passes, and
  picked it *because* 9 fails. In that sense it is a fixture chosen to pass. It is not hidden: it is named, its reason
  is written down, and the failing neighbour is measured and tested. That is honest only if the owner actually sees the
  boundary before merge:
  - The ticket's own example is "10,000 rows x 50 columns is about 10 MB per page". That is about 1,000 B a row on the
    wire, so values of about 10-11 characters (my inference from the ticket's wording).
  - At that width each cell holds a 32 B byte[]. Under any margin-held estimate, that table is refused at the total
    (it fails the same way as the 9-character shape). The user in the ticket would still get a read-limit error, now the
    total message instead of the page message.
  - The owner's ruling was "if 50 x 25,000 still prices over 192 MB, stop and report". The plan reads "50 x 25,000" as
    "8-character values". That is a narrowing of the ticket, which is close to option a ("restate the shape"), and the
    owner did not choose option a.
  - workflow-state.md has `AGENT_MERGE: true`, so a sentence in the PR body is not seen by the owner before merge.
  - **So the boundary must go to the owner as an escalation with the measured numbers, not only into the PR (CR3).**

**Round 3 CR2: selection routes in measurement. Fixed for the shapes the design names. One gap remains (CR2 below).**

- D5 now says all of this:
  - Freeze the fixtures (cell width, row count, column count, column type) and the method before the first reading.
  - Run at least 3 times. Every run is saved whole, numbered and counted, with none dropped.
  - Each shape's reading is the highest over all runs.
  - A later run that reads higher replaces the guard constant, and T6 and the stop rule are judged again.
- The stop rule forbids trimming the margin, dropping or re-picking a run, changing a frozen fixture or the method, and
  moving the limit. Task 1.8 matches.
- Gap: the values of the other new 50-column shapes are never given in the design: "50 nulls; 50 INT64/FLOAT64; 50
  strings of 40 characters" (design.md:71) has no row counts, numeric values or digit lengths. Those shapes can set the
  price (CR1). So the executor would choose them after reading this arithmetic, before the "freeze".

**Round 3 CR3: default-read claim limited. Fixed.**

- D3 says one data request "in query mode and in table mode up to 65 top-level columns". It gives
  floor(4,194,304 / (65 x 64)) = 1,008 and, at 66 columns, 992 rows and then 9.
- The spec scenario "A default read is still one request" now says "in query mode, or in table mode from a table of at
  most 65 top-level columns".
- T5 and task 1.6 name 50 columns, and say a 66-column table takes more than one request.
- My script gives seeds of 1,310 / 1,008 / 992 at 50 / 65 / 66 columns. The requirement text and the scenario no longer
  contradict each other.

**New: D5's go/no-go prediction contradicts D5's own fit rule (CR1).**

- D5 keeps 2 B per character and refits only the per-field price and the per-row overhead. So a 50-column STRING row is
  priced `K + 2 x chars`, with K = rowOverhead + 50 x fieldPrice (BigQueryRowEstimate.scala `content`: `JsString(s) => 2L * s.length`).
- D5 also requires estimate/retained >= 1.10 on EVERY shape in the table, "the new ones" included, so the 9-character
  boundary shape is in the fit set. The spec says the same: "every measured shape ... and the 50-column shapes".
- From HEL-2211's wide shape (6,963 B a row, all cells <= 8 characters):
  - The 9-character shape retains about 7,363 B a row (+8 B a cell), but its price is only 100 B a row higher than the
    8-character shape's.
  - So the 9-character shape, not the 8-character one, sets K. It needs K >= 7,198, against 6,858 for the 8-character
    shape alone.
  - At K = 7,198 the 8-character shape is priced **199,977,976 B = 99.33% of 201,326,592 B** (1.35 MB headroom), not
    the "about 191.5 MB (95.1%)" D5 states.
  - T6 then goes red, and the stop rule fires, if the 9-character reading comes in just **0.66%** above this prediction
    (above 7,411 B a row). D5 itself says highest-of-runs readings "vary with the JVM".
- A second unpredicted constraint: the "50 INT64/FLOAT64" shape.
  - BigQueryTypes.scala:105-106 builds these as `JsNumber(BigDecimal)`, not as the wire string.
  - HEL-2211's numbers shape implies about 152 B a numeric cell, against about 138 B a string cell (skeptic4-arith.cjs).
  - Short numbers also carry fewer characters, so they pay less of the 2 B-per-character price.
  - Under one shared per-field price, this shape can set K even higher than the 9-character shape does. The design does
    not predict it at all.
- Conclusion: on paper the plan sits at, or over, its own stop rule, while design.md tells the executor and the owner
  there is 4.9% headroom. That figure is the go/no-go input for the owner's stop rule, so it cannot be wrong.

**Other checks**

- No TODO/TBD in design, proposal, tasks or spec (grep: 0 hits).
- T2, T3, T4 and D6 are unchanged from round 3, which found them sound, and I found nothing new in them.
- No gate defect: no mtime-ordering evidence is involved at this gate.

### Verdict: REFUTE

### Change Requests

1. **Correct D5's prediction, then decide the price structure before measuring (design.md D5, the "Fit" and "Stop rule" bullets).**
   - Recompute the prediction from the shape that binds under the fit rule. With the 9-character shape in the fit set
     and a price linear in characters, the 8-character shape is priced at about 199.98 MB (99.33%), and a 0.66% higher
     reading fires the stop rule. Also predict the 50 INT64/FLOAT64 shape: it is built as `JsNumber(BigDecimal)`
     (BigQueryTypes.scala:105-106), and in HEL-2211's data it costs more heap per cell than a short string while carrying
     fewer characters.
   - Then choose one option, in writing, before the first reading:
     - (a) Let the price follow the heap, within the owner's "refit `BigQueryRowEstimate`". For example, price a STRING
       cell by its byte[] granule (ceil((16 + n) / 8) x 8 times a factor) instead of a flat 2 B per character, and give
       a number a type price, as `SqlNumberBytes` does for SQL. Name exactly which terms may be fitted. A shape that
       costs more heap then cannot raise the price of a shape that costs less.
     - (b) Keep the linear structure and state that the stop rule is predicted to be at the margin or to fire.
   - Either way, order task 1.8 (the measurement) before any other implementation work, so the stop rule can fire before
     a full execution cycle is spent.
2. **Specify every 50-column fixture in the design, not just the two STRING shapes (design.md:71, task 1.8).**
   - Give each shape's row count and exact values: the INT64/FLOAT64 digits and formats, the 40-character pattern, and
     the null shape's row count.
   - These shapes can set the shared price, so they must be fixed in the reviewed artifact. "Frozen before the first
     reading" alone leaves the executor to choose them after reading this arithmetic.
3. **Raise the width boundary to the owner, not only in the PR (design.md D5, "The PR states ..."; tasks 1.8 and 3.3).**
   - `AGENT_MERGE` is true, so a PR sentence is never seen by the owner before merge.
   - After the measurement, the orchestrator raises an escalation to the owner with:
     - the measured price of the 8-character and the 9-character shapes against 201,326,592 B;
     - the statement that 50 x 25,000 holds only for values of up to 8 characters;
     - the statement that the ticket's own example (about 10 MB per 10,000 x 50 page, so values of about 10-11
       characters) is still refused, now with the total message.
   - This applies even when the 8-character shape passes. Under the owner's ruling ("stop and report the numbers") the
     9-or-more-character case is exactly the reporting condition. Whether that narrowing meets the AC is the owner's
     call, not the planner's or mine.
   - The orchestrator may instead raise this now, on the paper numbers above, if it judges a pre-execution answer
     cheaper. That would be, for example, a choice between accepting "<= 8 characters", raising the total limit, or
     halting.

### Non-blocking notes

- proposal.md "What Changes" still says "so a 50-column, 25,000-row read fits the unchanged 192 MB total" with no width.
  Qualify it as the spec scenario does ("8-character values").
- Round 3's notes are still open: the header comment at BigQueryReadHeapSpec.scala:20-21 must name the new CI margin
  guard (task 3.2), and T3 could name the "drop the budget check" guard mutation.
- The 8,580,021 B and 858 B figures assume a 20 B envelope. The real query-mode envelope carries a 50-field schema
  (about 2.4 KB) and is larger. That only makes the page bigger, and T1 asserts the size, so nothing changes.
