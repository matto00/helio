## Context

`buildChartOption.ts` (370 lines) is the only builder for Output charts; `ChartPanel` is its only runtime caller, and every
chart surface mounts `ChartPanel`. (`UsageChart` on the admin page builds its own option and already shows a legend only
for several series.) Measured on main d39464a79, half-width 5-row panel at 1440x720: canvas 496x194 px; a default 4-row one is
496x154 px, which is compact (<= 179 px: 10px fonts, legend hidden, 8px insets).

Stored data: the web app has no legend control and never writes `appearance.chart`. A chart appearance is stored only by a
PATCH/create that sends one (helio-mcp, the assistant, the API); the backend and helio-mcp complete missing fields, so such a
panel stores `legend: {show:true, position:"top"}` even when the caller named only `chartType`. All 265 stored chart
appearances on the dev DB carry exactly that value.

## Decisions

### D1. "Explicit" means a stored `appearance.chart.legend`

Absent `appearance.chart` (every panel placed normally) -> automatic legend. A stored legend object, even one equal to the
default, is honoured exactly as today. A completed default cannot be told from a chosen one in stored data, so treating it as
"not set" would silently override a caller who asked for a legend, and AC1 says explicit settings are unchanged. Consequence,
to be stated in the PR: existing panels (and panels placed through helio-mcp with any chart appearance) that store a chart appearance keep their legend until it is cleared
(`chart.legend: null` now clears it back to the automatic legend, D8; `chart: null` clears all of the chart). Partial writes stop storing a legend (D8, added 2026-12-17).

Mechanism: `ChartAppearance.legend` becomes optional in the TypeScript type, and the render-time `defaultChartAppearance` drops its
`legend`. Places that spread that default (`resolveChartAppearance` for a bar Output, `OutputPreviewPane`, `HistoryChart`) therefore
stay automatic without per-site flags. `appearanceToEChartsOption` uses `{show:true, position:"top"}` when absent.

### D2. Automatic legend rule

Automatic + not a pie + at most one drawn series -> `legend.show: false`, and the grid does not reserve legend room. Counted
AFTER the "vs" overlay joins (overlay = two series = legend shown) and BEFORE the reference-mark carriers. This also
covers heatmap, histogram and ungrouped scatter, whose legend was already empty but still reserved 28 px.
A pie keeps its legend: it has one series but its legend names the slices, so it does not repeat the title.
`tightenGridEdges` runs before the overlay and later passes spread its `grid`, so the order must be handled explicitly: hide before
`tightenGridEdges`, and if the overlay is then applied, show it and add the legend clearance to `grid.top`.

Naming the measure without a legend: the tooltip still names the series, and the panel title is unchanged. The canvas has no text
alternative today and the legend never gave one (it is canvas paint), so screen-reader output does not change.

### D3. Bar category labels (<= 8 categories)

New pure module `barCategoryLabels.ts`, applied as a late pass over the finished option. Applies when the chart type is `bar`, the category
axis has 1 to 8 entries, and a canvas width is known.

- Vertical bars: label slot = (canvas width - left and right grid insets - value-label room - x-axis-name room) / categories. Axis
  labels always use the mono font, so a character is 0.6 em wide (a full-width character counts 2) and the fit is computed, not measured.
  - An inset that is unset on the side of a stored left/right legend is ECharts' own percentage (15% left, 10% right): resolve it.
  - An x-axis name is drawn after the axis' right end and the outer bounds shrink the plot for it: reserve its estimated width (per character
    class at 12px in the sans font: capitals 0.68 em, M W m @ % 1.0 em, everything else 0.55 em, a full-width character two of those;
    measured: mixed-case names 0.44 to 0.48, names in capitals 0.58 to 0.65, `MWMW`/`WMMW` names 0.80, `@`/`%` names 0.95) plus ECharts'
    15 px name gap. Normal mode only: a compact chart does draw a
    stored name, but it has room to spare (a 4-row panel drew every label), so nothing is reserved for it.
  - Value-label room = the longest formatted value among the data and the reference marks, plus one character, at least 4 characters
    (fractional ticks such as "0.5"), plus ECharts' 8 px label gap, in both modes. A stack is measured by its two totals per category,
    the positive values summed and the negative values summed (ECharts stacks them apart, so 1000000 and -1000000 draw "1000000" and
    "-1000000", never "0"). The formatter is `formatChartNumber` (at most 2 fraction digits, no grouping, no currency, percent or
    compact unit exists); normalized stacking labels the axis "0%".."100%" and its data are percent shares, so raw magnitudes take no
    room; a "vs" overlay's values are series data like any other; there is no secondary value axis.
  - A y-axis name is centred over the axis, and the outer bounds push the plot right by half its width when that is wider than the value
    labels (measured in Chromium: plot starts at x 36, 73 and 107 px for names of 7, 22 and 33 characters). The room on the left is
    therefore the larger of the value-label room and half the estimated name width (per character class, above), each added to the
    margin, not summed: `estimatePlotWidth` returns canvas - left - right. Where the margin is unset (beside a side legend) it is the
    larger of 15% / 10% of the canvas and 12 px plus the name. Normal mode only, as for the x name.
  - Calibration (`barPlotWidth.test.ts`, 24 cases measured on the dev server, 496 px canvas, 8 endpoint names, real plot width from
    `coordinateSystem.getRect()`): real against estimate never has the estimate wider, and at most 52 px (one 10px character per label,
    48, plus 4 for whole-pixel rounding of the names) narrower. Eight of the cases are names in capitals, digits, `MW` and `@%`: capitals
    and digits already held with the flat 0.55 em (through the other margins), M/W and @/% did not (the estimate was 36 and 17 px
    wider than the real plot). Real plot widths of those: capitals y 404.5, capitals x 244, both 311.5 (hidden legend) and 333.5 (left or
    right legend), `MW` names 314, digits 305.5, `@%` names 350. Not guaranteed: a name of only the widest capitals (D, G, O, Q at 0.72 to 0.78 em) is under-estimated by
    up to 15%, and a user's own font changes every width here; the estimate only has to be right for the sans font ECharts asks for. Real plot widths: no names 448; y 22 chars 411, y 35 chars 380; x 8 chars 389, x 28 chars 278; both (12 and 22 chars)
    330 (hidden or top legend), 350.6 beside a left legend, 352 beside a right legend; y 33 chars + x 8 chars 317.5; x 28 + y 33 199.5;
    an opposite-sign stack 413 (no names) and 352 (both names). The cycle-2 formulas (summing inset and name room, 0.7 em x name,
    +5 on y) were 59 to 108 px narrower than the real plot in 8 of them.
  - Labels are fitted to the slot minus `BAR_LABEL_GAP_PX` (4), and the axis gets an explicit `textMargin: [0, BAR_LABEL_GAP_PX / 2]`.
    The two must come from the one constant: ECharts' default `textMargin` `[0, 3]` makes `hideOverlap` hide every other label at any gap
    below 6 px (probed on 6.1), and `hideOverlap` with a matching margin hides nothing the fit allows.
  Wrap greedily at spaces and after `-`, `_`, `/` into at most 2 lines. A word longer than a line is split with a hyphen
  (`wrapCategoryLabel`, `categoryLabelWrap.ts`): the hyphen counts toward the line limit, at least 2 letters stay before it and
  at least 3 go on the next line (`Automot-`/`ive`, `Mon-`/`day`), and only between two letters. A word that needs a third line is
  hyphenated and then ends in an ellipsis. A run of digits (a hyphen would read as part of the number) is shortened with an
  ellipsis instead, CJK text breaks at the limit with no hyphen, and where the limits cannot all be met (a line under 4
  characters) the label is one line with an ellipsis. Names that wrap at a space, `-`, `_` or `/` are unchanged unless one word
  in them is split (`categoryLabelWrap.test.ts` compares 21 of them with strings captured before this rule). The word's split is
  decided on the same conservative plot estimate as everything else, so a word that would just fit the real slot may still be
  split, with a hyphen (a chart of ten-letter words in a slot of 9 characters). Below 5 characters per line,
  when some label would be shortened, leave today's automatic thinning, unless the plot could hold 5 characters for every category
  after all: the estimate is conservative, so the real plot can be wider than it says. The most it can be wider is a bound the
  estimate computes from its own parts (`estimatePlot().undershootPx`): `ESTIMATE_BASE_UNDERSHOOT_PX` (14: measured 12.8 and 13.8
  with no names and long value labels, and 19.8 with short ones ("0" to "10": 455 against 435.2 on a 496 px canvas), where the
  bound is too low by 6 px: the effect is only more thinning near the limit, so the constant is left) plus, for each axis name, how far the per-class width estimate can exceed the real width (0.11 em a character, 0.20
  for M W m @ %; the x name in full, the y name by half). When (estimate + bound) / categories - 4 holds 5 characters at the chosen
  size (8 x 34 = 272 px for eight categories at 10 px), fit at exactly 5 characters, and `hideOverlap` stays on as the net for a
  plot that is in fact narrower. `barPlotWidth.test.ts` asserts the bound against all 24 measured plots (real - estimate <= bound).
  The canvas width's own rounding down to a 32 px step (up to 31 px) is deliberately NOT allowed for. Measured on the live
  dashboard (496 px canvas, hidden legend, 8 endpoints): allowing for it admitted three plots of 248.5 to 256.5 px, which drew 4
  shortened labels with every other one skipped where today's thinning draws whole ones. Without it all ten measured plots of
  197.5 to 256.5 px keep today's thinning, identical to before, light and dark. Some other plots just under 272 px still pass the
  bound and draw 4 shortened labels (for example x "Customer acquisition source", y "Revenue" at 1408 px). The price: a plot that
  holds 5 characters only because the canvas is in the upper part of its step (for example 278 px on a 496 px canvas that the fit
  sees as 480, where it is 262) is thinned as before. Of the 11 plots of 278 px and more that evaluation-3 listed, that one
  (`API endpoint (checkout flow)` alone) is thinned, and the other ten draw 8 of 8.
- If a 12px label would be shortened, or a word in it would be split, retry at the compact 10px size; 10px is kept
  whenever the retry was triggered (it holds more characters, so it is never worse). A split word (with its hyphen) therefore
  survives only when the word is longer than a 10px line too.
- Horizontal bars: one line, capped at 35% of the canvas width with an ellipsis, so long names cannot squeeze the plot.
- Both set `interval: 0` (no skipping) plus `hideOverlap: true` and an explicit `lineHeight` as a safety net for a canvas too short.
- The text is produced by an `axisLabel.formatter` that depends only on (characters per line, lines). Formatters are cached by that pair at
  module level, so an identical rebuild (the theme tick after mount) yields an identical option and the entrance is not re-applied. The axis data is untouched, so the tooltip (full name), clicks and cross-filter keep
  the real category.
- Alternative rejected: rotation. It needs no width, but "GET /dashboards" at 45 degrees takes ~80 px of a 154-194 px canvas.
- Alternative rejected: ECharts' own `width` + `overflow`. It also needs the width, breaks inside words, and has no two-line ellipsis we can
  assert on the built option.

Width input and render cost: `ChartPanel` measures width with the same observer it uses for height and passes it only for bar charts,
rounded DOWN to 32 px steps, so dragging a panel edge rebuilds the option once per 32 px, not per frame, and other chart types never
rebuild. The width is an external-store read (`useSyncExternalStore` over a `ResizeObserver`, `useMeasuredChartWidthStep`) of
the wrapper's `clientWidth` (the layout width: the dashboard zoom is a CSS scale and would skew `getBoundingClientRect`). The first
render reads 0 because the wrapper is not yet attached, and React re-reads the snapshot in a passive effect after mount, which is too
late: echarts-for-react 3.1.0 creates a TEMPORARY instance in `componentDidMount` and draws a changed option on it, then disposes it
and plays the entrance again on the real one (the bars grew, dropped back and grew again, measured per frame at 5 rows; a line did
not). So `ChartPanel` mounts a bar chart one commit later: the wrapper's ref callback sets a "measured" flag (never "width > 0", so a hidden
panel, a canvas under 32 px and jsdom, which all read 0, still render; it never reverts, so changing the type while mounted keeps
the chart) and the render it triggers reads the width off the attached wrapper, so the first option already carries it. Every other
chart type mounts in its first commit as before. Unmeasured (0, jsdom) -> the option is what main builds. A panel first laid out at
width 0 and shown later keeps its chart (no remount): the observer's next notification moves the width step and the option is rebuilt in
place (unit-tested).

Canvas size. echarts-for-react starts watching its container for resizes only after its temporary instance is disposed, and drops the
first notification, so a panel resized while the chart is being created kept its first canvas size (in the zoom e2e: a 496 px canvas
in a 1040 px container, labels thinned). `resyncChartSize` resizes the instance when its size differs from its container, in two
places: when the chart reports ready (`onChartReady`, covering a resize of any size, including under 32 px, that happened before it) and
when a bar chart's width step changes (covering one after it). It does nothing for a canvas that already fits, so the entrance is never
cancelled by a needless resize. A resize of under 32 px after the chart is ready is left to echarts-for-react's own watcher.

### D4. Room for a reference line's label

The label sits above its line (`insideEndTop`), so a line on the axis maximum needs about 18 px above the plot: 12 px font box, 5 px
distance, halo. When a chart draws at least one line on a vertical value axis, `grid.top` is raised to at least
`REFERENCE_LABEL_CLEARANCE_PX` (20; probed text top 5 px inside the canvas), after the compact pass. A line never sits above the axis maximum, so this is sufficient for every
value without knowing the axis ECharts picks. Band labels are drawn inside the band's top edge and horizontal-bar lines run
vertically with the label beside them; both measured unclipped and unchanged.
Alternatives rejected: padding `dataMax` (changes the axis range, and the gain depends on the plot height); flipping the label below the
line only at the maximum (the axis maximum is not known when the option is built, and the label would sit on the data).

### D5. Value labels on short canvases

`valueAxisSplitCap` sizes the split count from the canvas height less the insets and ONE line of x labels. A second label line and the D4
clearance (20 - 8 = 12 px) each take one more 12 px label box. `ChartPanel` therefore passes the number of label rows the compact plot has room for
(a small integer, clamped so that it stops changing once it cannot matter: at or above 5 default splits + 2) instead of the finished cap, and
`buildChartOption` subtracts one row per extra present (the label module reports how many lines it used), then caps only when fewer than the 5
default splits fit (floor 1). A 154 px canvas (default 4-row panel) has 10 rows, 8 after both extras: no cap, so the axis range is unchanged.
With no extra present the result is exactly today's cap at every height.

### D6. Plot height

No code change. Guard: an e2e measures that the plot's bottom edge plus the axis-label band reaches the canvas bottom, and that the plot height
grows by exactly the canvas height difference between 5 and 9 rows (same font and insets; 1 px tolerance). The 4-row panel is compact (smaller
font and insets), so there only the first half is asserted.

### D7. Snapshot and file sizes

`chartUnchangedPath.main.snapshot.json` stays frozen; deliberate differences are applied to the expected option in the test, as for HEL-2030:
single-series non-pie cases get `legend.show: false` and no legend clearance; reference-line cases get the D4 top inset. Nothing else may
differ. `buildChartOption.ts` is at 370 lines: the new passes live in their own modules and the file must end below 400.

### D8. A partial appearance write stores no legend (added 2026-12-17, owner: fix-here-keep-existing)

Before: the backend completed every chart patch over `ChartAppearance.Default` (legend `{show:true, position:"top"}`) and
helio-mcp completed partial charts with the same legend (`helioApi/panels.ts`, `helioApi/placementAppearance.ts`), so a write
that never mentioned a legend stored one. Stored data cannot tell that default from a chosen legend (nothing records who set it),
so existing rows are left exactly as they are.

- Backend: `ChartAppearance.legend` becomes `Option[ChartLegend]`; `ChartAppearance.Default.legend` is `None`. The spray format
  omits an absent legend and decodes rows with or without one. A patch that omits `legend` keeps the stored value; `legend: null`
  resets it to the default, which is now absent (the automatic legend), so the general "null resets to the default" rule holds
  unchanged and `chartType` stays its one exception.
- Create (single and batch, `POST /api/panels` and `POST /api/panels/batch`): only `legend` becomes optional. `seriesColors`,
  `tooltip` and `axisLabels` stay required on create, exactly as today, so a create chart without them is still a 400. A create
  chart that has the three and no `legend` stores no legend. Widening create to accept a partial chart is out of scope.
- Patch-set undo and rollback: `PatchSetApplyRollback.fullPanelAppearancePatch` and `PatchSetUndoInverse.fullPanelAppearancePatch`
  encode the prior chart with `chartAppearanceFormat.write`, which omits a `None` field, and an omitted key in a patch means "keep".
  Both builders therefore add an explicit `null` for every `Option` chart field the prior chart lacks (`legend` and `chartType`), so
  undoing an edit that added a legend (or a chart type) to a chart without one removes it again. This also closes the same
  pre-existing gap for `chartType`.
- Every other backend writer of a chart appearance (create, batch update, duplicate, export/import, patch sets, proposals) is
  checked to pass an absent legend through and never to fill one in.
- helio-mcp: the two completion bases drop `legend`; a tool that does not receive a legend sends none. Tool descriptions say so.
- Schema: `legend` leaves `required` in `panel-appearance.schema.json` (and in any create-request schema that inlines or refs the
  chart); the patch schema documents `null` as "automatic". `scripts/check-schema-drift` does not guard this (it skips
  `PanelAppearance`, compares property names only and never sees `ChartAppearance`), so the guard is a seam test in the existing
  shared-fixture pattern (`shared-test-fixtures/dashboard-background/`, `DashboardBackgroundSeamSpec`,
  `preferences.contract.test.ts`): fixtures under `shared-test-fixtures/panel-appearance-legend/` for a stored chart with and
  without a legend; a backend route spec asserts the real routes store and return exactly those shapes; a frontend contract test
  validates both against `panel-appearance.schema.json` with Ajv and feeds them through the client's chart-appearance resolution.
  Mutation: putting `legend` back into `required` makes the frontend test fail; making the backend fill a legend makes the backend
  test fail.
- The api-contract skill (`.claude/skills/helio-api-contract/SKILL.md`) documents the optional legend and `legend: null`.
- Frontend: `ChartAppearance.legend` is already optional (D1); nothing in the web app writes a legend.

- Stale comments fixed in the same change: `theme/appearance.ts` (backend completes a legend), `ChartAppearance.scala` (proposal base),
  `helioApi/panels.ts` and `placementAppearance.ts` (legend required/completed), the `place_outputs` description ("completed with the
  backend defaults"). `withCompleteChartAppearance` keeps its other defaults (content panels only) and only loses `legend`.
- Frontend: `buildChartOption.ts` and `chartAppearance.ts` both test for an absent legend with `== null`.
- `PanelAppearanceWireGoldenSpec` pins `ChartAppearance.Default`; it changes deliberately and is listed in `files-modified.md`.
- First-run persona sample charts are created then PATCHed with a chart type, so after this they store no legend (good for HEL-1591).

**Rollback:** a release with this change cannot be rolled back to a backend that requires `legend`. That older backend fails to
decode a panel row whose chart has no legend, so any dashboard holding such a panel fails to load; export files and patch-set
journals written after the release fail the same way.

## Risks / Trade-offs

- A wrapped label costs 12-14 px of plot height. Only when the labels do not fit on one line.
- The value-label room is an estimate; it is taken high (D3), and `hideOverlap` prevents overprinting if it is wrong.
