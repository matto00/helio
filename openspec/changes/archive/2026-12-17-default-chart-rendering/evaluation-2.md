## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed commit: af9145b16440c66e3a1b2b73a85da46b90ed1ba2, base 1d61c78152dfdd8768f56b3f262e2bcb30a70b08.

### Phase 1: Spec Review — FAIL
Issues:
- evaluation-1 requests 1, 2 and 4 are fixed as written: both reproductions now draw 8 of 8 labels, and the helper retries on null.
- Request 3 is not resolved: the new comment and design.md D3 say the entrance is not replayed. It is, on every load measured (request 1).
- AC2: with both axis names stored, 8 short categories in a half-width, 5-row panel fall back to 2 of 8 labels, although the plot is wide
  enough. The previous commit fitted all 8 (request 2).

### Phase 2: Code Review — FAIL
Gates, fresh on this commit: lint, format:check, typecheck, check:openspec and build pass; jest 1377 (root) and 12869 (frontend) pass.
- The two unproven guards can fail. Measuring only the first series turns the "vs" guard red (8, expected below 8). Not converting
  to percent shares turns the normalized guard red (7, expected 8). I ran both on copies outside the worktree.
- Opposite-sign stack totals and the normalized, "vs" and formatted-value reasoning are correct.
Issues: change requests 1 and 2.

### Phase 3: UI Review — FAIL
- e2e: the two HEL-1566 specs and hel1573 chart entrance, 13 of 13.
- First paint: no thinned labels were seen, at normal speed or 6x CPU slowdown.
- Y-axis name alone, legend hidden: every label is drawn for names of 11 to 39 characters, all capitals, and Japanese. The estimate is never
  too small there. A 60-character name leaves a 299 px plot and falls back to thinning, which the spec allows.
- Opposite-sign stack plus y-axis name, normalized plus y-axis name, stored left or right legend plus x-axis name, and 4-row panels with both
  names: all 8 labels are drawn.
Issues:
- **The bar entrance plays twice.** Bars grow to full height in about 300 ms, drop back, and grow again.

| Build | Chart | Loads | Entrance played twice |
| - | - | - | - |
| Production build of this commit | bar | 5 | 5 |
| Production build of this commit | line | 5 | 0 |
| Dev server | bar | 2 (first load of each panel height, 5 and 4 rows) | 2 |
| Dev server, width read patched to 0 in the browser | bar | 4 | 0 |

The patched rows stand in for main's behaviour; I did not run main itself. In the dev run, two more loads meant to be unpatched look as if
they used the cached patched module (their plot heights match it), so they are not counted.
I missed this in cycle 1; the hook was the same then. hel1573 passes because it does not catch a replay during the first load.

Evidence, in /home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/eval1/:
probe5.spec.ts (production replay), probe4.spec.ts (dev replay and control), probe2.spec.ts (label matrix), m2-combo1-yx.png, m2-combo1-yxr.png

### Overall: FAIL

### Change Requests
1. `frontend/src/features/panels/ui/ChartPanel.tsx` and `useChartCompact.ts`: stop the double entrance.
   Cause: the width is 0 on the first render and is re-read after mount, which changes `option`. echarts-for-react's `componentDidUpdate` then
   calls `setOption` on its TEMPORARY instance, so the chart is drawn and animated there. That delays the temporary instance's `finished`
   event; the instance is then disposed, and the real one plays the entrance again.
   A layout effect will not fix it: a parent's layout effect also runs after the child has created the temporary instance. Either have the width
   before `ReactECharts` mounts (mount it once a bar's width is known, still rendering it where width is always 0, such as jsdom), or hold
   updates back until the chart is ready (`shouldSetOption`). With the second, check that click handlers are not stale: the library captures
   `onEvents` before its wait.
   Add an e2e, red first, that samples bar heights per frame on the first load and fails if they drop back after growing. Correct the hook
   comment and design.md D3.
2. `frontend/src/features/panels/ui/barCategoryLabels.ts`, `applyBarCategoryLabels`: the summed room estimates are too high when both axis names
   are stored. On the 496x194 canvas with 8 endpoint names:
   - y "Response time p95 (ms)", x "API endpoint", legend hidden: 2 of 8 labels. The real plot is 330 px, 41 px a slot, and 6 characters
     fit at 10px.
   - The same y name, x "Endpoint", stored left or right legend: 2 of 8 labels, real plot about 351 px.
   - Unit level: y "Average monthly recurring revenue", x "Endpoint", top legend is also thinned.
   Commit 2cafdb024 fitted the first two cases at 5 characters and the third at 6. The left side adds the grid inset to the name room, but
   the name only needs half its width plus the 4 px outer-bounds margin (measured plot start 73 px, reserved 97). The x name uses 0.7 em a
   character against about 0.55 measured for this font. Take the larger of (inset + value labels) and (margin + half the name), and tighten the
   x-name estimate without making it too small. Add unit and live cases for both names together, with and without a side legend.

### Non-blocking Suggestions
- The comment "Compact charts draw no axis names" (barCategoryLabels.ts, also design.md and a test title) is wrong: a 4-row compact panel does
  draw the stored y-axis name. It only does not need this reservation; all 8 labels were drawn there.
