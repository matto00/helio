## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `232d13e38a37aa1ce12af1c29f57e34556f01913` (red `106d651b6`, implementation `232d13e38`) against the
live-resolved base `6240a6653fe36b89fd2c6c1997906a909c322ebd`.

### Phase 1: Spec Review — FAIL

- ACs: one status per refusal class on every source-reading route, the curated body-limit message on the saved step
  preview, and a test per route are all addressed. C1 (busy = 503 + `Retry-After`, every other limit = 422, curated text
  unchanged) is honoured: `SourceReadRefusal` holds the mapping, `isBusyError` covers only `LargeReadGate.BusyMessage`
  and `PerPrincipalBusyMessage`, and `maxRequestsMessage` is byte-identical (pinned in
  `SourceReadLimitClassificationSpec`). `StoredBodyLimitPrefix` keeps the `bodyLimit` text byte-identical.
- Tasks: all marked done except 4.3 (live check). This evaluator ran it (Phase 3 below), and it passes.
- HEL-1943 files (ReadOnlySqlGuard, ReadOnlySqlLexer, SqlReadOnlyTxn, SqlConnectionProbe, SqlConnectorDriver) are not
  in the diff.
- CLAUDE.md "Per-source read limits" and sample bullets match the shipped behaviour I measured live (422 on sample,
  source preview, refresh, infer, step preview, dry run and real run, curated message, upstream 404 still 502).
- **Issue (spec-divergence):** `openspec/specs/fetch-error-envelope/spec.md:142-144`, scenario "Success path
  unchanged", still says a 2xx over 8 MiB yields "`Request failed` over the ceiling", and the connection test result is
  "the same as before". This change makes both return the curated body-limit message. The change dir has no delta for
  `fetch-error-envelope`, so archiving it leaves a base spec that contradicts the code.

### Phase 2: Code Review — FAIL

Gates, run fresh in `WORKTREE_PATH`. Backend files only; no `frontend/**` changes, so the frontend gates do not apply.
- `sbt testFull`: 10 shards (`HELIO_TEST_SHARD_INDEX=0..9`, `HELIO_TEST_SHARD_COUNT=10`, `-J-Xmx3g`, `nice -n 19`).
  Results: 539 / 800 / 1352 / 1260 / 1206 / 1860 / 1270 / 1292 / 1147 / 1194 succeeded, **0 failed**, exit 0 for every
  shard. Each of the 9 new or updated specs ran in a shard.
  Logs: `/home/matt/Development/helio/.concertino/scratch/HEL-1964/eval1-shard{0..9}.log`.
  Process note: the 3-shard batch with shards 2-4 went past the 600 s Bash limit, so shard 4 finished in the
  background (exit 0, 1206 passed). Every later batch was kept to at most 2 shards.
- `npm run check:scala-quality`: clean (soft warnings only, none from this diff).
- Red-first evidence: `red-run.txt` matches the red commit `106d651b6`, which has signature-only stubs. The 15
  mutation logs each contain `*** FAILED` lines (M01-M15; counts match `mutations.txt`). The working tree is clean.

Hunk-by-hunk review of the edits made with scripts (driver point 1). Every curated message that should stay the same
is byte-identical (`maxRequests`, stored `maxResponseBytes`, busy texts). No mutation was left behind. Script artifacts
found:
1. `backend/src/main/scala/com/helio/services/sources/SourceRefreshPreviewOps.scala:97`: the trailing comment is
   duplicated (`// HEL-1961: a limit message names the source // HEL-1961: a limit message names the source`).
2. `backend/src/main/scala/com/helio/domain/connectors/RestResponseReads.scala:31-36`: the new `isBodyTooLarge` scaladoc
   was placed between `countWithinLimit`'s HEL-1877 scaladoc and its `def`. The HEL-1877 block is now orphaned (two
   doc comments in a row, and the first documents nothing). Its text, "still reports `Request failed`", is also false
   after this change.

Other findings:
3. `backend/src/test/scala/com/helio/domain/connectors/RestApiConnectorDriverErrorCapSpec.scala:147`: inline FQNs
   `new java.net.ServerSocket(0, 5, java.net.InetAddress.getLoopbackAddress)`. This breaks CONTRIBUTING.md "Imports &
   Qualifiers". `java.net.InetAddress` is already imported at :13. `check:scala-quality` does not scan `java.net`, so
   the gate missed it.
4. Test level (driver point 2). The route tests are service-level: they assert the `ServiceError`, not the HTTP
   status or header. Design D9 says "a route-level spec per route", and D5a says the real-run route test "proves the
   shared mapping". I checked that every D9a route completes through `ServiceResponse.run`:
   - `SourcePreviewRoutes.scala:59,66,103,108`
   - `DataSourcePreviewRoutes.scala:82`
   - `PipelineRoutes.scala:51`
   - `PipelineRunStatusRoutes.scala:40,46`
   - `PipelineRunSubmitRoutes.scala:28`
   - `HookRoutes.scala:33`
   - `PipelineProposalRoutes.scala:50`
   - `CombinedProposalRoutes.scala:51`

   `ServiceResponseUnavailableSpec` pins 503 plus `Retry-After: 10`. So the decomposition holds today. But no test
   sends a busy refusal through a real route and asserts the `Retry-After` header, and that is the one property the
   design gave an HTTP test to (see Change Request 4).
   - `POST /api/proposals/apply`: `CombinedProposalService.scala:115-117` passes `pipelineProposalService.apply`'s
     `Left` through unchanged. I accept the executor's claim that the `proposalService.apply` tests cover it.
   - The `Source "x":` assertions are real: the full string is compared with `shouldBe`, the join-secondary cases
     include the step wrapper prefix, and M08/M13 turn them red.
5. Behaviour: `executionFailureError` walks the cause chain correctly, and the step-config arm still comes first. The
   sample's `SourceReadLimitException` arm stays ahead of the exact-class IAE arm. `DraftSaveService.runRefusal`
   keeps every previous status and adds 503. The `isBodyTooLarge` narrowing is guarded by the truncated-body test,
   which M10 turns red. No file is over 400 lines (largest touched: `PipelineProposalAnalyze.scala` 357).

### Phase 3: UI Review — PASS

Triggers did not strictly match (no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` change).
I ran the live check anyway, because the driver asked for it and task 4.3 was left undone.

Setup:
- Servers: `start-servers.sh` with `DATABASE_URL=jdbc:postgresql://localhost:5432/helio_hel1964` and `DB_USER=$USER`
  in the same command. The backend was a fresh process (started 11:58, cwd this worktree's `backend/`), not one reused
  from an earlier run.
- Upstream: the egress guard blocks loopback, RFC1918 and link-local addresses, so I bound a `python3 -m http.server`
  in the scratch dir to this host's global IPv6 address (`[2600:1700:5891:6480::48]:18964`). It served an 18,181-byte
  `big.json`. A connector with that `baseUrl` was used by a source with `endpoint: /big.json` and
  `maxResponseBytes: 1000`.

Results, over HTTP through the 7396 proxy:
- Create: `201` with `fetchError` set to the curated message (kept shape).
- 422, message `Source "eval-big": The response body is larger than the 1000-byte limit; raise the source's
  maxResponseBytes (at most 16777216) or narrow the response`:
  - `GET /api/data-sources/:id/sample`
  - `GET /api/sources/:id/preview`
  - `GET /api/pipelines/:id/steps/:stepId/preview`
  - `POST /api/pipelines/:id/run?dry=true`
  - `POST /api/pipelines/:id/run`
- 422 with the same message, unnamed: `POST /api/sources/:id/refresh` and `POST /api/sources/infer`.
- The run's `errorLog` carries the named curated message.
- Control: a source on `/missing.json` (upstream 404) still answers `502` on sample and source preview.

Saved step-preview UI (`/pipelines/:id`, Playwright MCP, page on port 7396): the "Rows after step 1" region shows an
alert with the full curated message. Evidence:
`/home/matt/Development/helio/.concertino/runs/HEL-1964/evidence/.concertino/scratch/HEL-1964/eval-live/step-preview-422.png`.

Console: only the browser's resource-load lines for the expected 422s (step preview, sample) and the 404 of
`/schedule` (no schedule). No JS exceptions. I did not run a breakpoint sweep because no frontend code changed.

Cleanup:
- Servers stopped with `stop-servers.sh`; the upstream was stopped by its exact listener PID (602).
- The throwaway user (`dbd31339-...`, example.com) was deleted with `buildUserDeleteSql` on `helio_hel1964`. Its
  sources and pipeline are confirmed gone.

### Overall: FAIL

### Change Requests
1. `backend/src/main/scala/com/helio/services/sources/SourceRefreshPreviewOps.scala:97`: remove the duplicated trailing
   comment so it reads once: `// HEL-1961: a limit message names the source`.
2. `backend/src/main/scala/com/helio/domain/connectors/RestResponseReads.scala:31-36`:
   - Move the `isBodyTooLarge` scaladoc and `def` above the HEL-1877 `countWithinLimit` scaladoc, so each doc sits
     directly on its own `def`.
   - Fix the HEL-1877 text: a body over the limit no longer "still reports `Request failed`". It now fails with
     `ResponseBodyTooLargeException`, which the issuer maps to the curated body-limit message.
3. `backend/src/test/scala/com/helio/domain/connectors/RestApiConnectorDriverErrorCapSpec.scala:147`: add
   `import java.net.ServerSocket` (and use the already-imported `InetAddress`). Then write
   `new ServerSocket(0, 5, InetAddress.getLoopbackAddress)` with no inline `java.net.` qualifiers.
4. Add one HTTP-level route test (D5a/D9: "busy 503 with `Retry-After`" on the real run route). Drive
   `POST /api/pipelines/:id/run` through the real route tree while the large-read permit is held, using the existing
   `holding` seam. Assert status `503`, header `Retry-After: 10`, and body `message` =
   `Source "paged-rows10": Server busy with other large REST reads; try again shortly`. Add one 422 case on the same
   route as well. Show it red by a named mutation, for example by removing the `ServiceUnavailable` arm from
   `ServiceResponse.completeError`, and record it in `mutations.txt`.
5. Add a spec delta to `openspec/changes/source-read-limit-status/specs/fetch-error-envelope/spec.md`: MODIFY the
   requirement holding scenario "Success path unchanged" (`openspec/specs/fetch-error-envelope/spec.md:142-144`) so a
   2xx over the body limit yields the curated body-limit message on fetch and on the connection test, not
   `Request failed`.

### Non-blocking Suggestions
- `backend/src/main/scala/com/helio/domain/connectors/RestPagedFetch.scala:4`: the new
  `import com.helio.domain.engine.SourceReadLimits` sits between two `org.apache.pekko` imports. Group it with the
  `com.helio` imports.
- Mark task 4.3 done, citing this report's live verification. Alternatively, record it as done by the evaluator.
- `files-modified.md` "Deviations" could cite the `ServiceResponse.run` route sites listed in Phase 2 item 4 as the
  justification for service-level tests.
