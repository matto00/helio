# HEL-2103 measurements

All figures are rendered pixels from the running app (lane dev server, headless Chromium), the panel-list load forced to
fail with a Playwright route mock. Spec: `e2e/hel2103-gradient-error-banner.spec.ts` (12 tests, one user each, 51 `/api`
requests per user in the largest test, limit 120, no 429). Sampling region: the banner's top padding band, directly
above the text (8 rows by width minus corners: 7,248 px at 1280, 2,752 px at 390), darkest and lightest pixel by
luminance. Figures are the worst of {text, icon} against both ends. Before = `red-run.txt` (current code); after = the
fixed code.

## Banner text contrast (message text / icon; Retry label always higher), floor 4.5

| Background (light theme, 1280)           | Before | After |
| ---------------------------------------- | ------ | ----- |
| default                                  | 4.83   | 4.83  |
| Dawn / Lagoon / Lilac / Meadow           | 4.54 / 4.60 / **4.49** / 4.67 | 4.82 |
| Dusk                                     | **1.56** | 4.82 |
| Deep sea / Ember glow / Slate            | **1.56 / 1.51 / 1.49** | 4.82 |
| authored black-to-white (worst gradient) | **1.22** | 4.82 |
| texture grain / paper                    | 4.59 / 4.55 (**4.48** grain at 390) | 4.82 |
| window colour dark (#111827)             | **1.34** | 4.82 |
| window colour saturated (#ff2d6f)        | **2.98** | 4.82 |
| image (black)                            | 4.82 | 4.82 |

| Background (dark theme, 1280)            | Before | After |
| ---------------------------------------- | ------ | ----- |
| default                                  | 5.95   | 5.95  |
| Dawn / Lagoon / Lilac / Meadow           | **1.28 / 1.31 / 1.33 / 1.27** | 5.88 |
| Dusk / Deep sea / Ember glow / Slate     | 5.04 / 4.83 / 4.91 / 5.13 | 5.88 |
| authored black-to-white                  | 6.06 (5.21 at 390) | 5.88 |
| texture grain / paper                    | 5.22 / 5.36 | 5.88 |
| window colour dark / saturated           | 4.80 / **1.82** | 5.88 |
| image (black)                            | 5.88 | 5.88 |

390 px figures are within 0.1 of the 1280 figures in every cell (see `red-run.txt`). After the fix every custom-canvas
cell reads exactly the same pixel (band spread 1 of 255, i.e. `min` and `max` differ by one rounding step), the theme
base plus the error wash: light (236,222,216), dark (46,29,25). The default cell is unchanged (light 237,222,216, dark
46,29,26, spread 0, computed `background-image: none`). The Retry label is 12.76:1 light / 13.85:1 dark after.

The ticket's "worst" light-theme gradient figure is 1.22:1 (black to white), lower than the 2.12:1 and 3.22:1 the ticket
quotes for the presets (measured here: 1.49 to 1.56 for the dark presets). The dark theme fails on the four pastel presets
instead (1.27 to 1.33).

## Mutations (design.md D2)

1. Selector reverted to `[data-dashboard-canvas="image"]` (fix otherwise kept), light 1280 "last presets, worst
   gradient, textures" test: RED. The three dark presets, black-to-white read 1.22 to 1.56 again, and the plate/tint
   assertions fail for them. Texture cells stay at 4.59 / 4.55 (text) but fail "uniform plate".
2. Selector widened but the `--canvas-fill-layer` layer restored, light 390 test: RED, on "uniform plate" for both
   textures (the tile shows under the wash); the contrast figures alone (4.59 / 4.51) stayed above 4.5 on that run, so
   it is the uniformity assertion, not the text floor, that catches the tile in the textures.

Both mutations were reverted; the fix is the final state.

## Evidence only (task 1.3), worst gradient (black to white), other text straight on the canvas

Temporary probe (not committed), sampling the darkest/lightest pixel across the top 6 rows of each element. Text contrast:

| Element                              | Light  | Dark   |
| ------------------------------------ | ------ | ------ |
| phone refresh line (390)             | 1.02   | 1.00   |
| phone chip row (390)                 | 4.36   | 1.08   |
| empty state title / text (1280)      | 3.43   | 17.02  |
| cross-filter indicator text / clear  | 3.43 / 1.31 | 10.30 / 4.78 |

These are rough (the strip can include the row's own ink and the indicator's accent wash) and are NOT fixed here: each
is a follow-up candidate (the dark theme is the failure for the refresh line and chip row; the light theme for the
empty state and the indicator's Clear button).

## Grid-colour-only dashboard (follow-up candidate)

A dashboard with only a grid colour (`background` transparent, `gridBackground` #ff2d6f) has no `data-dashboard-canvas`,
so it keeps the default banner over the grid override: banner text 2.37:1 light / 2.26:1 dark, Retry label 6.27 / 5.33.
Out of this ticket's scope ("the default background is unchanged" keys on the same attribute).
