## Standing Constraints

## 1. Tests

- [x] 1.1 Run `cd frontend && nice -n 19 npm ci` in the worktree; verify it exits zero
- [x] 1.2 Add a "close" button calling `closeAsk` and the dashboard id to the `Shell` output in `usePanelAskState.test.tsx`; update the first test's expected string; verify the first test still passes
- [x] 1.3 Extend "opens for the requested panel and closes keeping the panel" to click close and assert `0:false:d1:p1`; verify it passes on current code
- [x] 1.4 Mutate `closeAsk` to clear `panelId`, run the full test file (3 workers), save the failing output as `openspec/changes/check-panel-ask-close/red-run.txt` via Write, revert the mutation, verify `git diff usePanelAskState.ts` is empty
- [x] 1.5 Commit the red evidence and the test change; verify the full test file and lint/typecheck pass via the pre-commit hook
