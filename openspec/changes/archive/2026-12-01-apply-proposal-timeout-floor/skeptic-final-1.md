## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `b6aaa00bd9cff062cf6211ea04d63271c3e53ab9` against live base `84faeefe9a73d6cb156528f20104ff0d354d963a` (resolve-review-base.sh, exit 0). One commit, 15 files. Only `helio-mcp/src/helioApi.ts`, `helio-mcp/src/httpClient.longRequestTimeout.test.ts` and `helio-mcp/README.md` are code or docs; the rest is the change dir. No backend change and no migration.

### What I verified (with evidence)

- **Premise (both calls run a pipeline synchronously).** I traced this in the backend myself. `PipelineProposalService.apply` calls `pipelineRunService.submit(pipelineId, isDry = false, user)` at line 632 and waits for it before answering: a failed or blocked run triggers a rollback, and success returns `run = runResult`. `CombinedProposalService.apply` (line 99+) calls `pipelineProposalService.apply` and only then runs the dashboard phase. `DashboardProposalService` has no reference to `RunService` or `submit(`, so the dashboard-only `applyProposal` does not run a pipeline.
- **AC1, part 1: both calls get the floor.** At `helioApi.ts:1180-1185` (`applyPipelineProposal`) and `helioApi.ts:1199-1204` (`applyCombinedProposal`), each call passes `{ minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS }`. That is the same mechanism and constant (`httpClient.ts:77` = 120, applied at `httpClient.ts:250` as a `Math.max`) that the existing HEL-1912 sites use.
- **AC1, part 2: tests in the existing style that go red without the floor.** Both calls were added to `longCalls` in `httpClient.longRequestTimeout.test.ts`, so they get the 120 s default-config case and the 200 s case. I ran the file fresh: 14/14 pass. I then ran my own mutations, restoring the file after each with `git checkout`:
  - I replaced the floor option at line 1184 with `undefined`. Result: exit 1, `✕ applyPipelineProposal requests 120 s at the default configuration`, 1 failed / 13 passed.
  - I did the same at line 1203. Result: exit 1, `✕ applyCombinedProposal requests 120 s at the default configuration`, 1 failed / 13 passed.
  - The committed `red-run.txt` shows the same two failures before the fix.
- **AC2: a call that does not run a pipeline keeps the configured default.** `applyProposal (dashboard-only apply)` was added to `defaultCalls` and asserts 30 000 ms. I mutated it by adding the floor to `applyProposal` at line 1132. Result: exit 1, `✕ applyProposal (dashboard-only apply) requests 30 s`, so this test is a real guard and cannot pass vacuously. The existing listDataSources, uploadImage and CSV `sourceUrl` default cases still pass.
- **AC3: README timeout table.** It has two new rows (`apply_pipeline_proposal`, `apply_combined_proposal`). `apply_pipeline_proposal` was moved out of the "Everything else" row, and `apply_proposal` was named there instead. The count changed from "four" to "six" in three places. I checked the six against the code: there are exactly six `minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS` sites (lines 707 CSV multipart, 905 run, 1146 refinements, 1184, 1203, 1355 ask). The tool names exist in `tools/combinedProposal.ts:53` and `tools/proposal.ts:183`. The new duplicate-on-retry note is accurate, because the backend creates the pipeline and its sources and runs it before answering. A grep of the repo, excluding archive, found no remaining "four calls" wording.
- **Spec delta.** The MODIFIED requirement keeps all 5 base scenarios from `openspec/specs/mcp-http-request-robustness/spec.md` and adds one for the proposal apply. `openspec validate apply-proposal-timeout-floor --strict` reports the change as valid.
- **Gates (run fresh):**
  - helio-mcp typecheck: exit 0.
  - eslint `--max-warnings=0` on the changed TS files: exit 0.
  - prettier `--check` on the README, the TS files and the spec delta: clean.
  - Full helio-mcp jest suite with 3 workers: 86 suites and 938 tests passed, exit 0.
  - Evidence is in `/home/matt/Development/helio/.concertino/scratch/HEL-1927/skeptic-*.txt`.
- **Worktree hygiene.** After the mutations, `git status --short` shows only the evaluator's untracked `evaluation-1.md` (not mine) plus this report.
- **UI.** There are no `frontend/**` changes, so the design-judgment step does not apply and I started no servers.

### Verdict: CONFIRM

### Non-blocking notes

- The tests call the API with `{}` cast to the proposal type. That is acceptable here because the server never answers and only the timer duration is asserted, which matches the existing file's style.
