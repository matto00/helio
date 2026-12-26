## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed: `09526dc5ab8e088da9c393b43238c4a66e08c4ff` against live base `92dcc42bf` (origin/main). This round's diff is `618953e4e..09526dc5a`;
the rest was reviewed in evaluation-1 and evaluation-2.

The code and the app are right. What fails is the written contract: this round changed wording and meaning that a canonical spec fixes, and
the change folder carries no delta for that spec.

### Phase 1: Spec Review — FAIL

**`skeptic-final-1.md`, change request 1: resolved.** Its three notes: resolved (see Phase 3 for notes 2 and 3).

**`measurements.md`:** the changed sentence agrees with `measure.txt`. Small deliveries: 1.8 to 8.6 MiB, under 10. Large ones after 100 more:
47.0 to 83.9 MiB for batches and 215.8 MiB for 2 MB rows, so "50 to 220" holds. No other line changed since it was compared in evaluation-1.

Issues:

1. `openspec/specs/pipeline-run-truncation-reporting/spec.md` now disagrees with the product, and nothing in the change folder modifies it:
   - **"A persisted row count is never displayed without its truncation context"** (line 268) says each count's accessible name ends
     `", partial (source not fully read)"`. This round changed that text to `", partial (not all source data)"` in `SpineStepRow.tsx`.
   - **"The run row cap is reported, never silently applied"** lists what makes `sourceTruncated` true: the row cap, or the object bounds of a
     multi-object read. A source that dropped older rows now sets it too, with no unread row.
   - **"The truncation notice states the consequence"** says the notice SHALL say the total is not known when none was measured. The new
     clause does not say so, because every held row was read.
   - **"Each truncated read carries the cap that was applied"**: for this source `rowCap` is the number of rows it keeps.
2. `design.md` D9 still says the dropped-rows case "is a truncated read". The code now separates the two: `truncated` is false and `partial` is
   true.

### Phase 2: Code Review — PASS

`SourceReadStats.partial` is `truncated || olderRowsDropped.isDefined`, and only webhook reads set `olderRowsDropped`. So for every other kind
`partial` equals `truncated`, and the two changed conditions (`PipelineRunSupport`, `InProcessPipelineEngine.secondaryLoader`) behave as before.

Every reader of the flags:

| reader | source with dropped rows | source cut by a row cap or object bounds |
| --- | --- | --- |
| sample (`SourceSampleService`) | exact count; truncated only over 1,000 rows | unchanged: this file is not in the diff |
| draft preview | sample is complete, so a join on it previews | unchanged |
| run result, step preview | `sourceTruncated` true, notice names the dropped rows | unchanged |
| run history | same notice, `olderRowsDropped` kept | unchanged |
| badges and count names | true | wording changed, still true |
| helio-mcp `run_pipeline` | description and type say what the entry means | unchanged |

One small gap: `RunTruncationRead` in `helio-mcp/src/apiTypes/pipelines.ts` calls itself a structural copy of the server's
`TruncatedReadResponse` but lacks `olderRowsDropped`. The value still reaches the agent, because the client does not filter the object.

Red evidence: `review-3-backend-red.txt` shows the three cases that must change failing, and the case that must stay the same passing.
`review-4-frontend-red.txt` records 4 failures before the wording and button fix.

Gates, run fresh by the evaluator on this head:

| Gate | Result |
| --- | --- |
| Backend: webhook, sample, truncation, row-cap, GCS and S3 multi-object and stored-schema specs, all of `domain.engine` | 152 suites, 2,458 passed, 0 failed, 9 canceled |
| `npm test` (includes the helio-mcp tests) | 1,427 and 13,926 passed |
| lint, typecheck, format:check, frontend build | pass |
| schema drift, openspec, spec structure, scala quality, e2e types, helio-mcp types | pass |

I did not repeat the full `sbt testFull`; the executor's status file reports all 8 shards exiting 0 on this round's code, which is its claim.

### Phase 3: UI Review — PASS

Ports 6038 / 8945, database `helio_hel606`. `hel606-incremental-sync` and `hel604-webhook-source`: 6 of 6 passed. My own probe
(`probe/ui3.cjs` in the scratch folder):

| source | sample | source card on the pipeline page |
| --- | --- | --- |
| 10,000 held, none dropped | 1,000 rows, count 10,000, truncated | not opened |
| the same after one more row | the same (count was null before the fix) | "first 1,000 of 10,000 rows" |
| 8 held, 1 dropped | 8 rows, count 8, not truncated | "Static · 8 rows" |

- For both sources with dropped rows, the run, the step preview, the run history and the page show the same notice, for example "this run
  read 8, and 1 older row has been dropped". The pipeline list and the page carry the Partial badge.
- The button says "Checking…" while the count is read, then the confirmation appears.
- The e2e layout test now waits for the confirmation; its 390 px dark screenshot shows it.
- The two console messages are one `404` per pipeline page. The code expects a `404` for a pipeline without a schedule
  (`pipelineScheduleThunks.ts`); I did not trace the request itself.

I did not run a REST, SQL or object-storage source live; "unchanged" for those rests on the diff and the specs above.

Servers stopped with `stop-servers.sh`; the probe user was deleted by exact id; no webhook payload or state row is left in the lane database.

### Overall: FAIL

### Change Requests

1. Add `openspec/changes/incremental-source-sync/specs/pipeline-run-truncation-reporting/spec.md` with MODIFIED requirements, each copied whole
   from the canonical spec and changed only where needed:
   - "The run row cap is reported, never silently applied": rows an incremental webhook source had dropped also make a run partial, with
     `sourceTruncated` true and a `truncatedReads` entry carrying `olderRowsDropped`, although every held row was read.
   - "The truncation notice states the consequence, not just the fact": the clause for such a read names the rows read and the rows dropped,
     and names no cap and no unknown total. Add a scenario.
   - "A persisted row count is never displayed without its truncation context": the accessible name ends `", partial (not all source data)"`.
   - "Each truncated read carries the cap that was applied": for such a read `rowCap` is the number of rows the source keeps.

   List the capability under Modified Capabilities in `proposal.md`, and correct D9 in `design.md` (`truncated` stays false, `partial` marks the
   run). No product code needs to change for this.
2. `helio-mcp/src/apiTypes/pipelines.ts`, `RunTruncationRead`: add `olderRowsDropped?: number` with the same comment as in
   `pipelineAnalyze.ts`.

### Non-blocking Suggestions

- The sample card says "Static · 8 rows" for a webhook source, whose rows change with each delivery. That label is from HEL-604, not this
  round. MINOR.
