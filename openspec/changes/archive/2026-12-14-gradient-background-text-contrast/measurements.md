# HEL-2120 measurements

All figures are rendered-pixel contrast (WCAG ratio) of the text colour against the darkest AND the lightest pixel of an
ink-free region beside the text, taken by `e2e/support/hel2120-text-contrast.ts` on the running app (dev server, lane
DB). The matrix below came from `HEL2120_SURVEY=1` (32 tests, 8.5 min, 2 workers, no assertions) on CURRENT code, before
any CSS change. A figure under 4.5 fails the contract.

## 1.2 Confirmations (running app)

- All five surfaces are descendants of `.panel-list` (design.md D2): the empty-state strip, the cross-filter band, the
  refresh line, the chip row and the banner were all located through `.panel-list ...` selectors in the specs and
  measured in place; on a grid-colour-only dashboard the shell carries no `data-dashboard-canvas` and `.panel-list`
  carries the inline `--dashboard-grid-background-override` (asserted per cell by `expectCanvas`).
- The cross-filter activation path from `hel2083-image-tinted-rows.spec.ts` (pie-slice click, Inspect, "Filter by day =")
  works on a gradient: the cross-filter cells above were measured through it on every gradient preset.
- A colour-kind dashboard with a grid colour paints the GRID colour behind these surfaces (the `color-plus-grid` figures
  equal the `grid-colour-only` ones), so the grid selector is what the colour + grid cell exercises.

## 1.3 Current code, every surface, both themes

Cells: `default`, `worst` = the authored black-to-white gradient (to-bottom), the eight presets, both textures,
`color-dark` (window `#111827`, grid `#1f2937`), `sat` (window `#ff2d6f`, grid `#ff6b9a`, the HEL-2029 cell), `pink`
(window `#ff2d6f`, no grid), `grid-only` (grid `#ff2d6f`, no window colour), `colour+grid` (window `#111827`, grid
`#ff2d6f`). Columns: empty state title / description, phone refresh line, phone chip row (inactive chip text), cross-filter
text / Clear button.

### Light theme

| cell        | empty title / desc | refresh line | chip row  | cross-filter text / Clear |
| ----------- | ------------------ | ------------ | --------- | ------------------------- |
| default     | 14.96 / 5.73       | 5.73         | 14.96     | 13.89 / 5.32              |
| worst       | 3.48 / **1.33**    | **1.31**     | 3.80      | 3.53 / **1.35**           |
| dawn        | 14.24 / 5.45       | 5.38         | 14.04     | 13.04 / 4.99              |
| lagoon      | 14.26 / 5.46       | 5.47         | 14.29     | 13.28 / 5.08              |
| lilac       | 13.87 / 5.31       | 5.33         | 13.94     | 12.87 / 4.93              |
| meadow      | 14.43 / 5.52       | 5.56         | 14.51     | 13.46 / 5.15              |
| dusk        | 4.50 / 1.72        | 1.72         | 4.51      | 4.48 / 1.72               |
| deep sea    | 4.51 / 1.73        | 1.73         | 4.51      | 4.51 / 1.72               |
| ember glow  | 4.30 / **1.65**    | 1.68         | 4.39      | 4.36 / 1.67               |
| slate       | 4.29 / **1.64**    | **1.64**     | 4.34      | 4.30 / **1.64**           |
| grain       | 14.05 / 5.38       | 5.38         | 13.93     | 13.17 / 5.04              |
| paper       | 13.81 / 5.28       | 5.38         | 13.92     | 13.05 / 5.00              |
| color-dark  | 3.81 / 1.46        | 1.46         | 3.81      | 3.86 / 1.48               |
| sat         | 8.87 / 3.39        | 3.39         | 8.87      | 8.56 / 3.28               |
| pink        | 7.21 / 2.76        | 2.76         | 7.21      | 7.05 / 2.70               |
| grid-only   | 6.88 / 2.63        | 2.63         | 6.88      | 6.78 / 2.60               |
| colour+grid | 6.88 / 2.63        | 2.63         | 6.88      | 6.78 / 2.60               |

### Dark theme

| cell        | empty title / desc | refresh line | chip row | cross-filter text / Clear |
| ----------- | ------------------ | ------------ | -------- | ------------------------- |
| default     | 16.80 / 7.81       | 7.81         | 16.80    | 15.01 / 6.97              |
| worst       | 8.59 / 3.99        | 7.85         | 16.16    | 15.31 / 7.11              |
| dawn        | 3.08 / **1.43**    | 1.46         | 3.14     | 3.07 / **1.43**           |
| lagoon      | 3.10 / 1.44        | 1.45         | 3.12     | 3.12 / 1.45               |
| lilac       | 3.26 / 1.52        | 1.49         | 3.21     | 3.20 / 1.49               |
| meadow      | 3.07 / **1.43**    | **1.41**     | 3.03     | 3.05 / **1.42**           |
| dusk        | 14.33 / 6.66       | 6.74         | 14.49    | 12.70 / 5.90              |
| deep sea    | 13.81 / 6.41       | 6.41         | 13.68    | 12.19 / 5.66              |
| ember glow  | 14.73 / 6.84       | 6.72         | 14.42    | 12.50 / 5.81              |
| slate       | 14.24 / 6.61       | 6.91         | 14.75    | 13.02 / 6.05              |
| grain       | 15.14 / 7.03       | 7.03         | 15.30    | 13.39 / 6.22              |
| paper       | 15.30 / 7.11       | 7.18         | 15.30    | 13.55 / 6.30              |
| color-dark  | 13.92 / 6.47       | 6.47         | 13.92    | 12.19 / 5.66              |
| sat         | 4.73 / 2.20        | 2.20         | 4.73     | 4.46 / 2.07               |
| pink        | 7.27 / 3.38        | 3.38         | 7.27     | 6.55 / 3.04               |
| grid-only   | 6.03 / 2.80        | 2.80         | 6.03     | 5.56 / 2.58               |
| colour+grid | 6.03 / 2.80        | 2.80         | 6.03     | 5.56 / 2.58               |

Grid-colour-only banner (current code, text / icon / Retry): light default 4.83 / 4.83 / 12.79, grid-only **2.37** /
**2.37** / 6.27, colour+grid 4.82 / 4.82 / 12.76; dark default 5.95 / 5.95 / 14.00, grid-only **2.26** / **2.26** /
5.33, colour+grid 5.88 / 5.88 / 13.85 (the colour kind already has the HEL-2103 plate; colour + grid is covered by it).

The empty state's body (`description`) and the refresh line, Clear button and every muted-text surface fail on every
cell that is not the plain theme background and not a luminance-lucky gradient. The `default` column is the baseline the
fix must keep. Dark-theme presets split into two groups (dawn / lagoon / lilac / meadow, light gradients, fail on light
text; dusk / deep sea / ember glow / slate pass), the reverse of the light theme, which is why the strongest pair differs
per theme. The vertical `worst` gradient passes some surfaces in dark purely because of where on the slope the surface
sits (refresh line near the top, dark end).

### Ranking: the two strongest presets per theme (lowest figure across the surfaces)

- light: `slate` (1.64) and `ember glow` (1.65). (`dusk` and `deep sea` follow at 1.72.)
- dark: `meadow` (1.41) and `dawn` (1.43). (`lagoon` follows at 1.44.)

These are the names `STRONGEST` holds in `e2e/support/hel2120-text-contrast.ts`.

### Not sampled

The empty state's drift beside the title (the strip is at the left edge, the title is centred, so a non-vertical
gradient could differ there) was not sampled separately. The regions for the cross-filter band sit 10-20 px above the
text; on the vertical `worst` gradient the before-fix drift over that distance is 2 levels per channel (spread 2), so the
band is representative. After the fix the plate is uniform (spread 0 in every cell), so the drift beside the title
cannot occur and the sample is moot.

## Request counts and runtimes (current code, `e2e/hel2120-*` normal run, two cells' partitions)

Per-test `/api` requests (charged, max in any 60 s window equal to the total, 0 x 429 everywhere): empty state 34 (4
cells; 12-16 for the short groups), phone 69-72 (4 cells, pipeline-fed board), cross-filter 86 (4 cells; the HEL-1774
target is 90), banner 33 (3 cells). File runtimes on current code, measured with `--workers=2` (Playwright used one
worker per file because both files' tests are serial within a file): desktop 2 m 28 s (8 tests), phone about 2 m (4
tests). The survey (32 tests) took 8.5 min.

After the fix (normal run, both files together, 12 tests, `--workers=2`): 2 m 24 s wall; the same per-test request
counts (empty state 30-34, phone 69-71, cross-filter 86, banner 33), 0 x 429 everywhere. Run alone, the original two
files took about 2 m 28 s (desktop) and about 2 m (phone), above the design's 100 s split threshold (tests within one
file run serially, so the "about 60-90 s" estimate was wrong); cycle 2 split them.

### Per-file runtimes after the cycle-2 split (each file alone, `--workers=2`, Playwright reports "1 worker")

| file                                          | tests | runtime | `/api` requests per test (charged, 0 x 429)                       |
| --------------------------------------------- | ----- | ------- | ------------------------------------------------------------------ |
| `hel2120-text-contrast-desktop.spec.ts`       | 6     | 66 s    | empty state 34, 34, 34, 34 (4 cells each); banner 33, 33 (3 cells) |
| `hel2120-text-contrast-crossfilter.spec.ts`   | 2     | 59 s    | 86, 86 (4 cells each; the HEL-1774 target is 90)                   |
| `hel2120-text-contrast-phone-light.spec.ts`   | 2     | 33 s    | 72, 72 (4 cells each)                                              |
| `hel2120-text-contrast-phone-dark.spec.ts`    | 2     | 33 s    | 72, 72 (4 cells each)                                              |

Total 12 tests, 191 s of file time, every file at or under the 100 s line. The cells and assertions are unchanged by
the split (same figures as the table above); the cross-filter pie click and dialog wait are now wrapped in a bounded
`expect(...).toPass()` (20 s) so a missed click retries instead of failing the leg.

## 3.3 After the fix (same matrix, `HEL2120_SURVEY=1`, 32 tests, 7.0 min, all 17 cells x both themes)

Lowest contrast over EVERY cell (the whole matrix above), per surface:

| surface (worst text on it)      | light before | light after | dark before | dark after |
| ------------------------------- | ------------ | ----------- | ----------- | ---------- |
| empty state (description)       | 1.33         | 5.73        | 1.43        | 7.81       |
| phone refresh line              | 1.31         | 5.73        | 1.41        | 7.81       |
| phone chip row (inactive chip)  | 3.80         | 14.96       | 3.03        | 16.80      |
| cross-filter (Clear button)     | 1.35         | 5.31        | 1.42        | 6.92       |
| banner (grid-colour-only text)  | 2.37         | 4.82        | 2.26        | 5.88       |

Every cell, including the authored black-to-white gradient, both textures, the dark and saturated window colours and the
grid-colour-only cells, now paints exactly the default's pixel on the empty state, refresh line and chip row (spread 0:
light `(244,242,237)`, dark `(15,14,13)`), and the cross-filter band the default's accent wash over the theme base
(spread at most 1). The `default` rows are unchanged to the last digit (14.96 / 5.73, 16.80 / 7.81 and so on): the
default background is untouched. The active chip's own fill passes on every cell (16.33 light, 15.43 dark).

Cohesion (screenshots persisted under `/home/matt/Development/helio/.concertino/runs/HEL-2120/evidence/e2e-evidence/HEL-2120/`:
`empty-preset-slate-light.png`, `phone-preset-meadow-dark.png`, `cross-filter-preset-slate-light.png`; both themes were
read in the running app): on a gradient the empty state
is a single `--app-bg` plate at the control radius spanning the content width, with the title and body centred as
before (the plate's `--space-3` padding replaces the hero's own `--space-10` / `--space-7`, but its 320 px minimum height
keeps the hero's proportions); on the phone the refresh line is a slim plate and the chip row a full-bleed plate under
the glass nav, the cards beneath have not moved (the slot-height assertion holds on every cell, grid cells included).
This is the look an image background already had. The sidebar's own empty states sit under the same shell attribute and
therefore also match `[data-dashboard-canvas] .ui-empty-state` (as they already did on an image canvas); not measured
here (the sidebar paints its own surface), flagged as a follow-up candidate.

## Mutations (task 3.1, D5), each reverted

1. D1's selectors reverted to `[data-dashboard-canvas="image"]` (empty state, refresh line, chip row, cross-filter
   rules): RED. Desktop empty-state, phone and cross-filter tests failed on the gradient cells (worst-black-to-white,
   slate, ember glow, meadow, dawn: e.g. empty description 1.33, 1.64, 1.43 vs 4.5), on the texture and the flat colour
   cells, and on the uniformity assertion; the grid-colour cells stayed green (their own selector). Run: 10 tests, the
   gradient, texture and flat-colour groups failed.
2. Fill layer restored (`background-image: var(--canvas-fill-layer, none)` on the plate body): RED on the texture cell
   only, on the uniformity assertion (`empty-state texture-grain light: uniform plate`, spread 7 / 8 / 6 / 10, while the
   contrast figures themselves still pass at 14.05 / 5.38): 4 of 4 texture-group tests failed (empty state and phone,
   both themes).
3. D2's grid selectors removed (plate body, cross-filter, banner): RED on the grid-colour-only cells: empty-state
   description 2.63 / 2.80 and "theme base plus tint", refresh line 2.63 / 2.80 and "theme base plus tint", banner text
   and icon 2.37 / 2.26; 6 of 6 selected tests failed. The first run of this mutation exposed that the chip row's grid
   cell passes the contrast figures on `#ff2d6f` (6.88 light, 6.03 dark) with no plate, so the spec gained a
   "theme base plus tint" assertion (the region must be the theme base, never the window or grid colour); with it, a
   second run of the plate-body part of the mutation turns the chip row's grid cell red too (`chip-row grid-colour-only
   light/dark: theme base plus tint`), 4 of 4 tests failed.
4. The grid selector dropped from the refresh-line padding override: RED on the slot height: `grid-colour-only light:
   slot height 24 vs 19.1875`, `color-plus-grid light: slot height 24 vs 19.1875` (same in dark), 2 of 2 phone group-1
   tests failed.

## Guard specs (task 3.2), fixed code

`e2e/hel2083-image-plates.spec.ts`, `e2e/hel2083-image-readability.spec.ts`, `e2e/hel2083-image-tinted-rows.spec.ts`,
`e2e/hel2103-gradient-error-banner.spec.ts` and every `hel2029-backgrounds*` spec: 137 passed (11.1 min, 2 workers), 0
failed, 0 x 429 in the HEL-2103 request logs.

## Flake record

One run of the final full pair of new spec files failed `cross-filter indicator contrast: light, group 0` at
`expect(indicator).toBeVisible()` (the real pie-slice click missed the animated chart; the shared
`clickPieChart` helper's own comment documents this timing sensitivity). The same test passed on the next run and in the
whole-file runs before it, and the figures it produced were identical. Not caused by the CSS (it happens before any
region is measured). Cycle 2 wraps the click and the dialog wait in a bounded `toPass()` retry. The two later runs of
that test (the re-run and the split-file run) passed first time.
