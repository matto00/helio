## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: `b6aaa00bd9cff062cf6211ea04d63271c3e53ab9`. The base was resolved live with
`resolve-review-base.sh` as `84faeefe9a73d6cb156528f20104ff0d354d963a`.

### Phase 1: Spec Review — PASS
Issues: none

- AC1 (both calls get the 120 s floor, with tests that go red without it): met.
  `helio-mcp/src/helioApi.ts:1179-1186` (`applyPipelineProposal`) and `:1198-1205` (`applyCombinedProposal`)
  pass `{ minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS }` as the fourth `post` argument, the same
  shape `proposePatchSet` uses. The rows are in `httpClient.longRequestTimeout.test.ts` `longCalls`.
- AC2 (a call that does not run a pipeline keeps the configured default): met. `applyProposal`
  (`POST /api/dashboards/apply-proposal`) was added to `defaultCalls` and requests 30 s.
- AC3 (README timeout table): met. Both tools have their own 120 s rows,
  `apply_pipeline_proposal` was removed from "Everything else", `apply_proposal` was added there,
  "four" became "six" in the intro and both env tables, and the timed-out-call note was extended.
- Driver premise (both calls run a pipeline synchronously): verified independently, not taken on trust.
  `PipelineProposalService.scala:632` calls `pipelineRunService.submit(pipelineId, isDry = false, user)`
  inside the apply `flatMap` and returns `run = runResult` in the response.
  `CombinedProposalService.scala:115` awaits `pipelineProposalService.apply`.
  `DashboardProposalService.scala` has no `submit` or `pipelineRunService` reference.
- Spec delta: MODIFIED `Model-backed routes get a longer timeout`. It keeps every existing scenario and adds
  the two routes plus the dashboard-only exclusion. `openspec validate apply-proposal-timeout-floor
  --type change` reports valid, and `npm run check:openspec` is clean.
- All tasks are marked done and match the diff. No scope creep: `helioApi.ts` changes only the two methods
  and their doc comments. No backend or schema change and no migration.
- `CONSTRAINTS: []`: there is nothing further to honor.

### Phase 2: Code Review — PASS
Issues: none

These gates were re-run fresh in `WORKTREE_PATH` (CLEAN_WORKTREE not set). No changed file
matches `frontend/**` or `backend/**`, so I ran the helio-mcp equivalents:
- Spec file, `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src/httpClient.longRequestTimeout.test.ts`:
  14/14 passed.
- Full helio-mcp suite, `npx jest --maxWorkers=3 helio-mcp`: 86 suites, 938 tests, all passed.
- `eslint --max-warnings=0` on the changed TS files: clean. `prettier --check` on every changed file: clean.
- `npm run check:helio-mcp-types` (`tsc --noEmit`): clean.

Independent mutations (my own runs, not the committed `.txt`). Each was restored from a byte copy, and
`git diff --quiet` was confirmed afterward:
- I removed the `applyPipelineProposal` floor (replaced it with `undefined`). Exactly one test went red:
  "applyPipelineProposal requests 120 s at the default configuration" (1 failed, 13 passed).
- I removed the `applyCombinedProposal` floor. Exactly one test went red: "applyCombinedProposal requests
  120 s at the default configuration" (1 failed, 13 passed).
- Inverse mutation, a floor added to the dashboard-only `applyProposal`: exactly
  "applyProposal (dashboard-only apply) requests 30 s at the default configuration" went red. So the
  non-pipeline proof can fail; it is not vacuous.
- The committed `red-run.txt` (2 failed, 12 passed: the two new 120 s rows), `green-run.txt` and
  `mutation-run.txt` agree with these fresh runs. As the design says, the 200 s rows pass with or without
  the floor (`Math.max(200, 0)`), and the design states this rather than presenting them as red-capable.

Code quality: the change reuses the existing per-call option and adds no new abstraction. The
`{} as Parameters<...>[0]` casts in the test are justified: the server never answers, so the body
content does not matter (design Decision 2). The doc comments name HEL-1927, which matches the file's
existing convention. No dead code or TODOs.

### Phase 3: UI Review — N/A
No file matches `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**`. The spec delta is
under `openspec/changes/`. No servers were started.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `red-run.txt` was committed in the same commit as the implementation, because the pre-commit hook refuses
  a red-only commit (the driver's C12 allows this). Its red state is corroborated by the fresh mutation runs
  above. The commit order is not the evidence.
