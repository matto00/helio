## 1. Red first (committed before any implementation)

- [x] 1.1 Specs through APIs that exist today, asserting the refusal, with nine or a few dozen names (small inputs, no clock): flattening through REST `inferSchema`, source preview and an engine load (one object; spread over rows; nested; clash only as full dotted names); SQL result labels (also with no rows); CSV upload create, URL create, infer, refresh, preview, engine load and object-format CSV, and headers clashing only when trimmed; dataset engine load. Fail today because the read succeeds.
- [x] 1.2 Specs for time without a wall clock: count field look-ups AND fields handed out by iteration (`get`, `contains`, `iterator`, `foreach`, `keySet`) with a counting `Map` inside `JsObject`, for a batch whose rows share no names (design D4) and for `RowColumnOrder.order` over narrow rows under a wide schema (D8a: also count reads of the schema names), and for `OutputSummaryReducer.summarize` (D8b), at two sizes; the insight pack's row by thread CPU time; `tooManySameHash`, a join over a few wide right rows and the dataset column order (through the smallest seam that needs no database, or with the lane database) with different hash codes sharing a bucket, and ConvertFormat both ways with same-hash names, compared by thread CPU time with the same number of ordinary names (state the ratio and floor used, and choose sizes where today's code misses by at least 5x while the red run stays under a minute in all).
- [x] 1.3 Confirm design D8 and D9 against the code with file and line references, in `measurements.md`: the AnalyzeWithAi reply bound, that JSON columns are never parsed, D8a's table by a fresh search, and where each time limit stops applying. Report anything that differs; do not widen the change.
- [x] 1.4 Run 1.1 and 1.2 on today's code, save the runner's output verbatim as `red-run.txt`, commit specs and output.

## 2. Implementation

- [x] 2.1 `SourceReadLimits`: outer map of `tooManySameHash` to `java.util.HashMap`; the flattening message constant (D7). Keep the edit compact.
- [x] 2.2 `JsonFlattener.detectMapPaths` per D2-D4; keep its rule documentation true.
- [x] 2.3 `SqlRowReader`, `CsvLimits.violation` and its two URL callers, `EngineFileParseOps`, `CsvObjectRows`, `EnginePreReadOps` per D5.
- [x] 2.3a The `DistinctNames` helper and every "Fixed" row of D8a's table; the two fixes of D8b.
- [x] 2.4 `ConvertFormatStep` per D6.
- [x] 2.5 No file past 400 lines because of this change; `RestApiConnectorDriver.scala` does not grow. Update `domain/connectors/README.md` and the helio-api-contract skill where they list the read-limit refusals.

## 3. Proof

- [x] 3.1 Unchanged output: the existing old-vs-new flattening spec (`FlattenedNameUnchangedSpec` and its fixtures) passes unchanged; extend it with batches whose rows have disjoint names and with map-like batches. ConvertFormat: old-vs-new on generated cells, errors included. `RowColumnOrder`, `DraftPreviewSchema`, `JoinColumnNaming.resolveWithKey` and the dataset column order: old-vs-new on generated input (duplicate names, missing and extra keys, no rows). `summarize` and the insight pack: old-vs-new JSON on generated rows (numeric strings, blanks, nulls, mixed columns, negative zero, fractions whose sum depends on order, more than `MaxColumns`). The computed hash of a nested name equals the built name's `hashCode` over generated batches, empty and dotted keys and a non-empty parent whose own hash code is 0 included (test for an empty name, not for hash 0).
- [x] 3.2 Boundary: 8 names pass and 9 are refused, for flattening (schema, preview, rows), SQL, CSV and dataset. Clashing keys under a map path and inside an array, and clashing names of parents only, are not refused. CSV names clashing raw only, trimmed only.
- [x] 3.3 Route level: REST preview, refresh and infer answer 422; create answers `fetchError`; the CSV routes answer 413 with the clash text (URL create and refresh included) and store nothing; a run's error names the source; no name in any of them, nor in the log.
- [x] 3.4 After-change numbers in `measurements.md` with the committed probe sources: the same tables, plus 180,000 same-hash names (8 MB) refused, 4,000 rows x 20 own names, a whole run with two Outputs over the 4,000 x 20 batch, and an ordinary table of 25,000 rows x 60 nested fields before and after. Pass: no slow row left in the paths this change covers; the ordinary table not slower than before by more than 10%.
- [x] 3.5 Mutations, each caught by a named test, in `mutations.md`: limit 8 to 9 and to 7; check dropped; keys counted instead of full names; nested levels not counted; last level not counted; parents counted; counted per row instead of per batch; repeats across rows counted as different; map-path keys counted; each D5 check dropped; the per-name row search restored; `mutable.HashMap` restored in `tooManySameHash`; `orderRow`'s per-row schema set restored; `distinct` restored in `resolveWithKey`, in the dataset column order and in `DraftPreviewSchema`; the per-name row search restored in `summarize`; `Vector.contains` restored in the insight pack; the empty-prefix rule broken in the computed hash; trimmed CSV form not checked; URL paths answering the size text; each ConvertFormat set restored; the duplicate-header and inconsistent-keys failures weakened.
- [x] 3.6 Merge origin/main, re-run the affected specs, then `sbt testFull` in shards.
- [x] 4.1 Evaluation 1, request 1: `ColumnClassifier.classify` header set to a `java.util.HashSet`; the unrelated `DistinctNames` change reverted; red test saved as `red-run-cycle2-classifier.txt`; mutation m38.
- [x] 4.2 Evaluation 1, request 2: old-vs-new test of the insight pack's row order and citations in `SameHashUnchangedSpec`; mutation m37.
- [x] 4.3 Evaluation 1, request 3: the figures in `mutations.md` (m09) and `measurements.md` match their files.
- [x] 4.4 Full backend suite on the final content in foreground shards (`shards.md`).

## Standing Constraints

Full text: `/home/matt/Development/helio/.concertino/scratch/driver/prompts/p2212.txt` (read it; it binds).

- [C1] Never read or print any .env file or dump an environment; servers only via start-servers.sh; never copy trees holding env files.
- [C2] Quoted heredocs only.
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh.
- [C4] jest 3 workers, Playwright 2, `nice -n 19 sbt -J-Xmx3g`; load probes at most 3 workers.
- [C5] Bash timeout 600000; sbt testFull in small shards, never backgrounded past the timeout.
- [C6] Budget exhausted means escalate.
- [C7] The auditor merges only via merge-pr.sh with --match-head-commit, never --auto.
- [C8] No prod, release, concertino sync or MCP deploy.
- [C9] No claude.ai session link in PRs or commits.
- [C10] Stop every process you started by exact PID, sbt servers included.
- [C11] Known CI flakes get one named rerun; a second failure parks.
- [C12] Red run committed before implementation, raw runner output as .txt; mutations; full spec files.
- [C13] Scratch only in the main checkout's .concertino/scratch/HEL-2212/; TMPDIR for hooks is /tmp/claude-1000/s/763503473032/scratchpad/HEL-2212.
- [C14] Lane DB helio_hel2212 only, DATABASE_URL exported in every command that touches a DB.
