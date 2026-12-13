## Why

HEL-2080 hard-codes which Home preview glyphs have wide ink (`WIDE_X_GLYPHS`, `WIDE_Y_GLYPHS` in `IconThumbnail.tsx`),
measured once from lucide-react 1.86.0. Nothing re-checks those sets when lucide changes a glyph's shape, and Dependabot
has already moved main to 1.89.0 (#1446), so the sets are unverified today. A drifted glyph either spills past a thin
block again or hides where it fits.

## What Changes

- Measure every glyph the Home preview can draw from the installed lucide-react 1.89.0 and fix any glyph whose class
  changed (expected: none; recorded as evidence either way).
- Add a jest test that renders each drawn glyph from the installed package, computes its ink box (geometry box plus
  half the stroke) per axis, derives its band (narrow within 2..22, wide within 1..23, anything wider unsupported) and
  fails unless the derived classes equal `WIDE_X_GLYPHS`/`WIDE_Y_GLYPHS` and no glyph is unsupported.
- The ink measurement is a small test-only geometry helper with its own unit tests, including mutation cases that move
  ink across each band edge.
- The test runs in the existing `frontend-jest` CI job, which runs on Dependabot pull requests.

## Non-goals

- No change to the thresholds (9.5 px / 11 px), the CSS container queries or which glyph a panel draws.
- No version pin on lucide-react and no change to Dependabot or auto-merge configuration.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `home-page`: adds a requirement that the preview's per-axis glyph ink classes are re-derived from the installed icon
  package on every CI run.

## Impact

- `frontend/src/features/home/ui/IconThumbnail.tsx` (comment; classification only if 1.89.0 moved a glyph).
- New test-only helper and tests under `frontend/src/` (jest only, not shipped in the bundle).
- No backend, schema, API or dependency change.
