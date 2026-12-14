## Why

Text that sits straight on a dashboard's own background, outside the panels, uses theme text tokens that only pass over
the plain theme base. HEL-2083 gave these surfaces an opaque `--app-bg` plate on IMAGE backgrounds only, and HEL-2103
widened the panel-list error banner's plate to every custom background. On a strong gradient the rest still fail 4.5:1:
the phone refresh line (1.02 / 1.00), the phone chip row (4.36 / 1.08), the empty state (3.43 light), the cross-filter
indicator text (3.43 light) and its Clear button (1.31 / 4.78). A dashboard with only a grid colour has no
`data-dashboard-canvas`, so its error banner (2.37 / 2.26) gets no plate at all. (Figures from HEL-2103's evidence probe,
on the authored black-to-white gradient; re-measured live by this change.)

## What Changes

- The four image-only plates (empty state, phone refresh line, phone chip row, cross-filter indicator) apply on every
  custom background (window colour, gradient, texture, image), exactly as HEL-2103 did for the banner: the plate is a
  plain opaque `--app-bg` (the cross-filter indicator keeps its accent wash over it) with no canvas layer beneath, so
  the painted pixel is independent of the background. One widened rule set, not a per-kind copy.
- A dashboard with only a grid colour: the panel-list text surfaces (error banner, cross-filter indicator, empty state)
  get the same plate when `.panel-list` carries a grid colour override.
- The default background (no window colour, no grid colour, no canvas) is unchanged.
- DESIGN.md's dashboard-background carve-out names these plates on every custom background.
- `TINT_ALLOWANCE` moves to `e2e/support/hel2029-backgrounds.ts`; the HEL-2083 and HEL-2103 specs import it from there.
- A Playwright spec measures every listed surface's text contrast from rendered pixels on the strongest gradient
  presets plus the authored black-to-white worst case, both themes; it is committed red on current code first and a
  mutation proves it can fail.

## Capabilities

### New Capabilities

_None._

### Modified Capabilities

- `dashboard-backgrounds`: adds a requirement that the text surfaces outside panels meet 4.5:1 on every custom
  background, and that a grid-colour-only dashboard's panel-list text surfaces are plated.

## Non-goals

- The scrim, the readability resolver, the gradient presets, panel content.
- The share view beyond what the shared selector already reaches (its empty state carries the same class and host
  attribute; not separately asserted).
- Any new colour token.

## Impact

- `frontend/src/app/App.dashboardCanvas.css` (selectors widened, grid-colour-only rule added, comments updated).
- `DESIGN.md` (carve-out wording).
- `e2e/support/hel2029-backgrounds.ts`, `e2e/support/hel2103-banner.ts`, `e2e/hel2083-image-tinted-rows.spec.ts`,
  `e2e/hel2103-gradient-error-banner.spec.ts` (`TINT_ALLOWANCE` move).
- New e2e specs `e2e/hel2120-text-contrast-desktop.spec.ts`, `e2e/hel2120-text-contrast-crossfilter.spec.ts`,
  `e2e/hel2120-text-contrast-phone-light.spec.ts` and `e2e/hel2120-text-contrast-phone-dark.spec.ts`, and support modules
  `e2e/support/hel2120-text-contrast.ts` and `e2e/support/hel2120-phone.ts`.
- No backend, schema or API change.
