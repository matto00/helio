## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at `c3779558dd7fe3600fa52e060d63a01947b594fb` (change dir uncommitted). Probe and full output, in the main checkout's
`.concertino/scratch/HEL-2212/`: `SkepticProbe4.scala.txt` / `skeptic-probe4.txt` (one run, `nice -n 19`, `-Xmx3g`; the probe was removed from the worktree).

### What I verified (with evidence)

- **Round 2, items 1 and 2 (join, new dataset): resolved.** Both are "Fixed" in D8a, required by the spec ("Collecting and ordering column names"), and in tasks
  1.2, 2.3a, 3.1 and 3.5. `JoinStep:66` is the only per-row caller of `resolve`.
- **Round 2, item 3 (figures): resolved.** Risks gives the 65,536 and 196,608 figures, and all three join-analysis calls are fixed.
- **Round 2, item 4 (list by call site): resolved.** I repeated the search for hashed mutable collections (`distinct`, `groupBy`, `diff`, `groupMap`,
  `mutable.*`) over the main sources and found no missing call site that hashes a source's names.
- **D2-D4.** The leaf rule matches `walk`. The key-set intersection is bounded as stated: what is left after a row is never larger than that row. The `Left` is
  handled by all three callers (`SourceRefreshPreviewOps:109`, `SchemaInferenceEngine:151`, `EngineSourceLoadOps:43`).
- **D5.** The loader does not trim header names and inference does (`CsvRowParser`, `parseRfc4180Row`), so checking both forms is needed.
  `SqlReadLimitException` is curated for inference and preview (`SqlFailureMessage:25`) and for a run (`SqlConnectorDriver:304`).
- **D6, D7.** Same results in the same order; the message prefix is already matched by `isHeaderRowLimit`.
- `openspec validate --strict` passes. The eleven files I counted among those the change edits are under 360 lines.

### Verdict: REFUTE

One problem is worth blocking on. The searches so far looked for hashed collections. The change's other half, "rows x names" with ordinary names (D4), has a
second copy on the run path. D4 says such replies "are ordinary (data keyed by id), and they now load". A run over one still takes the same time again,
once per Output.

### Change Requests

1. **Every successful run searches every row for every name, once per Output.** `OutputSummaryReducer.columnStats` (`domain/history/OutputSummaryReducer.scala:63-83`)
   takes the union of the rows' names and then, per name, reads every row. `RunSucceededWritesChain.scala:113` calls `summarize` for each Output of each node;
   `HistoryBaseline.scala:89` calls it too. It is the pattern D4 removes from `detectMapPaths`, on the same ordinary replies:

   | Rows x own names | Reply | `summarize`, one Output |
   | -- | -- | -- |
   | 1,000 x 20 | 250 KB | 1.0 s |
   | 2,000 x 20 | 522 KB | 3.8 s |
   | 4,000 x 20 | 1.07 MB | 14.9 s |

   `detectMapPaths` took 16.3 s on the last shape (measurements.md). So after D4 a run with two Outputs still spends about 30 s on a 1 MB reply, and a
   schedule repeats it. AC 1 ("in time that grows in step with its size") is not met for a run. `summarize` appears nowhere in the design.
   Required: fix it with one pass over the rows that keeps, per name, the count, sum, minimum, maximum and "every non-blank cell is a number", then sorts the names.
   Rows must be read in order, because the sum is floating point. Same JSON as today. Add it to D8a, the spec's "Collecting and ordering column names" requirement,
   and tasks 1.2 (look-up count), 2.3a, 3.1 (old against new) and 3.5. If you decide not to fix it here, then D4, the proposal and D8a must say that a
   run over such a batch stays quadratic, with these numbers, and list it as a reported finding. The fix is preferred: it is one private function.

2. **The insight and Ask pack compares every field of a row with every column.** `InsightContextBuilder.rowJson` (`domain/insights/InsightContextBuilder.scala:185`)
   calls `h.columns.contains`, a linear search of a `Vector`, for each field of each head row (up to 50 rows, and again for each smaller pack while over the token limit).
   Ordinary names, ONE row: 8,000 columns 115 ms; 16,000 columns 487 ms; 32,000 columns (725 KB) 2,220 ms. This breaks the design's goal
   ("nothing that runs once per ROW over the column names is worse than that"), and D8a's first row lists insight reads as covered by `RowColumnOrder`.
   Required: use a set made once per head (one line), with an old-against-new test; or list it in D8a as reported, with these numbers. The fix is preferred.

### Non-blocking notes

1. I also searched for linear searches (`contains`, `find`, `indexOf`, `indexWhere`) over column lists and for other rows x names loops on the read, run and preview paths. Beyond the
   two above I found only: searches made once per configured field; `mapWriteBackRows` and `newDatasetSourceAction` (rows x declared columns, which is also the
   size of what they write; the second is already reported in D8a); and `UnionStep`'s backfill (also the size of its output). None is worth blocking on.
2. Everything else open (values, request bodies, rows x columns of a new dataset) is rightly reported and not built. The remaining scope is proportionate.
3. Task 3.4's pass rule, "no slow row left in the paths this change covers", would not have caught item 1. Add a whole run with two Outputs over the 4,000 x 20 batch to its table.
4. D9's individual time limits are left to task 1.3; I did not check them.
