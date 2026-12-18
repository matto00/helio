## Why

The landing page's twelve captures, `rects.json` and `og.jpg` were made by HEL-1562's pipeline on 2026-10-13, hours
before HEL-1571 (DESIGN.md v3) merged. They show the old sidebar shell and serif wordmark. The page promises a UI the
app no longer has, and the public release is about to be cut.

## What Changes

- Re-run `scripts/landing-captures/run.mjs` against current `main` and commit its output: twelve captures (six reel
  cases, light and dark; the build section reuses the launch pair), `frontend/src/landing/rects.json` and
  `frontend/public/landing/og.jpg`. No image is edited by hand.
- Fix the pipeline where current `main` breaks it (v3 shell selectors, a changed content width or breakpoint, the
  now-fixed HEL-1588 caption workaround, a deterministic shell state such as the tab strip and context list width).
  If the content area changed, rebuild the shared layout so all six boards still measure identically.
- Make the "hotspots and veils sit on the panels" claim checkable: a check that can fail, which asserts it found four
  panels in every case and theme before comparing them with `rects.json`.

- Product fix (driver ruling): the reel's panel hotspots are covered by the shot image on current `main`, so a click
  never reaches them. `.hot` gets `z-index: 3`, proven by a real hit-tested click that was red before the fix.

## Capabilities

### New Capabilities

### Modified Capabilities
- `marketing-landing-page`: the capture requirement now requires captures of the current app shell, a recorded or
  tested check that the panel rectangles match every capture, and an OG image cut from a current capture.

## Impact

- `scripts/landing-captures/**` (pipeline fixes), `frontend/src/landing/shots/*.jpg`, `frontend/src/landing/rects.json`,
  `frontend/public/landing/og.jpg`, possibly `frontend/src/landing/cases.ts` (per-panel hints, if panel order changes),
  a test for the rectangle check.
- No backend, schema or migration change. One product CSS change: the landing reel's `.hot` z-index (D7b).

## Non-goals

- Changing the landing page's copy, layout or styles beyond what new rectangles require.
- Fixing product bugs the capture run exposes (they are raised as follow-ups unless they block the run or an
  acceptance criterion; the hotspot z-index is the one such fix).
- Replacing the replica fixtures' data or the reel's six cases.
