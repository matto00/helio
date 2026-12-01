## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 3f332a20b3d562a9e552eff701a1843cc760436a. Diff base resolved live: 0a56774530119cdd5557f50cf1857c227f1f3e85.
Commits: 245c5c3ea (red evidence), 3f332a20b (implementation).

### Phase 1: Spec Review — FAIL

- AC1 (floor for run_pipeline dry and real, and for the CSV multipart upload, max(configured, 120)): PASS.
  `helioApi.ts:905` (run POST only; the follow-up summary GET keeps the default, per design Decision 4) and
  `helioApi.ts:706-708` (CSV content branch). `postMultipart` forwards `options` to `dispatch` (`httpClient.ts:330-336`),
  and the combine rule is unchanged at `httpClient.ts:378`.
- AC2 (README states which calls get which timeout, the env var, and that the server may still finish the work): the
  content is there, but one row is wrong (Change Request 1).
- AC3 (red first, committed as .txt): PASS. `red-run.txt` is in 245c5c3ea, before the implementation commit, and shows
  3 failed with "Expected: 120000, Received: 30000".
- AC4 (mutations; non-floor regression): PASS, and I re-ran two of them myself (see Phase 2).
- AC5 (real `node:http` server with an injected timer): PASS. The server accepts connections and never answers, and
  `startTimer` is a recording double, so nothing waits in real time.
- tasks.md: every task is done and matches the diff. No scope creep. The MODIFIED spec delta keeps the base
  requirement's header and its existing "Ask is not cut" scenario.
- `workflow-state.md` CONSTRAINTS: `[]`. The lane constraints are honored. `config.ts`, `httpConfig.ts` and `infra/`
  are unchanged (empty `git diff --stat`). `httpClient.ts` is not split. The added lines under `helio-mcp/src` contain
  0 occurrences of "credential" (case-insensitive grep of the `+` lines).

### Phase 2: Code Review — PASS

Gates I ran myself in WORKTREE_PATH (the changed files are under `helio-mcp/**` and `openspec/changes/**`, so neither
the frontend nor the backend gate set is triggered; I ran the helio-mcp equivalents):
- `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src/httpClient.longRequestTimeout.test.ts`: 9/9 pass.
- `nice -n 19 npx jest --maxWorkers=3 helio-mcp/`: 86 suites, 933 tests, all pass (this includes the existing
  ask/refinement timeout tests after the rename).
- `helio-mcp` `npm run typecheck`: exit 0.
- `eslint --max-warnings=0` on the changed .ts files: exit 0. `prettier --check` on every changed file: exit 0.

Mutations I ran myself, in a throwaway detached worktree at the reviewed SHA (removed afterward and confirmed gone
from `git worktree list`). WORKTREE_PATH was not touched.
- A: removed `{ minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS }` from `runPipeline`. Result: runPipeline (real) and
  (dry) at the default config go red (Expected 120000, Received 30000); 2 failed, 7 passed.
- B: made `postMultipart` always pass `{ minTimeoutSeconds: 120 }`. Result: the `uploadImage` regression goes red;
  1 failed, 8 passed.
- The executor's CSV-branch mutation (`mutation-2-csv.txt`, 1 failed) is consistent with these results.

Code quality: the change is minimal and opt-in per call site, as in design Decision 1. The rename has no leftover
references (grep for `MODEL_ROUTE_TIMEOUT` returns zero hits). The doc comment on the constant is accurate. No dead
code, no type escape hatches.

### Phase 3: UI Review — N/A

No trigger path changed (`frontend/**`, `ApiRoutes.scala`, `schemas/**`, `openspec/specs/**`). Dev servers are not
needed for a helio-mcp client-only diff, and I did not start any.

### Overall: FAIL

### Change Requests

1. `helio-mcp/README.md`, Request timeouts table, the `ask_dashboard` row: it lists the route as
   "`POST /api/dashboards/:id/ask`, `/api/outputs/:id/ask`". helio-mcp never calls `/api/outputs/:id/ask`. The only ask
   call is `HelioApi.askDashboard` at `helio-mcp/src/helioApi.ts:1337-1344`, which posts to `/api/dashboards/:id/ask`.
   `tools/ask.ts` registers only `ask_dashboard`, through `askDashboardHandler`, and a grep for `outputs/.*ask` under
   `helio-mcp/src` finds nothing. Change the cell to "`ask_dashboard` (`POST /api/dashboards/:id/ask`)". Every other
   row checks out against the code: `propose_patch_set` -> `/api/refinements` (`helioApi.ts:1145`); `run_pipeline` ->
   `/api/pipelines/:id/run` (`helioApi.ts:902-906`); `create_csv_data_source` with `content` -> multipart
   `/api/data-sources` (`helioApi.ts:706`); the "everything else" row is true because `minTimeoutSeconds` has exactly
   4 callers. The tool names match their registrations (`ask.ts:31`, `refinement.ts:45`, `write.ts:240/621/714`,
   `pipelineProposal.ts:207`). The 60 s SDK default matches `httpClient.ts:178`.

### Non-blocking Suggestions

- The test's `firstTimer()` polls in real time (up to 200 x 5 ms) until the client arms its timer. This is fine, but if
  `dispatch` ever arms the timer later, the test will fail as "no timer was started" rather than with a clearer
  assertion.
