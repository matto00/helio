## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: a146de8c9a91ff0e6833e5bdd318b18c09e1db29 (one commit over live base 9795cc61ac7b5cf06ccfe0396edde32ef9783aa0,
resolved by `resolve-review-base.sh` against origin/main).

### What I verified (with evidence)

- Spawn-cwd guard: `assert-cwd.sh` printed `READY ... branch=task/check-panel-ask-close/HEL-2055`.
- Diff (`git diff 9795cc61a...HEAD`): the only non-openspec file is `frontend/src/features/ask/usePanelAskState.test.tsx`
  (+9/-4). No production source changed. The `Shell` gains a `close` button wired to the hook's own `closeAsk`, and its
  `<output>` adds `dashboardId`; the first test's expectation moved from `2:false:none` to `2:false:none:none` (same
  fields plus one, same meaning).
- AC1 (the test checks the close): lines 54-55 click `close` and assert `0:false:d1:p1`. Not renaming is correct: the hook
  closes with `setAsk((prev) => ({ ...prev, open: false }))` (`usePanelAskState.ts:30`), and `App.tsx:270-276` mounts
  `AskDrawer` only while `ask.panelId !== null`, passing `open={ask.open}`, so keeping the panel is the intended behaviour.
- AC2 (green now, red when close clears the panel), all my own runs, `nice -n 19 npx jest --maxWorkers=3` on the full test
  file, no pipes:
  - Current code: 2 passed, exit 0.
  - Mutation A (`closeAsk` adds `panelId: null`): exit 1, 1 failed / 1 passed, failure at line 55, Expected
    `"0:false:d1:p1"`, Received `"0:false:d1:none"`. This matches the committed `red-run.txt` byte for byte in the
    relevant lines.
  - Mutation B (my own extra: `closeAsk` becomes a no-op, `open: prev.open`): exit 1, Received `"0:true:d1:p1"`. So the
    close click really drives `closeAsk`, and the assertion is not vacuous.
  - Each mutation was reverted with `git checkout -- src/features/ask/usePanelAskState.ts`; `git diff --exit-code` on the
    file was empty and a re-run passed 2/2. `git status --short` afterwards shows only the evaluator's untracked
    `evaluation-1.md`; HEAD unchanged.
- Gates: `eslint --max-warnings=0` on the test file exit 0; `prettier --check` exit 0; `tsc --noEmit -p tsconfig.json`
  exit 0.
- UI judgment: not applicable. The only `frontend/**` change is a Jest test file; no view changes, so no servers started.
- Debugging law: not a bug fix (test-coverage follow-up of HEL-2031), so no root-cause record is needed; the red-first
  evidence is present and reproduced.

### Verdict: CONFIRM

### Non-blocking notes

- `restoreFocusSelector` retention on close is still unasserted; the design scoped it out explicitly, and the ticket names
  only the panel. Reasonable.
