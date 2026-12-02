## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 84faeefe9a73d6cb156528f20104ff0d354d963a.

### What I verified (with evidence)

- **Premise: both apply routes run a pipeline synchronously, and the dashboard apply does not.** Confirmed from source:
  - `PipelineProposalRoutes.scala:47-50`: `apply-proposal` -> `proposalService.apply`. In `PipelineProposalService.scala`, `apply` (204) -> `createPipeline` (558) -> `finishPipeline` (597) -> `pipelineRunService.submit(pipelineId, isDry = false, user)` (632). The future is flatMapped, and the run result (`blocked`, `Left`) decides rollback versus response. So the HTTP answer waits for the run.
  - `CombinedProposalRoutes.scala:48-51`: `proposals/apply` -> `CombinedProposalService.apply`, which awaits `pipelineProposalService.apply` before `applyDashboardPhase`. It is synchronous too.
  - `DashboardProposalService`: no `pipelineRunService`/`submit` reference. It is dashboard-only.
- **Client facts in design.md are correct:** `LONG_REQUEST_TIMEOUT_SECONDS = 120` (httpClient.ts:77). The floor is `Math.max(this.timeoutSeconds, options?.minTimeoutSeconds ?? 0)` (httpClient.ts:250). `post(path, body, query, options)` takes the options fourth (168-174). `proposePatchSet` already uses `post(..., undefined, { minTimeoutSeconds })` (helioApi.ts:1145-1147). The two apply methods (1178-1179, 1191-1192) pass no options. `applyProposal` (1127-1134) posts to `/api/dashboards/apply-proposal`.
- **Test file:** `httpClient.longRequestTimeout.test.ts` has `longCalls`/`defaultCalls` tables, a 120 s case and a 200 s case for `longCalls`, and a 30 s case for `defaultCalls`. The plan to extend it fits.
- **README:** "four long calls" appears at lines 47, 51 and 148. The table row at 59 lists `apply_pipeline_proposal` under "Everything else". The note at 64 covers run_pipeline and the CSV upload. Task 3.1 covers each of these.
- **Spec delta:** the MODIFIED requirement is a full restatement of the base requirement (openspec/specs/mcp-http-request-robustness/spec.md:33-63) plus the new routes, one new scenario, and extended 200 s and default scenarios. It is consistent with the proposal.
- **AC coverage:** AC1 (floor + red tests) -> tasks 1.1/1.2/2.1/2.3. AC2 (non-pipeline call keeps default) -> `applyProposal` added to `defaultCalls`. AC3 (README) -> 3.1. No backend change. Scope is tight, with no drift.
- Sibling collision note (HEL-547 near helioApi.ts ~751) is plausible and non-blocking.

### Verdict: REFUTE

### Change Requests

1. **The red-first and mutation acceptance signals are factually wrong for the 200 s rows (tasks.md 1.2 and 2.3; design.md Decision 3).** Task 1.2 says to "confirm the four new floor rows (120 s and 200 s for each call) fail" before implementation. That cannot happen. The 200 s case builds the client with `requestTimeoutSeconds = 200`, and without the floor the limit is `Math.max(200, 0) = 200` (httpClient.ts:250). That is exactly the 200_000 the row expects, so both new 200 s rows **pass** without the change. Only the two 120 s rows go red. Task 2.3 inherits the same error: removing one call's floor turns only that call's **120 s** row red, not "that call's rows". An implementer who follows the tasks literally will see a red run that contradicts its own acceptance signal. They will then either stall or record evidence that misstates what went red. Revise 1.2 to expect exactly two red rows (the 120 s row for each new call), with both 200 s rows and the `applyProposal` default row passing. Revise 2.3 to expect exactly that call's 120 s row to go red. In design.md Decision 3, say that the 200 s rows show the configured value still wins and are not red-capable for this change.

### Non-blocking notes

- Task 1.2 says to run the spec file "from the repo root". Per CLAUDE.md, root `npm test -- --testPathPatterns` does not narrow. Invoke jest directly, e.g. `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src/httpClient.longRequestTimeout.test.ts` against the root `jest.config.cjs`, or whatever the helio-mcp suite actually uses. Name the exact command in the task so the `.txt` evidence is reproducible.
- Consider updating the test file header's description ("the synchronous pipeline run and the CSV content upload") along with the HEL-1927 mention. Task 1.1 partly covers this.
