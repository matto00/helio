## Context

`frontend/src/app/App.dashboardCanvas.css` (HEL-2029/2083/2103) holds every rule for a dashboard's own background.
`useDashboardCanvasStyle.ts` sets `data-dashboard-canvas="color|gradient|texture|image"` on the host (`.app-shell`, the
share view's `.public-dashboard-canvas`); the attribute is ABSENT for the default background, and also for a dashboard
with ONLY a grid colour (`resolveDashboardCanvas` resolves that to `kind: "default"`), whose colour is written inline as
`--dashboard-grid-background-override` on `.panel-list` (`gridStyle`), painted by `PanelList.css`.

Today, on IMAGE canvases only (HEL-2083), these rules plate text that sits on the canvas outside panels:

```css
[data-dashboard-canvas="image"] .ui-empty-state:not(.panel-grid-card .ui-empty-state),
[data-dashboard-canvas="image"] .dashboard-refresh-line,
[data-dashboard-canvas="image"] .dashboard-chip-row {
  background: var(--app-bg);
  background-image: var(--canvas-fill-layer, none);
  border-radius: var(--app-radius-sm);
  padding: var(--space-3);
}
[data-dashboard-canvas="image"] .dashboard-refresh-line { padding: 0 var(--space-3); }
[data-dashboard-canvas="image"] .cross-filter-indicator {
  background: linear-gradient(var(--app-accent-dim), var(--app-accent-dim)),
    var(--canvas-fill-layer, none) 0 0 / var(--canvas-fill-size, auto), var(--app-bg);
}
```

HEL-2103 widened the error banner's plate to `[data-dashboard-canvas] .panel-list > .status-message--error` with the
wash over plain `--app-bg` (no fill layer), giving a canvas-independent pixel (proof by construction), and left the
grid-colour-only banner as a follow-up (this ticket). Its evidence probe measured the other surfaces on the authored
black-to-white gradient (`openspec/changes/archive/2026-12-13-gradient-error-banner-plate/measurements.md`).

## Goals / Non-Goals

Goals: every listed surface meets 4.5:1 on the strongest gradient presets and the worst authored gradient, both themes,
measured from rendered pixels before and after; the grid-colour-only banner passes; the default background is
unchanged; one approach, matching HEL-2103.

Non-goals: the scrim/resolver, panel content, new tokens, a separately asserted share view.

## Decisions

### D1. Widen the four image-only plates to every custom canvas, and drop the fill layer

Change `[data-dashboard-canvas="image"]` to `[data-dashboard-canvas]` on the empty-state, refresh-line, chip-row and
cross-filter-indicator rules (including the refresh line's sideways-only padding override), and drop
`--canvas-fill-layer` from both bodies:

```css
[data-dashboard-canvas] .ui-empty-state:not(.panel-grid-card .ui-empty-state),
[data-dashboard-canvas] .dashboard-refresh-line,
[data-dashboard-canvas] .dashboard-chip-row {
  background: var(--app-bg);
  border-radius: var(--app-radius-sm);
  padding: var(--space-3);
}
[data-dashboard-canvas] .cross-filter-indicator {
  background: linear-gradient(var(--app-accent-dim), var(--app-accent-dim)), var(--app-bg);
}
```

- Why every kind, not gradient only: the same reason HEL-2103 gave. A flat window colour and a texture are the same
  failure class (theme text over an arbitrary or darkened colour), a single selector is one rule instead of three, and
  the painted pixel becomes independent of the background, which proves arbitrary user gradient stops and colours, not
  just the sampled presets. The app-shell image look is unchanged: `App.canvas.css:93-97` clears `--canvas-fill-layer`
  on `:root[data-canvas] .app-shell[data-dashboard-canvas]` (only texture sets it back), so dropping it is a no-op in
  the app shell. On the share host that clear does not apply (skeptic design round 1): a signed-in viewer's own
  dots/grain fill layer sits under the image plate today, so dropping it there is an improvement, not a no-op.
- Why drop the fill layer: on texture it puts the tile under the text, the thin-margin case HEL-2103 measured (light
  banner 4.48 on grain at 390). The plate reads as a surface, as the banner's does.
- The executor records each surface on a dark and a saturated window colour and on both textures on current code, so
  the widening is justified by numbers, not only by construction.
- Rejected: plating only strong backgrounds (`[data-dashboard-scrim]`). The resolver's strength guard checks BODY text,
  while these surfaces use muted text (and the chips' borders), which can fail where body text passes, so a scrim gate
  is not a construction proof.
- Rejected: adapting each surface's text colour per canvas (the `--dashboard-*` adapted tokens are rebound only inside
  cards; reusing them outside would need per-surface rebinding plus the chip borders and the accent wash, and leaves a
  variable background beneath); a translucent scrim (HEL-2083 measured 3.77:1, insufficient); a new token (DESIGN.md
  §2's carve-out already names these plates).

### D2. Grid-colour-only dashboard: plate the panel-list text surfaces when `.panel-list` carries a grid colour

Selector: `.panel-list[style*="--dashboard-grid-background-override"]` (attribute-substring on the inline style, the
same idiom this file already uses for `--panel-surface-override`; no hook or TSX change). All five surfaces are
descendants of `.panel-list` (skeptic round 1, `PanelList.tsx:199-323`: refresh line and chip row at :200-205, the
banner `StatusMessage` a direct child at :220, `CrossFilterIndicator` :261, `PanelListEmptyStates` :323). The rule set,
written as ONE selector list per body so each body and override carries both selectors:

```css
[data-dashboard-canvas] .ui-empty-state:not(.panel-grid-card .ui-empty-state),
[data-dashboard-canvas] .dashboard-refresh-line,
[data-dashboard-canvas] .dashboard-chip-row,
.panel-list[style*="--dashboard-grid-background-override"] .ui-empty-state:not(.panel-grid-card .ui-empty-state),
.panel-list[style*="--dashboard-grid-background-override"] .dashboard-refresh-line,
.panel-list[style*="--dashboard-grid-background-override"] .dashboard-chip-row { /* D1 plate body */ }

/* AFTER the plate body, both selectors: the slot keeps its fixed height. */
[data-dashboard-canvas] .dashboard-refresh-line,
.panel-list[style*="--dashboard-grid-background-override"] .dashboard-refresh-line { padding: 0 var(--space-3); }

[data-dashboard-canvas] .cross-filter-indicator,
.panel-list[style*="--dashboard-grid-background-override"] .cross-filter-indicator { /* D1 accent-wash body */ }

[data-dashboard-canvas] .panel-list > .status-message--error,
.panel-list[style*="--dashboard-grid-background-override"] > .status-message--error { /* HEL-2103 banner body */ }
```

- Specificity (skeptic round 1, CR2): the grid selector is (0,3,0) against the canvas selector's (0,2,0). Because the
  sideways-only refresh-line override is a separate rule listing BOTH selectors and comes AFTER the plate body, the
  override's grid branch (0,3,0) beats the plate body's grid branch (0,3,0) by source order and its canvas branch beats
  the canvas body by source order; on a colour + grid dashboard both match and the later (0,3,0) override wins. The
  refresh line therefore never gets vertical padding, and the cards never move. The spec asserts the refresh line's
  rendered height equals the default cell's on the grid-only and colour + grid cells.
- With a canvas present the grid override is never written (`gridOverride` is set only in the else branch of
  `resolveDashboardCanvas`, `dashboardCanvas.ts:241-249`; an image paint returns early), so the grid branch fires only
  for the grid-colour-only case and a colour-kind dashboard with a grid colour, where both branches paint the same
  declarations.
- The share view's grid wrapper is `.public-dashboard-viewer--grid`, not `.panel-list`, so a grid-colour-only share
  view is not covered (consistent with the non-goal); measured as a follow-up candidate if it fails.
- Specificity: `.panel-list[style*=...] > .status-message--error` must outrank `StatusMessage.css`'s
  `.status-message--error` background; the executor verifies the computed style in the running app, not by reading
  CSS.
- Rejected: a new `data-dashboard-grid` attribute from the hook (a TSX + type change for no extra power); resolving
  grid-only as a canvas kind (would change the scrim/adapted behaviour of that case).

### D3. DESIGN.md

Update the §2 carve-out sentences ("on image canvases only" for the empty state / refresh line / chip row, and "on image
canvases" for the cross-filter indicator) to "on every custom background (window colour, gradient, texture or image)
and inside a panel list with a grid colour", keeping "no canvas layer between the wash and the plate".

### D4. `TINT_ALLOWANCE`

Move the export from `e2e/support/hel2103-banner.ts` to `e2e/support/hel2029-backgrounds.ts` (same value, 45, same
doc comment); update `hel2103-banner.ts`, `e2e/hel2083-image-tinted-rows.spec.ts` and
`e2e/hel2103-gradient-error-banner.spec.ts` to import it from there. No re-export left behind (one definition).

### D5. Proof: a rendered-pixel Playwright spec, red first

Four spec files (split by viewport, then by cost and theme after the first cycle measured 148 s and 120 s for the two
original files; tests within a file run serially) so each stays near or under ~100 s (the median shard weight is 52 s in
`e2e/shard-weights.tsv`; the nearest prior art, `hel2083-image-tinted-rows.spec.ts`, is 184 s), plus two support modules.
Each file under ~400 lines:

- `e2e/support/hel2120-text-contrast.ts`: the cell list, region builders and the region-stats/contrast assertion
  (reusing `hel2029-backgrounds.ts` — `seedBoard`, `loginFor`, `openBoard`, `contrast`, `parseCssColor`, `MAX_DELTA` —
  and `hel2103-banner.ts`'s preset parser, `patchStats`/`bannerBand`, `textColors`; extract shared pieces into
  `e2e/support/` rather than copying).
- `e2e/support/hel2120-phone.ts`: the phone tests, registered per theme by a one-line spec file.
- `e2e/hel2120-text-contrast-desktop.spec.ts` (1280 px): empty state and the grid-colour-only banner.
- `e2e/hel2120-text-contrast-crossfilter.spec.ts` (1280 px): the cross-filter indicator (text, value, Clear), alone
  because its real interaction costs about 30 s per test; the pie click and dialog wait are retried (bounded) with
  `expect(...).toPass()`.
- `e2e/hel2120-text-contrast-phone-light.spec.ts` and `e2e/hel2120-text-contrast-phone-dark.spec.ts` (390 px): refresh
  line and chip row, one theme each.

**Cells.** Re-measure on current code every `DASHBOARD_GRADIENT_PRESETS` entry (parsed from `theme.ts` as
`hel2103-banner.ts` does) and the authored black-to-white gradient for every surface, both themes (task 1.3, recorded in
`measurements.md`; this measurement is the root-cause probe for this bug). The committed specs then assert, per theme:
`default`, black-to-white, the TWO presets with the lowest current-code figure across the surfaces (named in the spec
with a comment pointing at `measurements.md`), texture `grain`, the saturated window colour `#ff2d6f`, the
grid-colour-only cell (`gridBackground #ff2d6f`) and a colour + grid cell (`background #111827`, `gridBackground
#ff2d6f`). The grid cells apply to every surface inside `.panel-list` that the spec asserts (empty state, banner, refresh
line, chip row), so deleting any one grid branch turns a cell red; the cross-filter's grid branch is covered by the
same selector list and by mutation 3, and is not separately asserted (its interaction cost).

**Cell partition (skeptic round 2, CR2).** A pipeline-fed load costs about 12-13 `/api` requests, so one user cannot
take 8 reloads inside 60 s. Cells are PARTITIONED across users, never repeated: for each surface-test and theme,
test A takes `default`, black-to-white and the two strongest presets; test B takes `grain`, `#ff2d6f`, grid-only and
colour + grid. At most 4 loads (plus setup) per user. The HEL-2093 test-only rate-limit reset hook is NOT used.

**Boards and setup (CR1).**
- Empty state: an empty dashboard (no panels), desktop.
- Cross-filter: the pie board and the real interaction from `hel2083-image-tinted-rows.spec.ts` (`clickPieChart`,
  Inspect, "Filter by day = ..."). The filter lives in the panels slice and does not survive a reload, so it is
  re-activated after each reload; to bound cost the cross-filter test asserts only `default`, black-to-white and the two
  strongest presets per theme (4 cells).
- Banner: the panel list forced to fail with `page.route` returning 500 for `GET /api/dashboards/:id/panels` (HEL-2103's
  harness), on the grid-colour-only and colour + grid cells plus `default`.
- Phone: a pipeline-fed `seedBoard` board (as `hel2083-image-plates.spec.ts:96-146` does) plus a SECOND dashboard owned by
  the same user, so the chip row has one inactive chip (CR3). The test waits for the refresh line's fact text (a
  non-empty `.dashboard-refresh-line__text`, no `data-reserved`), never the reserved empty slot.
- Each test its own user; backgrounds batched by PATCHing the appearance and reloading. Budget: HEL-2103 peaked at 51
  `/api` requests per user per 60 s with one reload per cell; `seedBoard` and the pie-board setup add to that. Target
  at most 90 per user per 60 s (the HEL-1774 shell budget), record the measured count per test in `measurements.md`,
  and split a test if it exceeds it; a 429 is a finding.
- Size: desktop = 2 themes x (empty state A + B, cross-filter A (4 cells; no B), banner (default, grid-only, colour +
  grid)) = 8 tests; phone (refresh line and chip row measured on the same load) = 2 themes x (A + B) = 4 tests. Measured
  alone with `--workers=2` (tests in a file run serially): desktop 66 s (6 tests), cross-filter 59 s (2), phone light 33 s
  (2), phone dark 33 s (2); each file's runtime and per-test request count is recorded in `measurements.md`. A file over
  about 100 s is split (the first cycle's two files were 148 s and 120 s).
- Dashboard names: the phone user's two dashboards get one-letter names (patched after `seedBoard` if its label scheme
  forces a longer name), so the chip-row region clears its pixel minimum.

**Regions (CR3)**, all read from a page screenshot clip, each asserting its pixel count first:
- Empty state (`.ui-empty-state--main` outside panel cards): a full-height LEFT side strip, x from left + radius + 2 to
  left + radius + 12, y from top + radius to bottom − radius (skeptic round 2: a top band sits 100-150 px above the text
  and on a vertical gradient measures a different colour from what is behind the title). The strip spans the title's
  and body's own vertical range, the content is centred so the strip is ink-free before and after the fix (asserted on
  `default`), and it holds at least 2,500 px (10 columns by about 300 rows in the 320 px minimum box). Text:
  `.ui-empty-state__title` and the body text computed `color`, checked against the strip's min and max.
- Cross-filter indicator: y from top + border + 2 to top + border + 6 (its top padding is `--space-2`), x from
  left + radius + 2 to right − radius − 2; at least 1,000 px. Text: `__text`, `__value` and the Clear button's computed
  `color` (a ghost `IconButton`, transparent background, `--app-text-muted`). The band sits 10-20 px above the text; on
  a vertical gradient the before-fix drift over that distance is a few levels, noted in `measurements.md`.
- Chip row: from the right edge of the last chip + 8 px to the row's right edge − 8 px, the row's vertical middle ± 4 px;
  at least 500 px (two short dashboard names leave most of the 390 px row empty). Inactive chip text (`--app-text`) is
  checked against the region; the active chip's text is checked against its own opaque fill, as `expectPlate` does
  (`hel2083-image-plates.spec.ts:62-75`).
- Refresh line: from the end of the fact text's Range bounding box + 2 px to the refresh button's left edge − 2 px, the
  full slot height inset 2 px; at least 200 px. If the region is smaller (a long fact string), the test fails on the
  pixel-count assertion with the measured size rather than passing on a sliver.
- Banner: HEL-2103's band (`bannerBand`).

**Assertions.** Each text colour meets 4.5:1 against both the minimum- and maximum-luminance pixels of its region. On
every custom-background cell after the fix the region is uniform (max − min ≤ 2 per channel), so a fill layer or a
translucent plate is caught even when the figures pass. The refresh line's rendered height equals the slot's expected height
(`calc(var(--text-xs) * 1.6)` resolved through a probe element in the same page) on every cell, the grid-only and
colour + grid cells included (CR2; a reference inside test B, since `default` is in test A). When ranking presets in
task 1.3, also sample beside the title's Range box for the empty state and note any drift from the strip in
`measurements.md` (non-vertical presets). On `default`: each surface's computed `background-image` is `none`, its
`background-color` transparent (the cross-filter's the resolved `--app-accent-dim`, read through a probe element), the
region is ink-free (max − min ≤ 3 per channel), and the grid-colour-only rule does not fire.

- Red: on current code the black-to-white cells and the grid-colour-only banner fail; commit the red run output as
  `.txt` in the change dir before any CSS change.
- Mutations (recorded in `measurements.md`): (1) revert D1's selectors to `[data-dashboard-canvas="image"]` → gradient
  cells red; (2) restore the fill layer → the texture cell red on the uniformity assertion; (3) remove D2's grid
  selectors → the grid-colour-only cells red; (4) drop the grid selector from the refresh-line padding override → the
  height assertion red. All reverted.
- Existing guards stay green (CR4): `e2e/hel2083-image-plates.spec.ts`, `e2e/hel2083-image-readability.spec.ts`,
  `e2e/hel2083-image-tinted-rows.spec.ts`, `e2e/hel2103-gradient-error-banner.spec.ts`, the `hel2029-backgrounds*` specs.

## Risks / Trade-offs

- Visual change: on every custom background these surfaces now sit on a theme-coloured plate at the control radius,
  including mild pastel gradients and flat colours where they may have passed. This is the image look already, and the
  banner's since HEL-2103. The evaluator compares the running app in both themes (cohesion, not token compliance): the
  chip row's plate spans the bleed row; the refresh line keeps its fixed-height slot (sideways padding only), so cards
  do not move.
- The `[style*=...]` selector depends on the inline property name; a rename of `--dashboard-grid-background-override`
  breaks it silently. The grid-only e2e cell guards it.
- Thin margins: light-theme muted text on `--app-bg` is the theme's own floor; the spec guards it.
- The plate's `padding: var(--space-3)` replaces the main empty state's own `--space-10`/`--space-7` padding on every
  custom background (the image canvas already does this). Kept, for one rule shared with the image look; the
  evaluator records a before/after screenshot of the empty state on a gradient in both themes for the cohesion check.

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` file or script the pre-commit hook invokes is touched.
