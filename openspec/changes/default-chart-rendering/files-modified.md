- `frontend/src/features/panels/types/panelChart.ts` — `ChartAppearance.legend` optional (absent = automatic legend)
- `frontend/src/theme/appearance.ts` — render-time default chart appearance drops its legend
- `frontend/src/utils/chartAppearance.ts` — `appearanceToEChartsOption` falls back to the top legend when none is stored
- `frontend/src/features/panels/ui/automaticLegend.ts` — new: hide the legend of a single-series chart, bring it back for the overlay, reserve room for a reference label
- `frontend/src/features/panels/ui/barCategoryLabels.ts` — new: bar category label fit (wrap, ellipsis, font retry, horizontal cap, cached formatters)
- `frontend/src/features/panels/ui/chartLabelRoomPass.ts` — new: the late passes (reference label room, bar labels, split cap with extras)
- `frontend/src/features/panels/ui/buildChartOption.ts` — wires the automatic legend and the late passes (392 lines)
- `frontend/src/features/panels/ui/compactChartMetrics.ts` — `REFERENCE_LABEL_CLEARANCE_PX`
- `frontend/src/features/panels/ui/valueAxisLabels.ts` — `valueAxisLabelRows`, `splitCapFromRows`, `splitCapWithExtras`
- `frontend/src/features/panels/ui/useChartCompact.ts` — `stepChartWidth`, `useMeasuredChartWidthStep` (external-store read, 32 px steps)
- `frontend/src/features/panels/ui/ChartPanel.tsx`, `useChartOption.ts` — pass the label rows and (bar charts only) the stepped width
- `frontend/src/features/panels/ui/defaultChartRendering.testSupport.ts`, `buildChartOption.defaultLegend.test.ts`, `buildChartOption.referenceRoom.test.ts`, `barCategoryLabels.test.ts`, `useMeasuredChartWidthStep.test.tsx` — new tests on the built option and the hook
- `frontend/src/features/panels/ui/buildChartOption.overlay.test.ts` — its appearance helper now stores the legend explicitly (it spread the old default's legend)
- `frontend/src/features/panels/ui/timeAxisTestSupport.ts` — optional stored `legend` argument for the unchanged-path guard
- `frontend/src/features/panels/ui/buildChartOption.unchangedPath.test.ts` — expected option gets only the two deliberate differences (below) plus a stored-legend case
- `e2e/hel1566-chart-defaults.spec.ts`, `e2e/support/hel1566-chart-defaults.ts` — live-dashboard checks (light/dark, 1440x720 and 390x844)
- `e2e/hel1566-chart-labels-edge.spec.ts` — dashboard zoom, stored x-axis name, date categories, a canvas on a 32px step, phone light/dark with screenshots
- `frontend/src/features/panels/ui/useChartCompact.ts` — the width step reads `clientWidth` (a CSS-scaled dashboard zoom does not change it)
- `frontend/src/features/panels/ui/barCategoryLabels.ts` — a mid-word break at 12px triggers the 10px retry
- `frontend/src/features/panels/ui/chartLabelRoomPass.ts`, `buildChartOption.ts`, `useChartOption.ts` — the `valueAxisSplitCap` parameter is gone; `valueAxisLabelRows` is the one
- `frontend/src/shared/session/sessionModuleStateAllowlistApp.ts` — allowlist entry for `barCategoryLabels.ts#formatters` (the module-level formatter cache; `sessionResetGuard.test.ts` requires one)
- `frontend/src/features/panels/ui/buildChartOption.valueAxisCap.test.ts` — passes `valueAxisLabelRows` (a cap of N is N rows) instead of the removed `valueAxisSplitCap`; assertions unchanged
- `frontend/src/features/panels/ui/barCategoryLabels.ts` (cycle 2) — stack totals measured per sign; a stored y-axis name's half width is reserved (normal mode)
- `e2e/hel1566-chart-labels-edge.spec.ts`, `e2e/support/hel1566-chart-defaults.ts` (cycle 2) — opposite-sign stack and stored y-axis name cases, a short-panel reference label case, retry while the canvas still belongs to the temporary instance
- `frontend/src/features/panels/ui/ChartPanel.tsx` (cycle 3) — a bar chart mounts one commit later (the wrapper's ref callback sets a flag) so its first option carries the measured width and the entrance plays once; a width-step change resizes the canvas (`resyncChartSize`)
- `frontend/src/features/panels/ui/useChartCompact.ts` (cycle 3) — `SizedChart`, `resyncChartSize`; the width hook comment corrected
- `frontend/src/features/panels/ui/barCategoryLabels.ts` (cycle 3) — `estimatePlotWidth`: the larger of the value labels and half the y name per side, x name at 0.55 em; the compact wording corrected
- `frontend/src/features/panels/ui/ChartPanel.barMount.test.tsx`, `barPlotWidth.test.ts`, `resyncChartSize.test.ts` (cycle 3) — mount gate (width in the first option, jsdom/hidden/narrow still render, type switching, StrictMode), 16 measured plot widths, canvas resync
- `frontend/src/features/panels/ui/barCategoryLabels.test.ts` (cycle 3) — compact test title reworded
- `e2e/hel1566-chart-entrance.spec.ts`, `e2e/support/hel1566-entrance.ts` (cycle 3) — per-frame sampler: a bar's entrance plays once per load (5 loads each at 5 and 4 rows), a line as control
- `e2e/hel1566-chart-labels-edge.spec.ts`, `e2e/support/hel1566-chart-defaults.ts` (cycle 3) — both axis names with a hidden, left and right legend; a mid-word break counts as a drawn label
- `frontend/src/features/panels/ui/ChartPanel.tsx`, `barCategoryLabels.ts`, `barPlotWidth.test.ts`, `ChartPanel.barMount.test.tsx` (cycle 3, follow-up) — the canvas is resynced when the chart reports ready too; axis-name width per character class (capitals, M W m @ %); 8 more measured widths; hidden-then-shown and ready-time resize tests
- `e2e/hel1566-chart-labels-edge.spec.ts` (cycle 3, follow-up) — names in wide letters and capitals
- `openspec/changes/default-chart-rendering/` — planning artifacts, `evaluation-1.md`, `evaluation-2.md`, `red-run.txt` and `red-e2e.txt` (verbatim red runner output, headers say what was on main), `mutations.md`

- `frontend/src/features/panels/ui/barCategoryLabels.ts`, `barCategoryLabels.threshold.test.ts`, `barPlotWidth.test.ts` (cycle 4) — fit at exactly 5 characters when the estimate plus its bound could hold them (`estimatePlot().undershootPx`); the 32 px step remainder is deliberately not allowed for (measured live: worse than thinning); unit tests for the evaluation-3 pairs and the cases that keep thinning
- `e2e/hel1566-chart-labels-edge.spec.ts`, `e2e/support/hel1566-entrance.ts`, `frontend/src/features/panels/ui/useChartCompact.ts` (cycle 4) — the wide-letters test requires every label wherever the measured plot holds 5 characters (4 panels); unused `instances` dropped; `resyncChartSize` comment corrected
- `openspec/changes/default-chart-rendering/evaluation-3.md`, `design.md` (D3), `specs/echarts-chart-panel/spec.md`, `mutations.md`, `red-run.txt`, `red-e2e.txt` (cycle 4)
- `frontend/src/features/panels/ui/categoryLabelWrap.ts`, `categoryLabelWrap.test.ts`, `barCategoryLabels.ts`, `barCategoryLabels.test.ts` (final gate round 1; the first two are new) — the wrapping moved out of `barCategoryLabels.ts` (file size) and a split word is hyphenated (tail of at least 3, digits ellipsised, CJK unhyphenated); unchanged names pinned by fixed strings; the `ESTIMATE_BASE_UNDERSHOOT_PX` comment corrected
- `e2e/hel1566-chart-words.spec.ts` (new), `e2e/support/hel1566-chart-defaults.ts` (final gate round 1) — four word lists live at 1440 and 390, light and dark; `labelsFor` rejects an unmarked break
- `openspec/changes/default-chart-rendering/` — `skeptic-final-1.md`, `design.md` (D3), `specs/echarts-chart-panel/spec.md`, `mutations.md`, `red-run.txt`, `red-e2e.txt` (final gate round 1)

## Unchanged-path snapshot (`chartUnchangedPath.main.snapshot.json` stays frozen)

Deliberate differences applied to the expected option in `buildChartOption.unchangedPath.test.ts`:

1. No stored legend and at most one drawn series (carriers and pies excluded): `legend.show: false` and no legend clearance in the grid. Cases: line single, line auto-detect, line smooth area, line reference marks, bar single, bar horizontal, bar reference marks, aggregate bar/line, scatter (both), heatmap, histogram, and the timestamp-x variants that are single-series. Cases that draw two or more series (line multi, line overlay, bar overlay, overlay + reference marks) keep their legend.
2. A reference line on a vertical value axis: `grid.top` is at least `REFERENCE_LABEL_CLEARANCE_PX` (20). Cases: line reference marks, bar reference marks (a legend's larger inset wins in the overlay + marks case).
