## Standing Constraints

## 1. Red first

- [x] 1.1 Add `applyPipelineProposal` and `applyCombinedProposal` rows to `longCalls`, and `applyProposal` (dashboard-only apply) to `defaultCalls`, in `helio-mcp/src/httpClient.longRequestTimeout.test.ts`; update the file header to mention HEL-1927.
- [x] 1.2 Run the full spec file with the root jest config: `nice -n 19 npx jest --maxWorkers=3 helio-mcp/src/httpClient.longRequestTimeout.test.ts` (from the worktree root; root `npm test -- --testPathPatterns` does not narrow). Expect exactly two red rows: the 120 s row of `applyPipelineProposal` and of `applyCombinedProposal`. Both new 200 s rows pass without the change (the configured 200 already wins: `Math.max(200, 0)`), and the `applyProposal` default row passes. Commit the output as `openspec/changes/apply-proposal-timeout-floor/red-run.txt` before any implementation edit.

## 2. Implement

- [x] 2.1 Pass `{ minTimeoutSeconds: LONG_REQUEST_TIMEOUT_SECONDS }` (fourth `post` argument) in `HelioApi.applyPipelineProposal` and `HelioApi.applyCombinedProposal`; touch nothing else in `helioApi.ts` beyond those calls and their doc comments.
- [x] 2.2 Re-run the spec file green; record as `green-run.txt`.
- [x] 2.3 Mutations: remove each call's floor in turn, confirm exactly that call's 120 s row goes red (every other row stays green), restore; record as `mutation-run.txt`.

## 3. Docs and spec

- [x] 3.1 Update `helio-mcp/README.md`: Request timeouts intro and table (new rows for both tools, remove `apply_pipeline_proposal` from "Everything else"), "four long calls" -> "six" in both env tables, the timed-out-call note.
- [x] 3.2 `openspec validate apply-proposal-timeout-floor --type change` passes.

## 4. Gates

- [x] 4.1 Run the full helio-mcp jest suite and the repo lint/format/typecheck gates that cover helio-mcp; commit through the pre-commit hook.
