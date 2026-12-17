# Mutation checks (task 5.2)

Each rule was reverted (or broken) in the source, the named tests were run and failed, then the rule was restored.

| # | Mutation | Tests that went red |
| - | -------- | ------------------- |
| 1 | `hideAutomaticLegend` never hides (`> 1` became `> 0`) | `buildChartOption.defaultLegend.test.ts`, `buildChartOption.unchangedPath.test.ts`, `buildChartOption.referenceRoom.test.ts` (56 tests) |
| 2 | `restoreAutomaticLegend` call removed (overlay does not bring the legend back) | defaultLegend: "the vs overlay makes a second series..." and "a compact single-series chart still hides it and a compact overlay keeps the legend"; unchangedPath: every `line overlay` / `bar overlay` case |
| 3 | `reserveReferenceLabelRoom` skipped | `buildChartOption.referenceRoom.test.ts` and the unchanged-path reference-mark cases (10 tests) |
| 4 | the reference-label row dropped from the split cap | referenceRoom: "an 81px canvas gets a cap one row lower than without the line" |
| 5 | the second category-label line dropped from the split cap | referenceRoom: "...when the category labels take a second line" |
| 6 | `textMargin` hard-coded to `[0, 3]` instead of half `BAR_LABEL_GAP_PX` | barCategoryLabels: "ties the fit gap to textMargin..." |
| 7 | value-label room removed from the slot width | barCategoryLabels: "reserves a longer value label's room..." and "reserves the room a longer reference value needs..." |
| 8 | x-axis name room removed | barCategoryLabels: "gives each label a narrower slot beside a stored x-axis name" |
| 9 | left/right percentage inset treated as 0 | barCategoryLabels: "resolves a stored left legend's inset..." |
| 10 | `stepChartWidth` rounds to the pixel instead of down to 32 px | barCategoryLabels "rounds down to 32 px steps" and 3 `useMeasuredChartWidthStep` tests |
| 11 | `useMeasuredChartWidthStep` reads `getBoundingClientRect().width` instead of `clientWidth` | `useMeasuredChartWidthStep.test.tsx` "reads the layout width, not the scaled rect, under a 0.5 / 2 dashboard zoom" (2 tests: 224 and 992 instead of 480), and the e2e `hel1566-chart-labels-edge.spec.ts` "every label shows under a 0.5x and a 1.5x dashboard zoom" (a 659px canvas draws 6 of 8 labels) |
| 12 | the mid-word-break trigger removed (`chosen.shortened \|\| chosen.broken` back to `chosen.shortened`) | `barCategoryLabels.test.ts` "a word longer than a 12px line is broken mid-word, so the 10px retry is tried..." (expected 10px, received 12px; first seen red before the change) |
| 13 | stack totals summed across signs again (one total per category) | `barCategoryLabels.test.ts` "measures the positive and the negative total, not their sum" (7 expected, 8 received), and the e2e "beside a stack of opposite signs" (7 of 8 labels): this is the red run in `red-run.txt` block F and `red-e2e.txt`, taken before the fix |
| 14 | the y-axis name's half width not reserved | `barCategoryLabels.test.ts` "keeps half its width clear on the left..." (8 received, expected below 8) and the e2e "beside a stored y-axis name" (7 of 8): same red runs |
| 15 | the bar chart's mount gate off (`useState(!isBar)` -> `useState(true)` in `ChartPanel.tsx`) | `ChartPanel.barMount.test.tsx` "builds a bar chart's first option with the measured width already in it" and "renders a bar chart under StrictMode" (formatter undefined in the first option), and the e2e `hel1566-chart-entrance.spec.ts` (the bars grow to 133, drop to 30 and grow again): `red-e2e.txt` "CYCLE 3, RED 1" |
| 16 | the plot-width estimate back to the cycle-2 formulas (inset + name room summed, 0.7 em x name, y name +5) | `barPlotWidth.test.ts`, 8 of 16 cases (59 to 108 px narrower than the real plot): `red-run.txt` block G; and the e2e "beside both axis names" (2 of 8 labels on the hidden-legend panel): `red-e2e.txt` "CYCLE 3, RED 2" |
| 17 | `resyncChartSize` not called on a width-step change | no unit test goes red (the effect is not under a mock); the e2e "every label shows under a 0.5x and a 1.5x dashboard zoom" was red 6 of 6 with the mount gate and without this effect (canvas 496 in a 1040 container, labels thinned) |

| 18 | `resyncChartSize` not called when the chart reports ready (`onChartReady`) | `ChartPanel.barMount.test.tsx` "resizes a canvas whose panel was resized before the chart reported ready" and "resizes by under one 32px step too": `red-run.txt` block H (taken before the fix) |
| 19 | the x/y name width flat at 0.55 em per character (no character classes) | `barPlotWidth.test.ts` "wide letters M and W, both names" (350 against 314) and "@ and %, both names" (367.2 against 350): `red-run.txt` block I; and the e2e "wide letters and capitals" (5 of 8 labels): `red-e2e.txt` "CYCLE 3, RED 3" |

| 20 | the 5-character allowance off (`return untouched` in front of it) | `barCategoryLabels.threshold.test.ts`, 9 of the 10 pairs plus the "only just too narrow" case; and the e2e "every label shows wherever the real plot holds 5 characters" (4 of 4 panels, 299 to 315.5 px, draw 2 of 8): `red-run.txt` block J, `red-e2e.txt` "CYCLE 4, RED 4" |
| 21 | the allowance without the estimate's bound (`mostPlot = plot`) | the same unit file: 9 tests (8 pairs from 278 to 315.5 px and the narrow canvas case) |
| 22 | the hyphen rule (final gate round 1): the head of a split word is pushed without its hyphen (`+ ""`) | `categoryLabelWrap.test.ts` and `barCategoryLabels.test.ts`: 37 of 103 tests fail (the hyphenated-word cases, every list at every limit, the digit/CJK/tiny-limit cases through the shared lines) |
| 23 | the tail rule: `MIN_TAIL_LETTERS` 3 to 1 | the same two files: 13 of 103 fail (the list cases with a tail of 1 or 2 letters, `Automot-`/`ive` and the like) |

Not mutation-checked: "a panel first laid out at width 0 and shown later" and "does not touch a canvas that fits" (both guard behaviour that
already held when written; the first fails if the width step stops following the observer, the second if a resize is made
unconditional, neither was run red).

Plot-width calibration (task: both axis names). Real plot width (`coordinateSystem.getRect().width`, dev server, Chromium, 496px
canvas, 8 endpoint names) against the estimate of `estimatePlotWidth` (canvas - left - right), 24 cases; the estimate is never wider
and at most 52px narrower in each (asserted in `barPlotWidth.test.ts`, which holds the real values):

| case | real | case | real |
| ---- | ---- | ---- | ---- |
| no names | 448 | both names, legend hidden | 330 |
| short y | 448 | both names, left legend | 350.6 |
| y 22 chars | 411 | both names, right legend | 352 |
| y 35 chars | 380 | both names, top legend, y 33 chars | 317.5 |
| x 8 chars | 389 | x name, left legend | 350.6 |
| x 28 chars | 278 | y name, right legend | 373.4 |
| both names (12 and 22 chars) | 330 | opposite-sign stack: no names / both names | 413 / 352 |
| two very long names (28 and 33 chars) | 199.5 | capitals, y / x | 404.5 / 244 |
| capitals both, hidden legend | 311.5 | capitals both, left / right legend | 333.5 |
| `MWMW`/`WMMW` names | 314 | digits both names | 305.5 |
| `@%` names | 350 | | |

Not mutation-checked: the formatter cache (checked by identity in "reuses the formatter on an identical rebuild") and the
9-or-more-category and width-0 passthrough (checked by deep equality with the unchanged build). The e2e specs are
red against main's `frontend/src`, one test per command, verbatim runner output (the ANSI ESC bytes lost): see `red-e2e.txt`.
`red-run.txt` holds the unit runs against main's `buildChartOption.ts`, `chartAppearance.ts`, `appearance.ts` and `panelChart.ts`
(verbatim, except that block B's ANSI codes and source-frame lines are dropped) plus the two mutated-line runs (rows 11 and 12 here).
The `barCategoryLabels` suite on main does not compile and its long error output is not included there.

## Section 7 (D8, AC6): partial writes store no legend (2026-12-17)

Each mutation was applied, the named tests were run and failed, and the line was restored (the final runs are green).

| # | Rule | Mutation | Failing tests |
| - | ---- | -------- | ------------- |
| 13 | `ChartAppearance.Default.legend` is absent | `legend = Some(ChartLegend(show = true, position = "top"))` in `ChartAppearance.scala` | 8 of 17 in `PanelLegendOptionalRoutesSpec`, `PanelLegendSeamSpec`, `PanelAppearanceWireGoldenSpec`: PATCH, PATCH of a second field, updateBatch, `legend: null`, the PATCH seam test, and three goldens |
| 14a | Rollback writes an explicit `null` for an absent `legend`/`chartType` | the `Seq("legend", "chartType")` replaced with an empty `Seq` in `PatchSetApplyRollback.fullChartPatch` ONLY | only the rollback test in `PatchSetLegendlessChartRestoreSpec` (the evaluator's run: `eval6-mutA.txt`) |
| 14b | Undo writes an explicit `null` for an absent `legend`/`chartType` | the same change in `PatchSetUndoInverse.fullChartPatch` ONLY | only the undo test in `PatchSetLegendlessChartRestoreSpec` (`eval6-mutB.txt`) |

Row 14 as first recorded (both builders emptied together, both tests failed) is superseded by 14a and 14b: each builder is failable on its own.
The evaluator's per-builder runs are in `.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/`.
| 15 | helio-mcp completes no legend | `legend: { show: true, position: "top" }` put back into both completion bases (`panels.ts`, `placementAppearance.ts`) | 5 of 14 in `helioApi.placementsAppearance.test.ts` (the three new tests, plus the two existing base-equality tests) |
| 16 | `legend` is not required by the schema | `"legend"` put back into `required` of `panel-appearance.schema.json` | `panelAppearanceLegend.contract.test.ts` "validates against the schema" (Ajv rejects the legend-less fixture) |

Not mutation-checked: `update_panel_appearance` sends the chart as given (a pass-through pin, green before and after), the create
route still requiring `seriesColors`/`tooltip`/`axisLabels` (green before and after: it pins behaviour D8 leaves alone), and the
stored-legend-kept test (green before and after). Red evidence for section 7 is the last block of `red-run.txt`; the pre-commit hook
refused a commit of the red tests on their own (it runs the whole jest suite), so they were committed together with the implementation.
