## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `1179b8110bbcbae9f8b3bd9ebc6935e9e3ad9182` against base `42b7a143d56f0028db888c067187bfab73022c78` (resolved live with `resolve-review-base.sh`). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/bounded-run-record-read/HEL-1939`.

### Phase 1: Spec Review — PASS
Issues: none blocking.

- Ticket AC 1 (single record, same access, same shape): `GET /api/pipelines/:id/run-history/:runId` (`PipelineRunHistoryRoutes.scala`). `PipelineRunQueries.record` runs `findByIdShared` first, then a lookup on the primary key that is also scoped to the pipeline (`PipelineRunRepository.findByIdForPipelineInternal`, filtered on id AND pipeline_id). It reuses one shared `toRecord` mapping with `history`, so the two shapes cannot drift.
- Ticket AC 2 (relay uses the bounded read): `pagingStopFields` now makes one `getPipelineRunRecord` call. It keeps the id check and still swallows every error.
- Ticket AC 3 (one bounded request): `pagingRelay.test.ts` "makes exactly one bounded request…" asserts that the run-history-prefixed paths equal exactly `[RECORD_PATH]`.
- Ticket AC 4 (existing relay tests): the fixture, absent-vs-`[]`, id-mismatch and swallowed-error (500/401/plain) cases are all kept. The fake now answers ONLY the exact by-id path.
- Driver ACs:
  - D1 justifies by-id over `?limit=1` (the newest-run race).
  - The uniform-404 route test covers stranger, unknown pipeline, unknown run, a run of another pipeline, a malformed id (with a NUL) and a stranger asking for an unknown run.
  - The schema description names the new route.
  - Seam: PagingSeamSpec checks that each seeded run's by-id record equals the committed `shared-test-fixtures/paging/run-history-*.json` and the schema. helio-mcp reads those same files.
  - Mutations are recorded.
  - No migration. EXPLAIN shows a primary-key index scan.
  - A test proves graceful degradation when the backend has no such route (404, no fallback).
- C15 verified: `helioApi.ts` has exactly two hunks. One adds `getPipelineRunRecord` directly below `getPipelineRunHistory`; the other is in `pagingStopFields`. The diff does not touch `types.ts`, `context.ts`, `frontend/**`, migrations or `shared-test-fixtures/`.
- C14 / DB: both new and modified backend specs (`PipelineRunRecordRoutesSpec`, `PagingSeamSpec` via `PagingRunHarness`) start a zonky `EmbeddedPostgres` and run Flyway against it. Tests do not read `DATABASE_URL` (`Test / envVars := DevEnv.testEnv`, build.sbt:154). The specs therefore ran on a throwaway embedded DB, not the shared dev DB `helio` and not `helio_hel1939`. `explain-run-record.txt` says openly that its plan comes from a session-local TEMP table in `helio_hel1939` with V24's key shape, because that DB has no migrated schema. That is honest, and it is adequate for a lookup on a TEXT primary key.
- Process note (C12 ordering, not a code defect): the branch has a single commit, `1179b8110`. `red-backend.txt` and `red-helio-mcp.txt` were committed together with the implementation, not before it, so git history does not prove red came first. Kept as evidence, the red runs are genuine and fail for the right reason:
  - Backend: the five route tests fail with `Request was rejected`, because the route was missing. The by-id seam case fails. The service-level stub that let it compile was not committed, so its exact form cannot be checked.
  - helio-mcp: the old relay reads `/run-history`, which the new fake answers with a 404. The result is `pagingStops` `undefined` and failures on the one-request and 404 tests.
  - The PR body should state the ordering, as C12 allows.

### Phase 2: Code Review — PASS
Issues: none.

Fresh gate runs (output in `/home/matt/Development/helio/.concertino/scratch/HEL-1939/eval-*.txt`):
- `sbt testOnly`, PipelineRunRecordRoutesSpec, PagingSeamSpec, PipelineRunHistorySchemaSpec, RestPagingEarlyStopRunSpec: 4 suites, 35/35.
- PipelineAclSpec, PipelineRunRoutesSpec: 2 suites, 79/79.
- RestPaginatedRunSpec, PipelineRunServiceSpec, ExistenceNotLeakedRoutesSpec, PipelineRunRecordRoutesSpec: 4 suites, 169/169.
- helio-mcp jest: 88 suites, 1001/1001. helio-mcp typecheck is clean.
- `npm run lint`, `format:check`, `check:scala-quality`, `check:schemas`, `check:openspec`, `check:spec-structure`, `check:helio-mcp-types` and `check:no-credential-leak` all exit 0.
- I did NOT run the full `sbt testFull` (839 specs). It cannot finish under the C5 600 s Bash cap without backgrounding past the timeout, which C5 forbids. Instead I ran every spec that references the changed code (`PipelineRunQueries`/`history`/`PipelineRunHistoryRoutes`/`findByIdForPipelineInternal`) plus the ACL, schema and existence-leak suites. No migration or shared code outside these paths changed. CI runs the full suite.

Mutations I re-ran myself (each restored; the tree is clean afterwards):
- (a) Access check dropped (`case None` removed, both arms proceed): `stranger: 200 OK was not equal to 404 Not Found`. RED.
- (b) Pipeline_id filter dropped: other-pipeline run → 200, and the readable-A/run-of-B test → 200. Two tests RED.
- (c) Relay reverted to the full-history read: 5 relay tests RED, including the one-bounded-request and no-fallback tests.
- (extra) NUL guard removed from `record`: `malformed run id: 500 Internal Server Error`. RED. This confirms the guard at `PipelineRunQueries.scala` (the `runId.contains('\u0000')` branch) is required and covered. The design-gate assumption that a TEXT filter alone yields 404 for a NUL is wrong for this path, and the executor caught it.

Code quality:
- The shared `toRecord` helper removes the duplication.
- There is one constant `RunRecordNotFound`, matching `runStatus`'s precedent. Unlike `history`, the 404 body never echoes the id.
- Access is checked before the lookup. The system-context lookup carries the same justification comment as `listByPipelineInternal`.
- No inline FQNs, no `any`, no dead code, and no leftover TODOs.

### Phase 3: UI Review — N/A
No `frontend/**`, `ApiRoutes.scala` or `openspec/specs/**` changes. The `schemas/**` change is a description string only, with no shape change and no UI consumer, so I did not start servers.

### Overall: PASS

### Non-blocking Suggestions
- PR body: state that the red `.txt` evidence was committed with the implementation (one commit), not before it, per C12's allowance.
- `explain-run-record.txt`: the plan comes from a TEMP table with V24's key shape, not from the migrated schema. A one-line note in the PR keeps that visible.
