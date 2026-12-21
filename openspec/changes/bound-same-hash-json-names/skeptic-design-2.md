## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at `c3779558dd7fe3600fa52e060d63a01947b594fb` (change dir uncommitted). Probes and output, in the main checkout's
`.concertino/scratch/HEL-2212/`: `SkepticProbe2.scala.txt` / `skeptic-probe2.txt`, `SkepticProbe3.scala.txt` / `skeptic-probe3.txt`
(one run each, `nice -n 19`; the probe files were removed from the worktree).

### What I verified (with evidence)

- **Round 1, item 1 (CSV): resolved.** Every CSV consumer calls `CsvLimits.violation` first: upload create (`DataSourceCsvTextCreateOps:25`),
  URL create (`:122`), preview and infer (`DataSourcePreviewOps:54,70`), refresh (`DataSourceRefreshOps:128,136`), the engine load
  (`EngineFileParseOps:87`) and its claim (`EnginePreReadOps:53`, which claims 0 and is then refused by the load). The two URL paths do answer the
  fixed `message` today, as D5 says. URL refresh checks before it writes the file. `CsvObjectRows` does not call `violation`, as D5 says.
  Both header forms, a D8 row, scenarios, tasks and mutations are there. The frontend shows the server's 413 text (`describeCsvTooLarge`).
- **Round 1, item 2 (mutable sets): the two named files are resolved, the list is not.** See change requests 1 and 2.
- **Round 1, item 3 (what counts): resolved.** Design, spec and 3.2 agree on leaves only. It matches `walk`, which emits exactly the non-object, map
  and last-level names; an empty object emits nothing and is not counted.
- **Round 1, item 4 (routes): resolved.** 2^3 = 8 passes, 2^4 = 16 does not, so "at least four dots" is right.
- **`RowColumnOrder` / `DraftPreviewSchema` rewrite.** Sound. The same order is reachable from a position map (first position wins for a duplicate
  schema name; 3.1 covers it).
- **Disjoint rows.** After D4, inference (`fieldsOver`) folds over each row's own fields, so nothing else there is rows x names.
- **Proportionality.** Refusal, the linear classify, the CSV check and the ConvertFormat edit are each small and fit the ticket. Reporting request
  bodies and values rather than building them is right.

### Verdict: REFUTE

D8a says it lists every name-keyed mutable collection, that `JoinColumnNaming` runs "once per step over the schema's or config's names", and that what
is left costs "about 1 s once". All three are false, and two of the missed places run once per row on the run path. This breaks the stated goal
("nothing that runs once per ROW over the column names is worse than that") for replies under the 8 MB limit whose names pass the new check.

### Change Requests

1. **A join run hashes every right-hand row's names into a Scala mutable set.** `JoinStep.scala:66` passes `rightRows.flatMap(_.keys)`, so
   `JoinColumnNaming.scala:37` (`rightCols.toVector.distinct`) sees one entry per row and field, not one per column. Measured with 65,536 names, at
   most 8 per hash code:

   | Right side | JSON size | chosen names | ordinary names |
   | -- | -- | -- | -- |
   | 5 rows x 65,536 | 5.9 MB | 22.4 s | 0.10 s |
   | 1 row x 65,536, then 20,000 rows x 10 of them | 4.8 MB | 36.2 s | 0.03 s |

   A `java.util.LinkedHashSet` over the same input takes 0.04 s and 0.03 s.
   Required: fix it in `resolveWithKey` (a one-line change, same first-seen order), correct D8a, and add it to 1.2, 2.3a, 3.1 (old against new) and 3.5.

2. **Writing a run's rows to a new dataset does the same, inside a transaction.** `DataSourceWriteBackOps.scala:139-143` (`newDatasetSourceAction`)
   adds every row's names to a `mutable.LinkedHashSet`. D8a does not mention it. The same loop on 5 rows x 65,536 names took 21.7 s against
   0.03 s for ordinary names. It runs after `PipelineStepUpsertOps` has taken the cycle advisory lock and the step's row lock, so other users' writes that need
   that lock wait for it.
   Required: use `java.util.LinkedHashSet` there (same order), or list it in D8a as a reported finding with these numbers. The fix is preferred: it is
   one line. Same tasks as item 1.

3. **The ceiling for what is left is wrong.** D8a and Risks say about 65,000 names at most and about 1 s once. A table of 2^18 buckets leaves 2^14 hash
   codes per bucket, times 8 names, so 131,072 names fit in one bucket, and further names can fill the next bucket. One `distinct`:
   65,536 names 2.2 s; 131,072 names 4.3 s; 196,608 names (3.5 MB) 6.4 s. It is also not once: analysing a join calls `resolve` twice
   (`MultiInputSchemaInference:112`, `AnalyzeSchemaWarnings:206`) and `distinct` once more (`AnalyzeSchemaWarnings:207`), for every join step.
   Required: correct the figures in D8a and Risks, and say it is per step. Item 1's fix removes two of the three calls; changing
   `AnalyzeSchemaWarnings:207` the same way removes the third. After that, restate what is still open and its real cost.

4. **Re-derive the list by call site.** For each collection D8a keeps as "once per step", name the caller and what it passes. Item 1 was missed because
   the helper was judged by its name and not by its argument. Also give a verdict for `ColumnClassifier:44` (first-run headers) and
   `RestRowShape:91` (`diff` and `distinct` before the same-hash check). From reading, both run once per operation and the second is bounded by 1,000 columns, so a line
   each is enough.

### Non-blocking notes

1. The hash of a nested name must follow the code's empty-prefix rule: under a key `""` the child's name has no leading dot (`prefix.isEmpty`). Test it by comparing with the real
   name's `hashCode` over generated batches.
2. `CsvLimits.violation` should decode the header only after the size checks pass; the engine calls it twice per load.
3. `newDatasetSourceAction` also builds rows x all columns (`mappedRows`). Batches with different names in every row load faster after D4, so this ordinary-name cost is
   easier to reach. It exists today; report it, do not build it here.
4. D9's individual time limits are still for task 1.3 to confirm; I did not check them.
