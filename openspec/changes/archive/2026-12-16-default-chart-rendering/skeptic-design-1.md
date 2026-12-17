## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at d39464a79d32d1399be507091794e45a2d29955f (planning artifacts uncommitted).
Probes: `/home/matt/Development/helio/.concertino/scratch/HEL-1566/skeptic-design/{probe,probe2}.cjs`, run against the
worktree's installed ECharts 6.1.0 in Chromium. They use the same grid/axis options as `buildChartOption`, not the app itself.

### What I verified (with evidence)

- Premise: screenshots `light-bar8`, `light-goalShort`, `light-band` show problems 1, 2, 4 as described. Band label is inside the band.
- D1: no `legend` writer in the web app; `defaultChartAppearance` users are `buildChartOption`, `chartTimePlan`,
  `outputRenderInputs`, `OutputPreviewPane`, `HistoryChart`, `UsageChart` (which sets its own legend). Honouring a stored legend
  is the only reading that satisfies "explicit legend settings are unchanged". Sound.
- D2: pie exemption is sound (its legend names slices). The ordering note matches `buildChartOption.ts`.
- D3 char width: JetBrains Mono / fallback measures 0.600 em. The tooltip header uses the category, not `axisLabel.formatter`.
- D4: with an 11px label, text top is -6.75 px at `grid.top` 8, -2.75 at 12, 3.25 at 18, 5.25 at 20. 20 px is enough, including the
  halo. A horizontal-bar line at the axis maximum is unclipped.
- D3 and `chartShapeSignature`: a formatter closure with changed contents has the same source, so the refresh merges, and the merge
  carries the new function. Crossing 8 -> 9 categories drops keys, changes the signature and replaces. No stale label.

### Verdict: REFUTE

### Change Requests

1. **D3's 4 px gap plus `hideOverlap: true` hides half the labels.** ECharts 6.1's axis default is `textMargin: [0, 3]`
   (`echarts/lib/coord/axisDefault.js`), so `hideOverlap` needs a 6 px gap. Measured with 8 categories, `interval: 0`,
   `hideOverlap: true`, sweeping the canvas width: a gap of 4.0-5.5 px shows 4 of 8 labels, 6.0 px and over shows 8 of 8, at both 12px and
   10px. With `textMargin: [0, 2]` the threshold is 4.0 px. As designed, the "safety net" recreates problem 2. The 32 px
   round-down hides it at exactly 496 px (2 px extra per slot), so the planned e2e can pass while other widths fail. Required:
   state one gap and set a matching explicit `textMargin` (or fit to at least 6 px); add a unit assertion tying the two together; and
   have the e2e check all labels at two or more canvas widths, one of them just above a 32 px step.

2. **D5 changes the value axis range, which the spec forbids, on the default panel size.** `chart-reference-lines` says reserving the
   room "SHALL NOT change the value axis range". D5 lowers the split count from 5 to 4 on every compact chart with a line or a wrapped
   label. Measured on a 496x154 canvas: an axis maximum of 320 or 330 goes from 0-350 to 0-400. It is also unneeded there: 154 px leaves
   about 97 px of plot after both extras, room for 8 labels. Required: subtract the extra room actually taken from the plot height
   `valueAxisSplitCap` uses, and cap only when the default splits no longer fit. Then reword the spec so that a very short canvas, where
   a cap is needed, is not promised an unchanged range. Add a test that a 154 px canvas with a line gets no cap.

3. **The band half of the new `chart-reference-lines` requirement contradicts the existing spec and code.** It requires a band's full label
   "at every panel height, in compact and normal charts". The live spec ("Reference bands render as translucent ranges") and
   `applyReferenceMarks(..., bandLabels = !effectiveCompact)` say band labels SHALL NOT be drawn at 179 px or less, which includes
   the default 4-row panel. No design item changes that. Required: limit the band clause to non-compact charts (lines at every
   height), or design the change.

4. **The D3 slot width ignores the x-axis name.** A panel that stores `axisLabels.x.label` draws the name at the right end of the
   axis, and in normal mode the outer bounds shrink the plot for it. Measured with "Endpoint name": about 11 px lost per slot with 8 categories,
   labels computed to fit overlap, and only 4 of 8 are shown at every width from 440 to 540. (Compact mode did not shrink.) Likewise a stored
   left/right legend leaves ECharts' `15%`/`10%` grid default on that side, which is not a pixel inset. The spec requires every label
   for any 1-8 category bar chart at 496 px. Required: subtract the x-axis name's room and resolve the percentage side in the
   slot computation, or fall back to the automatic labels in those cases and say so in the spec. Add a unit test for each.

### Non-blocking notes

- A fresh formatter closure per build breaks an invariant `useChartEntranceMotion` documents ("an identical option is not re-applied"):
  `fast-deep-equal` reports two closures unequal, so every identical rebuild (the theme tick after mount, for one) calls `setOption`. In a probe, such a
  call 100 ms into a bar entrance restarted the bars from near zero. In the app the theme tick probably lands in the first frame, so I did not
  show a visible replay. Reusing the formatter while the label texts are unchanged avoids it cheaply; run the hel1573 entrance spec with a bar chart.
- D5 also needs the wrapped-label count from D3, so the module must report how many lines it used.
- D6 names the existing 4-row compact and 5/9-row normal modes; plot growth from 4 to 5 rows crosses different insets and fonts, so the spec's "plot height
  grows by the canvas height difference" will not hold exactly. Give a tolerance, or assert the exact difference only for 5 vs 9 rows.
- The chart-appearance requirement drops "the same default the appearance editor pre-fills"; that is right, as there is no such editor.
- `hel1566-repro.spec.ts` is not in the worktree's `e2e/` (task 1.2 implies it); it is in the scratch directory.
- The PR should say plainly that panels created through helio-mcp with any chart appearance keep their legend (D1's consequence).
