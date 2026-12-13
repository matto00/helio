## Why

HEL-2097 turned the Move to picker into a bottom sheet at phone width and added `e2e/hel2097-move-picker-sheet.spec.ts`
and `e2e/hel2097-move-picker-sheet-states.spec.ts`. The 390 px half of `e2e/hel2078-move-picker-pinned.spec.ts` (six
tests: three tables x two themes) now re-checks what the sheet spec already asserts, at the cost of six seeded browser
tests. Separately, the states spec reads Cancel's "at rest" computed colours while its 0.16 s hover-out transition is
still running, so any future assertion on that background would be flaky.

## What Changes

- Remove the 390 px `describe` blocks from `e2e/hel2078-move-picker-pinned.spec.ts` (and its now-dead helpers), after a
  guarantee table (design.md) maps every assertion to where the hel2097 sheet spec already asserts it.
- Move the two guarantees the sheet spec does not yet assert into its existing geometry test: the table is scrolled
  sideways to its end before the picker opens (the HEL-2078 phone-user precondition), and every option and Cancel is at
  least 44 px wide (an explicit floor, not only "full width of the group").
- In the states spec, read Cancel's at-rest (and hovered) colours only after the hover state has changed and the
  element's transitions have finished, via a small shared helper; drop the fixed 400 ms wait.
- Prove the at-rest fix with a temporary mutation that asserts the at-rest background equals the pre-hover background:
  red against today's read, green after the fix (not committed).
- Spec runtime is measured before and after and must not grow.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

None. e2e test tidy only; no product behavior changes (`skip_specs: true`).

## Impact

- `e2e/hel2078-move-picker-pinned.spec.ts`, `e2e/hel2097-move-picker-sheet.spec.ts`,
  `e2e/hel2097-move-picker-sheet-states.spec.ts`, `e2e/support/hel2097MovePicker.ts`.
- No frontend source, backend, schema or migration changes. `e2e/hel2078-deeplink-pipelines-list.spec.ts` (the
  exactly-one pipeline-list request guarantee) and every other hel2078 spec are untouched.
