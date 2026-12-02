## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `1179b8110bbcbae9f8b3bd9ebc6935e9e3ad9182`. Base resolved live with `resolve-review-base.sh`: `42b7a143d56f0028db888c067187bfab73022c78`. Diff read in full for backend main, helio-mcp, schema and docs.

### What I verified (with evidence)

- **AC1 (single record, same access, same shape).** The route is `PipelineRunHistoryRoutes.scala`, `path(Segment)` next to `pathEndOrSingleSlash`. `PipelineRunQueries.record` calls `findByIdShared(pipelineId, Some(user))` first. Only on `Some` does it call `findByIdForPipelineInternal`, which filters on BOTH `id === runId` and `pipelineId`. `history` and `record` now share one `toRecord` helper, so the two shapes cannot drift. `pipeline_runs.id` is a `TEXT PRIMARY KEY` (V24), so a malformed id is simply a miss. The committed EXPLAIN shows an Index Scan on `pipeline_runs_pkey`. No migration.
- **Uniform 404, with the access check before the lookup.** `PipelineRunRecordRoutesSpec` covers stranger, unknown pipeline, unknown run, other-pipeline run, a malformed id (`not%20a%20uuid%00`) and stranger+unknown run. It asserts a 404 for each and one distinct body across all of them. It also covers a viewer of A reading a run of B through A's path. I re-ran it: 5/5 pass.
- **NUL guard is load-bearing.** Mutation (mine): remove `|| runId.contains('\u0000')`. The test goes red with `malformed run id: 500 Internal Server Error was not equal to 404 Not Found`. Restored.
- **Access-check drop mutation (mine).** Collapsing `case None`/`case Some(_)` into `case _` goes red with `stranger: 200 OK was not equal to 404 Not Found`. Restored.
- **AC: by-id body equals the history entry as a whole value.** The route test compares the parsed by-id JSON against the parsed history entry for three runs: truncation NULL, with stops, and `pagingStops: []`. A separate test checks the absent `truncation` key, the 1 stop, and `[]`.
- **Seam.** `PagingSeamSpec` has a new case: for each of the clamped, path-missing and clean runs, the by-id record equals the history record and, after normalising, equals the committed `shared-test-fixtures/paging/run-history-*.json`. It also validates against `pipeline-run-record.schema.json`. `helio-mcp/src/pagingRelay.test.ts` reads those same files and serves them from the exact by-id path. I re-ran it: 11/11 across both specs (`.concertino/scratch/HEL-1939/skeptic-green.txt`). The schema description names the new route.
- **Relay (AC2/AC3/degradation).** `pagingStopFields` makes one `getPipelineRunRecord` call (both segments go through `pathSegment`). It checks the record id and has no history fallback; the catch swallows every error. In the fake, only `RECORD_PATH` answers and every other path throws 404. I re-ran the tests: 24/24 pass. They cover one request, a 404 backend (no key, outcome intact, no full-history path), 500/401/plain errors, the record-for-another-id case and absent vs `[]`.
- **Relay full-read revert mutation (mine).** Restoring the HEL-1932 `getPipelineRunHistory` + `find` body turns 5 tests red, including "exactly one bounded request" and "no full-history fallback". Restored.
- **Red first.** `red-backend.txt` shows 6 failures ("Request was rejected"). `red-helio-mcp.txt` shows 5 failures. Both are committed.
- **C15.** `git diff` of `helio-mcp/src/types.ts` and `context.ts` is empty. The `helioApi.ts` hunks are at 416 (new method beside `getPipelineRunHistory`) and 940/951 (`pagingStopFields` only).
- **Tree clean.** After all mutations, `git status` shows only the untracked `evaluation-1.md`. No servers were started (no UI change; DESIGN judgment is not applicable).

### Verdict: CONFIRM

### Non-blocking notes

- The "exactly one bounded request" test filters the recorded paths to those containing `/run-history`. A stray extra request to an unrelated path would not fail it. The fake makes any such request throw 404, and the relay would swallow that, so it would not show. The ticket's "no full-history read" claim is fully covered; "exactly one request" in total is covered only for `/run-history` paths.
- The malformed-id route case combines a space and a NUL, so it hits the guard before the DB. A non-NUL malformed id (a plain text miss on a TEXT column) is not exercised at route level. This is safe by inspection.
- `PipelineIdSegment` accepts any segment, so a NUL in the *pipeline* id would likely still 500 in `findByIdShared`. This predates the change, applies to every pipeline route, and is outside this ticket's claims. It is a possible follow-up.
