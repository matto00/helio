## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 2cafdb024302a6ef4da1b13bd673d4ee595f84e6, base 1d61c78152dfdd8768f56b3f262e2bcb30a70b08.

### Phase 1: Spec Review — FAIL
Issues:
- AC2 and the spec's "every category SHALL have a label at the half-width panel size" fail in two ordinary cases
  (496x194 canvas, 5 rows, 8 short endpoint names), both reproduced live. One label in the middle is missing:
  1. Stacked bars with values of opposite sign (`in` 1000000, `out` -1000000): "GET /dashboards" is not drawn (7 of 8).
  2. A stored y-axis name of 22 characters, "Response time p95 (ms)", legend hidden: "GET /dashboards" is not drawn (7 of 8).
     With a 33-character y-axis name, two labels are missing (6 of 8). A 7-character name is fine.
- design.md D3 ("The first measurement happens in a layout effect") no longer describes the code (`useSyncExternalStore`).
- AC1, AC3, AC4, AC5: met. Stored legends, "vs" overlay, pie and multi-series legends are unchanged.
- Unchanged-path guard: the JSON snapshot is untouched. The two expected-option adjustments are no wider than files-modified.md says.
- Red evidence: adequate and truthful. It states that problem 3 is guard-only, that the 5-row Goal test passed on main, and that the
  barCategoryLabels suite does not compile on main. Problem 2's red is the e2e run.

### Phase 2: Code Review — FAIL
Gates, run fresh in the worktree: lint, format:check, typecheck, check:openspec, build all pass; jest 134 suites / 1377 tests (root) and
1260 suites / 12863 tests (frontend) pass.
Issues: change requests 1 to 4 below. File sizes are fine (buildChartOption.ts 392 lines, every other touched source file lower).
`useMeasuredChartWidthStep`, driven in Chromium against the dev server: correct after enabled -> disabled -> enabled while mounted, it observes
again after the toggle, and a 64 px drag in 64 frames renders twice. The wrapper is always in ChartPanel's first commit, so an empty or loading
state first only mounts ChartPanel later.

### Phase 3: UI Review — FAIL
Checked live on port 6998, light and dark:
- Grid, fullscreen detail, Output editor preview and public viewer (1440 and 390x844) agree: no legend on single series, all five endpoint
  labels, Goal label inside the canvas; multi-series and pie keep their legend.
- Label edges that pass: numeric categories, CJK (wrap and spacing; this machine has no CJK font, so glyphs are boxes), "(blank)" group,
  negative values, normalized stacking, band plus line at the axis maximum, zoom 0.5x and 1.5x.
- e2e: the 2 new specs 10 of 10; hel1277, 1304, 1305, 1306, 1311, 1351, 1573 (chart entrance) 32 of 32; hel1350, 1398, 1444, 572 28 of 28.
- Page errors seen came from my probe's init script on about:blank, plus 401/404 resource loads whose source I did not trace.
Issues: the two missing-label cases above.

Evidence:
- /home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/eval1/a-mix8.png
- /home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/eval1/c-yname1.png
- /home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/eval1/probe.spec.ts

### Overall: FAIL

### Change Requests
1. `frontend/src/features/panels/ui/barCategoryLabels.ts`, `longestValueChars`: for stacked series it measures only the net total per
   category, so opposite signs cancel (1000000 and -1000000 give "0") and the reserved value-label room is too small. ECharts stacks positive
   and negative values separately: total them separately and measure both. Add a unit test (red first) with opposite-sign stacks, and a live
   check with 8 categories.
2. `frontend/src/features/panels/ui/barCategoryLabels.ts`, `applyBarCategoryLabels`: a y-axis name is ignored. ECharts centres it over the
   axis, and in normal mode the outer bounds push the plot right when half the name is wider than the value labels (measured grid x: 36 px
   with a 7-character name, 73 px with 22, 107 px with 33). Reserve the larger of the value-label room and half the estimated name width,
   normal mode only. Add a unit test (red first) and a live check, and say in the spec that a stored y-axis name is covered.
3. `frontend/src/features/panels/ui/useChartCompact.ts`, the `useMeasuredChartWidthStep` comment, and design.md D3: "React re-reads the width
   right after mounting and before paint" is not guaranteed. In the installed react-dom 19.3.1 the mount-time re-check
   (`updateStoreInstance`) is a passive effect. Either state the real reason (echarts-for-react first applies the option after its temporary
   instance's `finished` event) after confirming it, or measure in a layout effect. Make design.md match.
4. `e2e/support/hel1566-chart-defaults.ts`, `measure`/`settled`: `withChart` returns null when the canvas it found belongs to
   echarts-for-react's temporary instance, and `measure` then throws "Cannot read properties of null (reading 'texts')". This happened once
   in my probe, which calls the same helper right after the canvas appears, as the new specs do. Retry on null within a bound.

### Non-blocking Suggestions
- files-modified.md omits `sessionModuleStateAllowlistApp.ts` and `buildChartOption.valueAxisCap.test.ts`, and gives 397 lines for
  `buildChartOption.ts` (it is 392).
- `e2e/hel1566-chart-labels-edge.spec.ts`: the comment says "a 64px sweep", the loop sweeps 1300 to 1500.
