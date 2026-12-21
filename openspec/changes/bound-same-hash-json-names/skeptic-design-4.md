## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at `c3779558dd7fe3600fa52e060d63a01947b594fb` (change dir uncommitted). Probe and full output, in the main checkout's
`.concertino/scratch/HEL-2212/`: `SkepticProbe5.scala.txt` / `skeptic-probe5.txt` (one run, `nice -n 19`, `-Xmx3g`; the probe was removed from the worktree).

### What I verified (with evidence)

- **Round 3, item 1 (`summarize`): resolved.** D8b, the spec requirement "Collecting and ordering column names", and tasks 1.2, 2.3a, 3.1, 3.4 and 3.5 all cover it.
  The one-pass rule matches the code (`OutputSummaryReducer.scala:63-83`): the values kept per name are enough to give the same JSON when rows are read in order.
- **Round 3, item 2 (insight pack): resolved.** D8b, the spec and tasks 1.2, 3.1 and 3.5 cover it.
- **Round 3, note 3 (whole run in task 3.4): added.**
- **The rest of the run and read chain on the 4,000 x 20 batch.** I measured the parts no earlier round had: `inferShallowFromJsObjects` 84 ms, building all rows 19 ms,
  draft preview columns 13 ms, `JsonTextLength` 19 ms, `RowColumnOrder.columns` 45 ms. None is quadratic. Ordering a page of 200 rows under 80,000 columns takes 1.8 s, which D8a fixes.
- **D2-D4 against `JsonFlattener`.** The leaf rule, the depth bound, the empty-prefix rule, the row order of the coverage sum and the refusal route are as described. The existing
  length limits still stop the pass first.
- **D5.** `CsvLimits.violation` is called before inference, preview or the loader at every CSV call site. Only the two URL callers replace its text
  (`DataSourceRefreshOps:129`, `DataSourceCsvTextCreateOps:123`), and the design names both. `CsvObjectRows` needs its own check, as stated. Raw and trimmed forms are both needed:
  `CsvRowParser` keeps spaces and `parseRfc4180Row` trims. A `SqlReadLimitException` thrown before the first `next()` goes through the existing abort.
- **D6.** The two Scala sets in `ConvertFormatStep` (`header.distinct`, `keys.toSet` with the per-object `toSet`) are the only ones in the two directions. The replacement gives the same answers in the same order.
- **Agreement.** Proposal, design, three spec deltas and tasks agree, apart from one wording point (note 1). Every acceptance criterion has a task. `openspec validate --strict` passes. No placeholders.

### Verdict: CONFIRM

The design can be built. What is left open is separate from this ticket.

### Does any remaining cost block this ticket?

No. The ticket is about turning outside JSON into rows. After this change every such path is refused or takes time in step with its size, and so do the run and read steps that follow.
These are separate findings to report, not to build here:

1. **Request bodies, cell values, rows x columns of a new dataset** (already listed in D8).
2. **New: names cut to 200 characters in the insight and Ask pack.** `InsightContextBuilder.rowJson` cuts each name to `maxCellChars` and puts the results in a Scala map. Names whose full
   hashes differ, and so pass the new check, can share one hash code once they are cut. One row, against ordinary names of the same length:

   | Names | Row | chosen | ordinary |
   | -- | -- | -- | -- |
   | 4,000 | 0.8 MB | 100 ms | 6 ms |
   | 8,000 | 1.7 MB | 311 ms | 10 ms |
   | 16,000 | 3.4 MB | 1,272 ms | 18 ms |

   It is per row, for up to 50 rows, and packs that are over the token limit are built again with fewer rows. From reading, not measured: a join could copy one such row to all 50. It needs an insight
   Output or an Ask question over stored rows, so it is not part of reading a reply. If the executor finds a fix that keeps the pack's bytes the same, it may go in with D8b's edit of the
   same function; otherwise report it. It should be added to D8's "Reported" list.

### Non-blocking notes

1. The spec says ordering an insight pack's rows costs "the names once and each row's own fields once". D8b's fix (a set per head) still leaves `h.columns.filter(row.fields.contains)`, which reads the
   whole column list for each row, up to 50 times. Either use the position map D8a builds for `RowColumnOrder` (it is the same order rule), or say "at most 50 times the columns" in the spec. Do this
   before the final gate, or the spec and the code will disagree.
2. The computed hash must test whether the parent's NAME is empty, not whether its hash is 0: a non-empty name can hash to 0. Add one such parent to the generated batches of task 3.1.
3. D9's individual time limits are left to task 1.3; I did not check them.
4. The scope has grown over four rounds. I would not add more to it: anything task 1.3's new search finds should be reported, unless it is on a path that reads a source or runs a pipeline.
