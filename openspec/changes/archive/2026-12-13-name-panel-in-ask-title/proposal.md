## Why

The panel ask drawer (desktop) and sheet (390 px) are titled "Ask about this panel". Once the backdrop or the sheet
covers the dashboard the panel is hidden, so the reader cannot tell which panel "this" is (HEL-2053, a HEL-2031
review note).

## What Changes

- The drawer/sheet title names the panel: `Ask about "<panel title>"`, the same quoted-name shape as the share dialogs
  (`Share "<name>"`). One title line, no subtitle.
- A long title is shortened visually only: the heading clamps to two lines with an ellipsis. The full text stays in the
  DOM, in the heading's `title` tooltip and in the dialog's accessible name.
- A panel with no usable title (blank, whitespace-only, or not found in the loaded panels) keeps the label
  "Ask about this panel".
- The title follows a rename of the panel while the drawer is open (read from the panels store, not frozen at open).
- e2e locators and unit tests that find the dialog by the name "Ask about this panel" are updated.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `ask-ui`: adds a requirement that the panel ask surface's title names its panel, with the long-title and untitled
  rules.

## Impact

- `frontend/src/features/ask/ui/AskDrawer.tsx`, `frontend/src/features/ask/ui/ask.css`, a small pure title helper in
  `frontend/src/features/ask/`, and their unit tests.
- e2e: `e2e/support/hel1746-ask-ui.ts`, `e2e/hel1781-ask-shared-dashboard.spec.ts`,
  `e2e/support/modalScrollExtent/cases.ts` (dialog name locators), plus one new or extended e2e for the visible title.
- `DESIGN.md`: one sentence on the ask drawer title.
- No backend, schema or API change.

## Non-goals

- The entry-point labels (the ⋮ menu item and the detail-modal button stay "Ask about this panel": the panel is visible
  there).
- The Output sheet's ask section (it already sits under the Output's name).
- Changing `Modal`/`BottomSheet` title behaviour for every other dialog.
