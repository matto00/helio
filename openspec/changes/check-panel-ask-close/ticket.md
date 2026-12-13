# HEL-2055: Make the usePanelAskState open-and-close test check the close

## Description

The test "opens for the requested panel and closes keeping the panel" in `usePanelAskState.test.tsx` checks only that
the ask opens. Its name promises a check on the close as well.

## Acceptance criteria

- [ ] The test checks that closing the ask keeps the panel it was opened for, or it is renamed to describe only what it
      checks.
- [ ] If the close check is added, it fails when the close handler clears the panel (show that failing run), and passes
      on the current code.

## Agent notes

The test file is `frontend/src/features/ask/usePanelAskState.test.tsx`. Both the evaluator and the final skeptic noted
this on HEL-2031.

origin_kind: followup
origin_ticket: HEL-2031
