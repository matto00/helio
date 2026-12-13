## Why

When a dashboard's panel list fails to load, its error banner (an error wash at 10-14% with error-coloured text and a
Retry button) paints straight over the dashboard background. On HEL-2029 gradient backgrounds the text measured 2.12:1
and 3.22:1, under the 4.5:1 floor. HEL-2083 fixed the same banner for image backgrounds only, with an opaque plate.

## What Changes

- The panel-list error banner lays its error wash over a plain opaque `--app-bg` plate (no texture tile) on every
  dashboard with a canvas: gradient and texture (the ticket's scope), window colour and image. The image rule is
  widened, not duplicated; the image look is unchanged (its fill layer is already `none`). A grid-colour-only
  dashboard has no canvas and is a measured follow-up candidate.
- The default background (no `data-dashboard-canvas`) keeps today's banner exactly.
- DESIGN.md's dashboard-background carve-out names the banner plate on every custom background.
- A Playwright spec measures the banner's text contrast from rendered pixels on every gradient preset and both
  textures, both themes, 1280 and 390 px; it is red on current code first.

## Capabilities

### New Capabilities

_None._

### Modified Capabilities

- `dashboard-backgrounds`: adds a requirement that the panel-list error banner meets 4.5:1 on every custom background.

## Non-goals

- The cross-filter indicator, empty state, phone refresh line and chip row on gradients: measured as evidence only; any
  failure is listed as a follow-up candidate, not fixed here.
- The share view (it has no panel-list error banner).
- Any change to the scrim, the gradient presets or the readability resolver.

## Impact

- `frontend/src/app/App.dashboardCanvas.css` (one selector widened, comment updated).
- `DESIGN.md` (carve-out wording).
- New e2e spec `e2e/hel2103-gradient-error-banner.spec.ts` (reusing `e2e/support/hel2029-backgrounds.ts`).
- No backend, schema or API change.
