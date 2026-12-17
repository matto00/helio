## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at d39464a79d32d1399be507091794e45a2d29955f (planning artifacts uncommitted).
Probe: `/home/matt/Development/helio/.concertino/scratch/HEL-1566/skeptic-design-2/p.cjs`, run against the worktree's ECharts in
Chromium with the grid/axis options `buildChartOption` uses. It is not the app itself.

### What I verified (with evidence)

- `ticket.md` carries the same five acceptance criteria as the Linear issue; each maps to a design item and a task.
- Round 1, request 1 (gap against `textMargin`): fixed in D3 (one constant, `textMargin: [0, 2]`), tasks 3.1 and 5.3. With multi-digit values all 8
  labels are drawn at canvas widths 480, 496, 512 and 513, normal and compact.
- Round 1, request 2 (axis range): fixed in D5 and the spec. `valueAxisSplitCap` at 154 px gives 10 rows, 8 after both extras, so no cap. With no
  extra the formula equals today's cap.
- Round 1, request 3 (band labels): the spec now limits the band clause to where band labels are drawn, matching
  `applyReferenceMarks(..., !effectiveCompact)`.
- Round 1, request 4 (x-axis name, side legend): D3 reserves both. "Endpoint name" costs 96 px in normal mode, the estimate is 124 px,
  and 8 of 8 labels show. The resolved 15% / 10% sides match the measured plot rectangle.
- D1/D2 against `buildChartOption.ts`, `chartOverlayOption.ts`, `chartCompactPass.ts`: the ordering is right. The compact pass reads
  `legend.show` after the overlay step, so a compact overlay legend survives. `outputRenderInputs`, `OutputPreviewPane` and `HistoryChart`
  spread the default and become automatic. `UsageChart` sets its own legend.
- D3 horizontal bars: 8 of 8 shown at 496 px with `lineHeight` 15, at 194 px and 180 px with a legend, and at 154 px compact.
- D4: `widenedAxis` puts every line into the axis data extent, so no line is above the axis maximum.

### Verdict: CONFIRM

### Non-blocking notes

1. **The value-label room is not always "taken high" (D3, Risks).** "Longest value + 1 character" is short when ticks are fractional (data of 1 and 2
   gives "0.5") and when a reference line has more digits than the data (it widens the axis). Reproduced: values 1-2, width
   480, 7-character lines, the gap is 3.5 px and `hideOverlap` drops to 4 of 8 labels. At 496 px the 16 px round-down absorbs that case, so the
   spec's promise holds there. Fix: estimate from the formatted values plus the reference-mark values, with a floor of 3-4 characters, and include
   ECharts' 8 px label-to-axis gap in compact mode. Add a unit case, and an e2e case at a width that is an exact multiple of 32.
2. **A long x-axis name still falls back to thinning.** By the design's arithmetic, at 8 categories and 496 px that starts at names of about 17
   characters. The spec promises every label "including when the panel stores an x-axis name", while its exception speaks of a "canvas
   too narrow". Reword the exception to "a plot too narrow (for example beside a long axis name)".
3. In compact mode the name costs the plot nothing (0 px lost for all three names tried), so reserving its room there shortens or thins labels for no
   reason. Reserve it in normal mode only.
4. State which font size is kept when labels are shortened at both 12px and 10px.
5. Unchanged-path cases that pass `defaultChartAppearance` as a stored appearance lose their explicit legend once the default drops it. Add an explicit
   stored-legend case, so "explicit settings are unchanged" stays tested.
