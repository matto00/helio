## Context

`StatusMessage` (`frontend/src/shared/chrome/StatusMessage.css`) paints its error variant as
`background: var(--app-error-surface)` (a translucent error wash) with `color: var(--app-error)`. Inside `.panel-list`
it sits directly on the dashboard canvas. Over the plain theme base this passes. Over an HEL-2029 gradient the wash is
translucent, so the gradient shows through and the text drops to 2.12:1 / 3.22:1 (ticket figures; to be re-measured).

HEL-2083 fixed the same banner for image canvases only (`App.dashboardCanvas.css`):

```css
[data-dashboard-canvas="image"] .panel-list > .status-message--error {
  background:
    linear-gradient(var(--app-error-surface), var(--app-error-surface)),
    var(--canvas-fill-layer, none) 0 0 / var(--canvas-fill-size, auto),
    var(--app-bg);
}
```

`data-dashboard-canvas` is set by `useDashboardCanvasStyle.ts` to `color | gradient | texture | image` and is ABSENT
for the default background. The HEL-2029 readability resolver (scrim, adapted `--dashboard-*` colours) rebinds text
only inside cards; the banner keeps theme `--app-error` text.

## Goals / Non-Goals

Goals: the banner's text meets 4.5:1 on every gradient and texture background, both themes, 1280 and 390 px, measured
from rendered pixels; image plate unchanged; default background unchanged.

Non-goals: the cross-filter indicator, empty state, refresh line and chip row on gradients (measured as evidence; any
failure is a follow-up candidate); the share view; the scrim/resolver.

## Decisions

### D1. Widen the plate rule to every custom canvas, and drop the fill layer from it

Change the selector from `[data-dashboard-canvas="image"] .panel-list > .status-message--error` to
`[data-dashboard-canvas] .panel-list > .status-message--error`, and change its body to the wash over plain `--app-bg`
only:

```css
[data-dashboard-canvas] .panel-list > .status-message--error {
  background:
    linear-gradient(var(--app-error-surface), var(--app-error-surface)),
    var(--app-bg);
}
```

- What `--canvas-fill-layer` is on each canvas (skeptic design round 1, verified): `App.canvas.css` clears it to
  `none` on every `[data-dashboard-canvas]` host, and `App.dashboardCanvas.css` sets it back to
  `var(--dashboard-texture-tile)` on a texture canvas only. So in today's image rule the fill layer is always `none`
  (dropping it is a no-op for images), and on a texture canvas today's banner already paints wash over the texture
  tile over `--app-bg`. The light-theme plain plate has thin margin (error text 4.86:1); the darker texture pixels
  model at 3.76:1 to 4.58:1. Keeping the tile would therefore leave texture unfixed and unprovable; dropping it makes
  every custom canvas paint exactly wash over `--app-bg`.
- With the tile dropped, the plate is opaque `--app-bg` plus the wash on every custom canvas, so the banner's painted
  pixel is independent of the canvas beneath: error text and icon 5.92:1 dark / 4.86:1 light, Retry label 13.95:1 /
  12.87:1 (skeptic-computed from the theme tokens; re-measured live). That is a proof by construction for arbitrary
  user gradient stops, flat window colours, both textures and images, which a sampled preset sweep alone is not.
- `color` is included deliberately: a flat window colour has the same failure class (a translucent wash over an
  arbitrary colour; a skeptic sweep found error text near 1.0:1), and a gradient/texture-only selector would leave it.
  It costs nothing on the default background (attribute absent) and gives one rule instead of three. The executor
  measures a dark and a saturated window colour on current code and records the figures.
- Not covered: a dashboard with ONLY a grid colour (window `background` transparent) resolves to `kind: "default"`
  (`resolveDashboardCanvas`), so it carries no `data-dashboard-canvas`, and its banner sits over the `.panel-list` grid
  override (skeptic sweep: down to about 1.0:1). It is out of the ticket's scope ("the default background is
  unchanged" keys on the same attribute); the executor measures one such case and records it in `measurements.md` as
  a follow-up candidate.
- Rejected: a translucent backing (HEL-2083 measured a translucent scrim at 3.77:1, insufficient); adapting the banner
  text colour per canvas (`--dashboard-tone-error` exists, but the error wash beneath would still vary with the canvas
  and the Retry button's own colours would need the same treatment); a new surface token (DESIGN.md §2's carve-out
  already names this exact plate; no new token is warranted).
- The `.panel-list >` child scope stays: the sidebar lists also render `StatusMessage` outside the canvas.

### D2. Proof: a rendered-pixel Playwright spec, red first

New spec `e2e/hel2103-gradient-error-banner.spec.ts`, modelled on `e2e/hel2083-image-tinted-rows.spec.ts` (reuse its
helpers from `e2e/support/hel2029-backgrounds.ts`; if the shared pieces need extracting, extract into `e2e/support/`
rather than copying). The panel-list load is forced to fail with a Playwright `page.route` returning 500 for
`GET /api/dashboards/:id/panels`, never by breaking the backend.

- Matrix: every entry of `DASHBOARD_GRADIENT_PRESETS` (`frontend/src/theme/theme.ts`, imported directly by the spec,
  not a hand list) plus an authored worst gradient (black-to-white stops), both textures (`grain`, `paper`), one dark
  and one saturated window colour, both themes, 1280 and 390 px. Keep the spec fast (new specs default to the median
  shard weight): batch several backgrounds per test by PATCHing the appearance and reloading, at most about 6 reloads
  per user per test, and give each test its own user (the 120 req/60 s budget; count requests in the red run and
  record the figure).
- Sampling region (skeptic design round 2): the banner's TOP padding band, directly above the text, ink-free and
  clear of the border and the rounded corners: y from (top + border + 2) to (top + border + 10), x from
  (left + radius + 2) to (right − radius − 2), with border and radius read from the banner's computed style. That is
  8 rows by about (width − 24) px, several thousand pixels at both 1280 and 390 px; the spec asserts the region holds
  at least 1,000 pixels. The left-padding column is too narrow (about 15 px between border and icon) for a 24x24 patch
  and is not used. Take the MINIMUM-luminance pixel (and, for the record, the 5th percentile) of that region, never a
  small mean that averages texture noise away. The red run checks the region is ink-free: on the default cell its
  min and max differ by at most 3 per channel. Assert every text colour
  the banner paints (message text, icon via `color`, the Retry button label) meets `CONTRACT_RATIO` (4.5) against both
  the minimum- and maximum-luminance pixels of that patch; also assert the mean pixel is the theme base plus the error
  tint (within the HEL-2083 `TINT_ALLOWANCE`). After the fix the patch is uniform, so min = max.
- Red: the worst-gradient cell fails on current code (commit the red run output as `.txt` before the CSS change).
  Texture and colour cells are recorded as they come out on current code (red or green); the red-first AC is the
  worst-gradient cell.
- Image keeps its plate: the existing `hel2083-image-tinted-rows.spec.ts` error-row cases stay green unchanged.
- Default unchanged: a default-background cell asserts concrete values written into the spec: computed
  `background-image` is `none`, computed `background-color` equals `--app-error-surface` RESOLVED through a probe
  element's computed `background-color` (the custom property's own computed value is the unresolved `color-mix()`
  text, so never string-compare it), and the
  mean patch pixel is within `TINT_ALLOWANCE` of `THEME_BASE[theme]`. The red run confirms these hold on current code.
- Mutation: reverting the selector to image-only turns the gradient cells red; restoring the fill layer turns any
  failing texture cell red (if the texture cells passed on current code, record that the second mutation is
  inapplicable); record both.

### D3. DESIGN.md

Update the §2 carve-out sentence that limits the panel-list error plate to image canvases: the error banner plate
applies on every custom background; the other image-only plates are unchanged.

## Risks / Trade-offs

- A flat-colour or soft-gradient dashboard now shows the banner on a theme-coloured plate rather than over the canvas.
  This is the HEL-2083 look on images already, and the banner is a transient error state.
- Texture backgrounds: the banner no longer shows the texture tile under its wash (D1). Accepted: the banner reads as
  a surface, and the tile is what costs the light theme its margin.
- Thin margin: light-theme error text on the plate is 4.86:1. The new spec guards it against a later change to
  `--app-error-surface`.

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` file or script the pre-commit hook invokes is touched.
