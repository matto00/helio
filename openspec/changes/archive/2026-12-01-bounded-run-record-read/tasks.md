## Standing Constraints

- [C1] Never read, print or source any `.env` file (only scripts may read `scripts/concertino/.concertino.env`; never print it); no env-dumping commands; never copy a directory containing an env file.
- [C2] Quoted heredocs only (`<<'EOF'`).
- [C3] No pkill/pgrep/killall; exact PIDs only; stop servers with stop-servers.sh.
- [C4] jest 3 workers, Playwright 2 workers total, sbt `-J-Xmx3g`, `nice -n 19`.
- [C5] Bash timeout 600000; sbt in shards that finish under it; never background past the timeout.
- [C12] Red first: record AND commit the red run as `.txt` before implementation (if the hook refuses, keep it as evidence and say so); mutations for the access check, the pipeline filter and the relay full-history revert.
- [C13] Scratch/tool output only in the MAIN checkout's `.concertino/scratch/HEL-1939/`; TMPDIR for hook runs `/tmp/claude-1000/-home-matt-Development-helio/178232e2-92a2-44f9-8fb7-656468a7b746/scratchpad/HEL-1939`.
- [C14] Lane-private DB `helio_hel1939` (JDBC form `jdbc:postgresql://localhost:5432/helio_hel1939`, `DB_USER=$USER`) for every DB-touching run; `ANTHROPIC_API_KEY` exported empty for any backend start.
- [C15] `helio-mcp/src/helioApi.ts` edits only in the run-history region and `pagingStopFields`; no edits to `helio-mcp/src/types.ts` or `helio-mcp/src/context.ts`.

## 1. Red tests

Design-gate notes to honour (skeptic-design-1.md): the malformed-id case includes a percent-encoded NUL (`not%20a%20uuid%00`, precedent SourceScopedSampleRoutesSpec.scala:190); the `pipelineRunRepo == null` branch of `record` returns the same `NotFound("Run not found")`; the rewritten relay fake answers ONLY the exact `/api/pipelines/p1/run-history/run-1` path and fails/404s every other run-history path (mutation 4.1(c) asserts the exact path string); the by-id vs history comparison compares whole JSON values.

- [x] 1.1 Backend route tests (new spec, e.g. `PipelineRunRecordRoutesSpec`): owner `200` body equals the run's `run-history` entry; editor and viewer grantee `200` same body; stranger, unknown pipeline, unknown run id, run of the owner's other pipeline, malformed run id all `404` with byte-identical bodies; truncation absent / `pagingStops` present / `[]` round-trip. Verify: compiles against a stub or fails red for the missing route.
- [x] 1.2 `PagingSeamSpec`: by-id record of each seeded run (clamped, path-missing, clean) equals the committed `shared-test-fixtures/paging/run-history-*.json` and validates against the schema. Verify: red before implementation.
- [x] 1.3 helio-mcp `pagingRelay.test.ts`: move the fake to answer `/run-history/<runId>` with a single record; add "exactly one request, to `/api/pipelines/p1/run-history/run-1`, and none to `/run-history`"; add "a 404 (older backend) leaves `pagingStops` absent, run result otherwise identical, no fallback request"; keep the existing fixture, absent-vs-`[]`, by-id (body id mismatch → absent), and swallowed-error cases. Verify: red on the current relay.
- [x] 1.4 Commit the red runs as `.txt` under the change dir (or record why the hook refused).

## 2. Backend

- [x] 2.1 `PipelineRunRepository.findByIdForPipelineInternal(pipelineId, runId)` filtering id AND pipeline_id; record `EXPLAIN` against the lane DB as evidence (expect PK index scan; escalate if not). Verify: repository/route tests.
- [x] 2.2 Extract the shared row→`PipelineRunRecord` mapping; add `PipelineRunQueries.record` + `PipelineRunService.record` with access check first and the one constant `NotFound("Run not found")`. Verify: existing run-history specs still pass.
- [x] 2.3 `PipelineRunHistoryRoutes`: add `path(Segment)` GET beside the list route. Verify: 1.1 and 1.2 go green.
- [x] 2.4 `schemas/pipelines/pipeline-run-record.schema.json` description names `GET /api/pipelines/:id/run-history/:runId`; add the route to CLAUDE.md's key endpoints and `docs/agent-native.md` where run-history is described. Verify: schema validation specs pass.

## 3. helio-mcp

- [x] 3.1 `HelioApi.getPipelineRunRecord` next to `getPipelineRunHistory`; `pagingStopFields` uses it once, keeps the id check and error swallowing, no fallback. Verify: 1.3 green; full helio-mcp test suite, lint and typecheck pass.

## 4. Mutations and gates

- [x] 4.1 Mutations, each shown red then reverted, recorded as evidence: (a) drop the `findByIdShared` access check in `record` → stranger test red; (b) drop the pipeline_id filter → other-pipeline test red; (c) relay reverted to the full-history read → one-bounded-request test red; (d) relay drops the id check → mismatch test red; (e) stranger message differs from run-not-found → identical-body test red.
- [x] 4.2 Run the touched backend specs in full plus `PipelineAclSpec`, `PipelineRunRoutesSpec`, `PipelineRunHistorySchemaSpec`, `PagingSeamSpec`, `RestPagingEarlyStopRunSpec` (shards under the timeout), the helio-mcp suite, and the pre-commit hook.
