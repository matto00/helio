## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 84faeefe9a73d6cb156528f20104ff0d354d963a (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Round-1 CR 1 is resolved.**
  - tasks.md 1.2 now expects exactly two red rows, the 120 s rows for `applyPipelineProposal` and `applyCombinedProposal`. It states that both new 200 s rows and the `applyProposal` default row pass, with the reason (`Math.max(200, 0)`).
  - tasks.md 2.3 now expects "exactly that call's 120 s row goes red (every other row stays green)".
  - design.md Decision 3 says only the two 120 s rows can go red, and that the 200 s rows only show that a larger configured value still wins.
  - These match the code: `httpClient.ts:250` computes `Math.max(this.timeoutSeconds, options?.minTimeoutSeconds ?? 0)`. The test file's 120 s case (`longRequestTimeout.test.ts:101-110`) expects `timer.ms` 120_000 at the default configuration, which is 30 without the floor, so that row goes red. The 200 s case (113-119) builds with 200, so it passes either way.
- **Round-1 non-blocking note (exact command) is addressed.** tasks.md 1.2 and design.md Decision 3 name `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src/httpClient.longRequestTimeout.test.ts`, run from the worktree root against the root `jest.config.cjs`. The worktree has no `node_modules` of its own. I ran `npx --no-install jest --version` from the worktree root and it printed 30.1.3, so it resolves up to the main checkout's install. The HEL-1912 evidence records the same command running 9/9. The root config collects `helio-mcp/src/**` and anchors the worktree ignore to `<rootDir>`, so the test is not silently skipped. The command is runnable and reproducible.
- **Backend premise, re-derived.**
  - `PipelineProposalService.finishPipeline` (597) calls `pipelineRunService.submit(pipelineId, isDry = false, user).flatMap {...}` (632). The response depends on the run result (rollback on `Left`/blocked), so the HTTP answer waits for the run.
  - The other branch (an unsupported kind or a fetch error) calls `recordUnrunnable` and does not run. That is fast, and the floor does not harm it.
  - `CombinedProposalService.scala:115` flatMaps `pipelineProposalService.apply`, so it is synchronous too.
  - `DashboardProposalService` has no `pipelineRunService` reference. The premise holds.
- **Client mechanics.**
  - `LONG_REQUEST_TIMEOUT_SECONDS = 120` (httpClient.ts:77) is already imported in helioApi.ts:25.
  - `post(path, body, query?, options?)` (httpClient.ts:168-174). `proposePatchSet` (helioApi.ts:1145-1147) shows the planned call shape.
  - `applyPipelineProposal` (1179) and `applyCombinedProposal` (1192) pass no options today. `applyProposal` (1127-1134) posts to `/api/dashboards/apply-proposal`, so it is the right non-pipeline default-row proof for AC2.
- **README targets exist.** "four long calls" appears at lines 47, 51 and 148. `apply_pipeline_proposal` is listed under "Everything else" at line 59. The timed-out-call note is at line 64. Task 3.1 and Decision 4 cover each one.
- **Spec delta.** It is a full MODIFIED restatement. It adds both routes to the floor, a new apply scenario, an extended 200 s scenario, and the dashboard-only apply in the default scenario. It agrees with the proposal and design.
- **AC trace.**
  - AC1 (floor plus red tests) is covered by 1.1, 1.2, 2.1 and 2.3. The driver's red-first `.txt` and per-call mutation requirements are covered too.
  - AC2 (a non-pipeline call keeps the default) is covered by the `applyProposal` row in `defaultCalls`.
  - AC3 (README) is covered by 3.1.
  - The "no backend change / no MCP deploy" constraint is stated in Non-Goals and Impact.
  - No scope drift, no placeholders, no contradictions between the artifacts.

### Verdict: CONFIRM

### Non-blocking notes

- design.md Context writes the signature as `post(path, body, init?, options?)`. The real third parameter is `query?` (httpClient.ts:171). Decision 1's example (`post(path, body, undefined, {...})`) is still correct, so this is wording only.
- tasks.md has an empty "Standing Constraints" heading. It is harmless.
