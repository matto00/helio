## Context

`frontend/src/features/ask/usePanelAskState.ts` closes with `setAsk((prev) => ({ ...prev, open: false }))`: the panel id,
dashboard id and `restoreFocusSelector` survive the close. `frontend/src/app/App.tsx` mounts `AskDrawer` while
`ask.dashboardId === selectedDashboardId && ask.panelId !== null` and passes `open={ask.open}`, so a kept panel keeps the
drawer mounted with `open=false` through its close (exit transition and focus return to `restoreFocusSelector`). A close
that cleared `panelId` would unmount the drawer at once. So "closes keeping the panel" is the hook's intended behaviour
and the test should check it, not be renamed.

## Goals / Non-Goals

**Goals:** the test closes the ask and asserts `open === false` with the same `panelId` and `dashboardId`; that assertion
is red against a `closeAsk` that clears the panel.

**Non-Goals:** production code changes; asserting `restoreFocusSelector` retention (out of the ticket's wording; the
mutation the ticket names is "clears the panel").

## Decisions

- **Add the close check, do not rename.** Grounded in the hook body and the `App.tsx` mount condition above.
- **Drive the close through the hook's own `closeAsk`.** Add a "close" button to the test's `Shell` that calls `closeAsk`
  from `usePanelAskState()`, and include `ask.dashboardId` in the `<output>` text (e.g. `0:false:d1:p1`). Alternative:
  `renderHook` on the hook alone. Rejected: the existing file uses the `Shell`/`PanelAskProvider` harness and the first
  test's string assertion must be updated consistently anyway; one harness keeps the file coherent.
- **The first test's expected string is updated to the new output format** (`2:false:none:none`); its meaning is unchanged.
- **Red evidence:** temporarily mutate `closeAsk` to `setAsk((prev) => ({ ...prev, open: false, panelId: null }))` (and a
  second mutation also clearing `dashboardId` is optional), run the full test file, save the failing output as
  `openspec/changes/check-panel-ask-close/red-run.txt`, revert the mutation, commit the evidence. Never commit the mutated
  hook. If the pre-commit hook refuses the red commit, keep the `.txt` and say so in the PR.

## Risks / Trade-offs

- [The output string format change could hide a regression in the first test] → it keeps every field it had and adds one;
  the evaluator compares old vs new expected values.

## Planner Notes

- Self-approved: test-only change, no escalation triggers (no dependency, API or architecture change).
- File stays far under the ~400-line limit (currently 50 lines).
