# Mutations (HEL-2029, C12): each guard turned red by removing what it guards, then green on restore

Run against the live dev server (light theme, gradient `#9ca3af -> #a1a1aa`, not strong), by editing one thing, running
the spec, restoring it and re-running. Measured values are from `e2e/hel2029-backgrounds-wiring.spec.ts`
(`HEL2029-WIRING` lines); the unmutated run measures the table header text at 5.64:1 and the `success` reference-line
label (`#115333`) at 5.30:1 at both widths.

| #   | Mutation (what was removed)                                                                                                            | Spec                                | Result when mutated                                                                                 | Restored |
| --- | -------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------- | --------------------------------------------------------------------------------------------------- | -------- |
| M1  | Desktop branch of the carrier rule in `App.dashboardCanvas.css` (`.panel-grid` selector broken)                                        | wiring                              | 1280 px RED (meta 4.45:1, tone `#166d43` at 3.70:1); 390 px stays green (its own branch)            | green    |
| M2  | Phone-stack branch of the carrier rule (`.mobile-panel-stack` selector broken)                                                         | wiring                              | 390 px RED (meta 4.46:1, tone `#166d43` at 3.71:1); 1280 px stays green                             | green    |
| M3  | Chart host argument: `resolveChartTheme(host)` -> `resolveChartTheme()` in `useChartOption.ts`                                         | wiring                              | both widths RED (tone `#166d43`, 3.70:1 and 3.71:1); table meta text stays 5.64:1                   | green    |
| M4  | Chart tone read: `--panel-tone-<tone>` read replaced by a nonexistent token (falls back to the root `--app-*`) in `chartAppearance.ts` | wiring                              | both widths RED (3.70:1 / 3.71:1)                                                                   | green    |
| M5  | Phone-stack branch of the SCRIM rule (`[data-dashboard-scrim] .mobile-panel-stack ...`)                                                | render, `flat-twilight light 390px` | RED (`Expected: not "none"`, the card has no scrim layer); `flat-twilight light 1280px` stays green | green    |

Unit level: `chartAppearance.host.test.ts` (host argument, fallback to `--app-*`, no host reads the root) and
`dashboardCanvas.test.ts` (extreme-pixel texture samples, strong rule, adapted colours reach 4.5:1 at every sample) were
red in the first commit (they did not compile before the feature existed) and are green now.

## D5 measurement finding and fallback (task 5.2)

The pinned-cell and scrolled-content measurements (`e2e/hel2029-backgrounds-pinned.spec.ts`) were RED on the original D5
implementation (`--canvas-pinned-bg: transparent`, `--canvas-pinned-backdrop: blur(24px)`, a translucent header tint):

| Case                                                                          | Result on the blur implementation                                                                                                                                                                                                                                              |
| ----------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| soft and strong gradient, both themes, 1280 and 390 px (8 of 12 leak tests)   | RED: rows scrolled under the sticky header changed the header pixels by 90-98 levels, and the notes scrolled under the pinned column by 196-216 levels, against a legible-text spread of about 200 (screenshots `scrolled-*.png` show `the quick br...` crisp under `day-000`) |
| scrimmed flat (opaque pinned fill), both themes                               | green (header 0-22, pinned 28-29)                                                                                                                                                                                                                                              |
| pinned body cell with nothing under it, within 3 levels of the cell beside it | green on every case (max delta 0.71)                                                                                                                                                                                                                                           |

Probes (all on the soft gradient, light, 1280 px): `backdrop-filter` removed from the cell: unchanged (214); the cell's
`overflow` visible: unchanged; a `::before` layer carrying the blur: unchanged; the scroll-fade `mask-image` of
`.panel-content--table` removed: 159 (still legible); a plain `div` with `blur(24px)` laid over the same box: changed by
105 (the blur itself works in this browser); a `position: sticky` `div` inside the scroller: changed by 30 with the mask,
194 without it. Conclusion: a `backdrop-filter` on a table cell inside the masked table scroller does not blur what scrolls
beneath it. Removing the mask does not fix the cells, and the fade is a shipped affordance.

The design's stated fallback was applied (design.md D5): the gradient pinned fill is the opaque MEAN of the gradient as
painted (`--dashboard-pinned-fill`, the scrim included), the `--canvas-pinned-backdrop` token was removed, and the header and filter row
are an opaque `--app-surface-soft` 55% tint over the same mean. Recorded band: a pinned cell differs from the local gradient
colour by at most half the gradient's own range (the e2e computes the tolerance from the stops; the soft light gradient's
band is 8.25 levels, so tolerance 6; the dark soft gradient's is 12.65, so 8). After the fallback: all 28 pinned/leak/user-colour/edit-mode tests green (header leak 0-24,
pinned leak 28-30 against a spread of 190-209, i.e. the pinned cell's own text), header contrast unchanged at 5.09-7.38:1.
The adapted text colours are unaffected: the opaque header is a convex combination of the sampled header composites, and the
contrast of a fixed ink is monotonic in the background luminance, so the worst case is still at a sampled vertex.

## M6: the share-token caller of `DashboardBackgroundSeamSpec` (evaluation-1 suggestion)

The spec no longer grants public access before the share-token call (the "public" caller grants it as its own step), and a new
test pins that an invalid token on a non-public dashboard is the single 404. Mutation: the share-token caller sent
`?token=bogus` instead of its minted token. Result: RED, all four appearances (`share-token 404 Not Found was not equal to 200
OK`); restored, 14 of 14 green (this spec plus `ApiRoutesDashboardCanvasSpec`).

## M7: remove the table scroll-fade mask, re-measure the blur (cycle 4, owner ruling 2026-12-11)

Red first: `PanelContent.tableFade.css.test.ts` failed (1 of 2) with the mask rule in place and passed once
`.panel-content--table` set `mask-image: none; animation: none`. With the mask gone, the original blur was restored
(transparent `--canvas-pinned-bg`, `--canvas-pinned-backdrop: blur(24px)`, translucent header tint, the three
`backdrop-filter` declarations) and `hel2029-backgrounds-pinned.spec.ts` run: 8 of 28 RED, all gradient scrolled cases.
Header leak 49-61, pinned leak 145-159 against a threshold of about 50 (25% of a 193-209 spread); scrimmed flat green
(0-22, 28-29). Reverting to the opaque mean fill and tint restored 28 of 28. See design.md D5, "Owner ruling".

## M8: paper texture tile seam (final gate round 1, CR 1)

Red first, `e2e/hel2029-backgrounds-seam.spec.ts` (adjacent-column luminance difference at each tile boundary of the empty
canvas, against the median column difference): paper light boundary 1.21 vs median 0.37 (3.2x), paper dark 3.12 vs 0.38
(8.1x); grain 1.14/1.2 and 1.60/1.56, no seam. The skeptic's hypothesis, a non-integer `baseFrequency` (0.035 x 240 = 8.4),
was tried first and was WRONG: with `0.0125 0.5` (whole periods across 240 px) the boundary stayed 1.17 vs 0.24 (light) and
1.38 vs 0.10 (dark). Probe-confirmed cause: the `<filter>` used the default filter region (x/y -10%, 120% wide), so the
turbulence stitched at 288 px and the 240 px tile cropped it. Fix: `x='0' y='0' width='100%' height='100%'` on the paper
filter (and whole-period frequencies kept). Green: boundary 0.16 vs median 0.24 (light), 0.17 vs 0.10 (dark; passes on the
0.4-level floor, since a faint tile's median is a fraction of a level). Paper's dark opacity: the dark theme now paints paper
at 0.07 (grain's dark value), light stays 0.12; `TEXTURE_MAX_OPACITY.paper` stays 0.12, the modelled maximum, so every
contrast floor is measured at the worse (light) value. `App.dashboardTexture.css.test.ts` pins the filter region, the light
maxima and paper-dark <= grain-dark.

## M9: the 390 px wiring carrier assertion (final gate round 1, note)

The header's pixel ratio was red by only 0.007 at 390 px with the phone carrier branch broken (`.mobile-panel-stack` renamed
to `.mobile-panel-stackX`; the 55% header tint lightens the patch). A filter-toolbar sample was tried and rejected (it is a
filled button, 5.43:1 under the mutation, and the phone card has no caption). The wiring spec now also asserts that the header's
computed `color` equals the host's `--dashboard-text-muted`. Mutated: that assertion alone is RED at 390 (`the header's muted
colour is the adapted carrier value`), 1280 green; restored: 2 of 2 green.

## M10: the kind picker's selected segment on the popover (final gate round 2)

DESIGN.md section 3 (HEL-866): on `--app-surface-strong` (modal/popover interiors) a selected state is `--app-surface-soft`.
The shared SegmentedRadioGroup paints its sliding indicator `--app-surface-raised`. Red first,
`e2e/hel2029-backgrounds-editor-indicator.spec.ts` (computed colours of the indicator and of the first opaque ancestor behind
it, 1280 px): light indicator `#ffffff` on popover `#ffffff` = 1.00:1; dark `rgb(35,32,25)` on `rgb(38,35,32)` = 1.04:1 (darker
than the popover), both RED against the 1.1 floor. Fix scoped to this use, `.dashboard-appearance-editor__kinds
.ui-segmented__indicator { background: var(--app-surface-soft) }`: light 1.18:1, dark 1.17:1, both GREEN. The shared control
and every other use of it are unchanged. (The state-surface-contrast-guard specs cover existing routes; this popover is
guarded by the hel2029 spec instead.)
