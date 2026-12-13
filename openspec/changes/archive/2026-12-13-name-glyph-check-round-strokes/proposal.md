## Why

The HEL-2098 glyph ink guard (`IconThumbnail.inkBands.test.tsx` + `frontend/src/test/svgInkBox.ts`) has two gaps.
Its grid and per-shape stroke-width refusals throw without naming the glyph, so a lucide upgrade that trips one
leaves the reader to hunt for the culprit. And its ink maths (geometry grown by half the stroke) is only correct for
round line caps and joins, which it assumes without checking: a butt/square cap or a miter join would change the
real ink while the guard still passed.

## What Changes

- Every refusal the guard raises while measuring a glyph (grid, per-shape stroke width, and the helper's other
  measurement refusals) carries the glyph's name in its message.
- The guard fails closed, naming the glyph and the attribute, when a glyph's effective `stroke-linecap` or
  `stroke-linejoin` is not `round` on any shape (per-shape attribute overriding the `<svg>` root's; absent on both
  means the SVG initial value, `butt`/`miter`, and fails).
- Mutation tests prove each refusal names the glyph and each non-round cap/join (root, per-shape override, absent)
  fails. Red run committed first.
- No product code changes; test-only helpers stay under ~400 lines each.

## Capabilities

### New Capabilities

### Modified Capabilities

- `home-page`: the "Preview glyph ink classes are re-checked against the installed icon package" requirement gains
  glyph-named refusals and the round cap/join precondition.

## Impact

Test-only: `frontend/src/features/home/ui/IconThumbnail.inkBands.test.tsx`, a new test helper module under
`frontend/src/test/` for the stroke-style precondition (with its unit test), possibly `frontend/src/test/svgInkBox.ts`.
No app code, schema, backend or e2e change.
