## Context

`HelioHttpClient` (helio-mcp/src/httpClient.ts) computes each request's limit as `Math.max(this.timeoutSeconds, options?.minTimeoutSeconds ?? 0)`; `LONG_REQUEST_TIMEOUT_SECONDS = 120` is exported there. HEL-1913 moved the attempt/timer code into `httpAttempt.ts` and error classes into `httpErrors.ts`, but the floor computation and the constant stay in `httpClient.ts`, and `HelioApi` passes the floor per call (`runPipeline`, `createCsvDataSource` content branch, `proposePatchSet`, `askDashboard`). `post(path, body, query?, options?)` takes the options as its fourth argument (as `proposePatchSet` does).

Backend trace (premise evidence): `PipelineProposalService.apply` -> `createPipeline` -> `finishPipeline` -> `pipelineRunService.submit(isDry = false)`, awaited; `CombinedProposalService.apply` awaits `pipelineProposalService.apply` before its dashboard phase. Both run the pipeline synchronously. `DashboardProposalService.apply` (`/api/dashboards/apply-proposal`) creates a dashboard and panels only.

## Goals / Non-Goals

**Goals:**
- `applyPipelineProposal` and `applyCombinedProposal` use max(configured, 120 s).
- Tests that are red without the change, one per call (the 120 s row), plus a proof that a non-pipeline call (the dashboard-only `applyProposal`, and the existing defaults) keeps the configured value.
- README table, intro count and note updated; spec delta.

**Non-Goals:**
- `validatePipelineProposal` / `proposePipeline`-style dry runs: they fetch source schemas but do not run a pipeline; out of scope (unchanged).
- Making apply asynchronous, retry/idempotency of apply, MCP client-side timeouts (documented already), any backend change, MCP deploy.

## Decisions

1. **Reuse the existing per-call `minTimeoutSeconds` option** with `LONG_REQUEST_TIMEOUT_SECONDS`, exactly as `proposePatchSet` does (`post(path, body, undefined, { minTimeoutSeconds: ... })`). Alternative (a route-based allow-list inside the client) rejected: the codebase deliberately keeps the floor at the call site, and HEL-1912 established that shape.
2. **Tests extend `httpClient.longRequestTimeout.test.ts`'s `longCalls`/`defaultCalls` tables** rather than a new file: same real `node:http` never-answering server and injected timer, so both the 120 s and the 200 s cases cover the new calls. The non-pipeline proof adds `applyProposal` (dashboard-only apply) to `defaultCalls`, the closest neighbour that could be wrongly floored. Proposal bodies are minimal objects cast to the parameter type; the server never answers, so content is irrelevant.
3. **Red first**: add the test rows, run the full spec file (`nice -n 19 npx jest --maxWorkers=3 helio-mcp/src/httpClient.longRequestTimeout.test.ts`, root `jest.config.cjs`), commit its output as `.txt` under the change directory before touching `helioApi.ts`. Only the two 120 s rows are red-capable: without the floor the limit is `Math.max(configured, 0)`, so the 200 s rows (configured 200) pass before and after and show only that a larger configured value still wins. Mutation: after implementing, removing each call's floor individually must turn exactly that call's 120 s row red (recorded as `.txt`).
4. **README**: move `apply_pipeline_proposal` out of "Everything else" into its own row and add an `apply_combined_proposal` row; change "four" to "six" in the intro and both env-table cells; extend the "a timed-out call may still finish" note: a timed-out apply may still create the pipeline (and sources/dashboard) and run it, so list pipelines before retrying to avoid a duplicate.
5. **Merge-friendliness with HEL-547**: its branch edits `helioApi.ts` around line 751 only; our edits are confined to the two apply methods (~1179/1192), so no textual overlap.

## Risks / Trade-offs

- An apply whose pipeline genuinely exceeds 120 s still times out client-side while the backend continues; mitigated by the README note (same posture as `run_pipeline`).
- The MCP client's own per-request timeout (60 s SDK default) may still cut the call first; already documented.
