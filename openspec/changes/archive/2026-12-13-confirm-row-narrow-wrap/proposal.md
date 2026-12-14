## Why

At 390 px the shared inline confirm row (`ConfirmInline`) squeezes its two buttons until each label breaks onto three
lines (measured on the source detail panel's "Save and re-read" / "Back to editing" row, about 55 px tall). The row is
shared by 12 screens, so any caller in a narrow container can show the same broken labels.

## What Changes

- The confirm row's button labels never break inside a label. When the prompt text and both buttons do not fit on one
  line, the buttons move together onto a line under the prompt (a deliberate stack), instead of each label wrapping.
- The fix lives in the shared component's stylesheet, so every caller gets it; no caller-specific overrides unless a
  measured caller needs one.
- A before/after measurement table for every caller (390 px and desktop, light and dark) is recorded as evidence.
- A new fast e2e at 390 px that fails on today's main and passes with the fix.

## Capabilities

### New Capabilities

- `shared-confirm-inline-layout`: how the shared inline confirm row lays out its prompt and buttons when space is short.

### Modified Capabilities

(none)

## Impact

- `frontend/src/shared/ui/ConfirmInline.css` (and possibly `ConfirmInline.tsx` if a wrapper is needed).
- Possibly a caller stylesheet whose override fights the new layout (`RemovedPanelStackItem.css` styles the row's
  buttons).
- New e2e spec under `e2e/`; `e2e/hel2010-source-warning-spacing.spec.ts` must keep passing.
- No backend, API, schema or migration change.

## Non-goals

- Changing any button label wording.
- Adding touch hit expanders to the confirm buttons on callers that lack them (separate concern).
- HEL-2050 and HEL-2051 layout issues.
