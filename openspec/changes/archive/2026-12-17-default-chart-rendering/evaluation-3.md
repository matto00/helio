## Evaluation Report — Cycle 3 (evaluation-3.md)

Commit `b951d6f1c6fcb33909a0175ce12d33179651304b`, base `a0e7e124df8e54560bcf19774605bf895de66bfa` (resolved live).

Both cycle-2 defects are fixed in the cases I reported. One spec divergence remains: with ordinary, slightly longer axis names, an
8-category bar chart still draws 2 of 8 labels on plots that have room for all 8.

### Phase 1: Spec Review — FAIL

Issues:

1. **Eight-category charts are thinned on plots wide enough for 5 characters per label.** The requirement "A bar chart with up to 8
   categories shows every category label" says every category SHALL have a label at the half-width size, "including when the panel stores
   an x-axis name, a y-axis name ... or a legend on the left or right". Its exception covers only "a plot too narrow for 5 characters
   per label". Five 10 px characters plus the 4 px gap need 8 x 34 = 272 px. Measured on the live dashboard (1440x720, 496x194 canvas,
   hidden legend, same 8 endpoints):

   | x name | y name | real plot px | drawn | drawn when forced to 5 characters |
   | ------ | ------ | ------------ | ----- | --------------------------------- |
   | Product category | Revenue (USD) | 327.5 | 8/8 | 8/8 |
   | Department | Headcount at end of quarter | 321.5 | 8/8 | 8/8 |
   | Acquisition channel | Revenue (USD) | 315.5 | **2/8** | 8/8 |
   | MWMW MWMW | WMMW WMMW WMMW | 314 | **2/8** | 8/8 |
   | Customer segment name | none | 299 | **2/8** | 8/8 |
   | Marketing channel | Monthly revenue (USD) | 298 | **2/8** | 8/8 |
   | Sales region | Average monthly recurring revenue | 297.5 | **2/8** | 8/8 |
   | Customer segment | Response time p95 (ms) | 296 | **2/8** | 8/8 |
   | Acquisition channel | Response time p95 (ms) | 291 | **2/8** | 8/8 |
   | Customer acquisition source | Revenue | 278 | **2/8** | 8/8 |
   | API endpoint (checkout flow) | none | 278 | **2/8** | 8/8 |

   "Forced" is the same live chart after `setOption` with the branch's own label settings and `wrapCategoryLabel(name, 5, 2)`: no label
   overlapped or left the canvas. These panels are therefore not covered by the exception, and eight of the nine failing pairs are
   ordinary names. Cause: `applyBarCategoryLabels` compares the *estimated* plot with the 5-character minimum. By design the estimate is
   up to 52 px too narrow, and the canvas width is also rounded down to 480. So real plots from 272 px to at least 315 px can be
   rejected.
   Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/eval1/eval3-label-probe.txt`
   and `eval3-thinned-acquisition-channel.png` beside it.

2. **The weakened live assertion hides this.** `e2e/hel1566-chart-labels-edge.spec.ts` (the wide-letters/capitals test) says the first panel's names
   "leave too little room to fit eight labels (under 5 characters a line)". That is untrue: its real plot is 314 px (the value recorded in
   `barPlotWidth.test.ts`), 35 px a label, and all 8 labels draw when fitted. The `else` branch accepts any untouched chart without
   checking the plot width, so it would pass for every row marked 2/8 above.

How this weighs against the ticket: with no stored axis names (the default rendering) AC2 is met, and the thinned panels use ECharts'
own thinning as before this change. I found no regression there. The failure is against this change's own spec.

Everything else in this phase passes: AC1, AC3, AC4 and AC5 are unchanged from my cycle 1 and 2 checks, the tests for them pass again,
there is no scope creep, and the merge of main brought documentation only.

### Phase 2: Code Review — PASS (one test defect, listed under Phase 1 item 2)

Gates run by me on this commit, in this worktree: lint, format:check, typecheck, check:openspec and the production build pass; jest 1377 root and
12908 frontend tests pass. No backend files changed. The new code is typed and commented with reasons, and the three main source files are 108 to 298 lines.

### Phase 3: UI Review — PASS except the label issue above

- **E2E:** 87 of 87 pass (the three HEL-1566 specs, hel1573, and the chart specs hel572, 1277, 1304, 1305, 1306, 1311, 1350, 1351, 1398, 1444).
- **Entrance plays once, production build.** `frontend/dist` was served on the dev port and every frame sampled; a fall below 80% of the
  peak counts as a replay. There were 0 replays in: 7 page loads (bar at 5 rows, bar at 4 rows, line); 3 dashboard switches; fullscreen opened twice
  for each of the three charts; the editor preview opened 3 times each for bar and line. First paint at 1x and 6x CPU slowdown never
  showed thinned labels or a second growth.
- **`resyncChartSize`:** on an undisturbed load canvas and container matched in every sampled frame, so it had nothing to resize. With the
  viewport changed to 1424 or 1100 px at 0, 30, 80, 150, 300 and 600 ms after the chart container appeared, the final canvas always
  matched its container and no entrance replayed. I did not reproduce the original mismatch with the fix removed; that rests on the
  executor's red runs and unit tests.
- **My three failing cycle-2 cases** now draw 8 of 8 (plots of 330, 351 and 352 px), as does the rest of my earlier matrix except one
  60-character y name alone (299 px plot, 2 of 8), which is the same defect.
- **The estimate was never too wide:** every chart the fit touched drew all 8 labels, apart and inside the canvas.
- **Hidden panels:** charts loaded under `display: none` and then shown get the right size and fitted labels; bars appear at full
  height without an entrance.
- **Click selection:** clicking a bar opens Inspect on the right category, in the grid and in fullscreen.
- **Refresh:** bars do not collapse after a data change (the hel1573 entrance spec).
- **Type switch:** checked by the unit test only (one mount, no unmount), not in the browser.
- **Mount gate:** layout shifts on load were 0.0009 in total, both from the command and tab bars, none from a chart.
- No page errors in the resize, click and hidden-panel runs.

### Overall: FAIL

### Change Requests

1. `frontend/src/features/panels/ui/barCategoryLabels.ts`, `applyBarCategoryLabels` (`if (chosen.shortened && chosen.perLine < MIN_CHARS_PER_LINE) return untouched;`):
   do not reject a chart only because the conservative estimate falls below 5 characters. When the 10 px fit gives fewer than 5 characters but the
   estimate plus its known error (the 52 px bound and the width-step remainder) could hold 272 px for 8 categories, fit at
   exactly 5 characters. `hideOverlap` stays on, so a plot that really is too narrow still thins, which the spec allows. I have not
   tested how that looks below 272 px; check it. Alternatively, make the estimate accurate enough at this threshold.
2. `e2e/hel1566-chart-labels-edge.spec.ts`, the wide-letters test: correct the comment and replace the `fitted`/`else` branch with a condition on the
   measured plot. If `grid.w / 8 - 4 >= 30`, require all 8 labels. Add at least "Acquisition channel" + "Revenue (USD)" (315.5 px) and
   "Customer segment name" alone (299 px).
3. Add the same names to the unit tests so the threshold is covered there, and update design.md D3 to match.

### Non-blocking Suggestions

- The `resyncChartSize` comment in `useChartCompact.ts` says it is called when the width step changes; it is also called when the chart reports ready.
- `readEntrance` returns `instances`, which no assertion uses.

### Critical Path

This is the last cycle (3 of 3). One narrow defect blocks a pass: change request 1, with change request 2 so the test can see it. The animation, sizing,
legend, reference-line and plot-height work all hold.

Options for the human:

- **Recommended: one extra round limited to change requests 1 to 3.** The defect is named and measured, and the change is confined to one
  threshold and its tests.
- **Accept as is.** The default rendering and the ticket's AC2 are met, and nothing is worse than before. The spec text must then
  say that charts with longer axis names may be thinned even where 5 characters would fit, and the untrue test comment must be corrected.
