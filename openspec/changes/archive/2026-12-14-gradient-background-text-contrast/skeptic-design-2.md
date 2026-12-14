## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `bd4fff4198f59098fc67044ff08a6b73b879df09`. The change dir is untracked. I read ticket.md, proposal.md,
design.md, tasks.md, specs/dashboard-backgrounds/spec.md, skeptic-design-1.md and the driver brief. I checked each claim
against the code. No servers were started.

### What I verified (with evidence)

**Round-1 CR1 (refresh line board): resolved.**
- `DashboardRefreshLine.tsx` returns `null` when there is no fact and no pipeline-fed panel. When there is no fact but
  the board is pipeline-fed, it renders `data-reserved="true"` with an empty, `aria-hidden` text span.
- `seedBoard` (`e2e/support/hel2029-backgrounds.ts:82-83`) runs the pipeline before the panels are created, so a fact
  exists.
- D5 now names the pipeline-fed `seedBoard` board for the phone tests. It waits for a non-empty
  `.dashboard-refresh-line__text` with no `data-reserved`. That is correct.

**Round-1 CR2 (padding specificity): resolved, and the new argument holds.**
- `[data-dashboard-canvas] .dashboard-refresh-line` is (0,2,0). `.panel-list[style*=…] .dashboard-refresh-line` is
  (0,3,0).
- The padding candidates are:
  - plate body: canvas branch (0,2,0), grid branch (0,3,0);
  - later override: canvas branch (0,2,0), grid branch (0,3,0).
- How each case resolves:
  - Grid-only: only the grid branches match. Both are (0,3,0), so the later override wins.
  - Canvas-only: only the canvas branches match. Both are (0,2,0), so the later override wins.
  - Colour + grid: all four match. The top specificity is (0,3,0), and the later override wins that tie.
- `gridOverride` is written only in the `else` branch of `resolveDashboardCanvas` (`dashboardCanvas.ts`).
  `useDashboardCanvasStyle.ts:76-79` writes the inline property only when that value is defined, and
  `resolveDashboardGridBackground` returns `undefined` for `transparent`. So a colour + grid cell does carry the
  attribute.
- Mutation 4 is observable. The slot is `height: calc(var(--text-xs) * 1.6)` (`DashboardMetaRow.css:108-118`), about
  19.2 px. Under either box-sizing, 12 px + 12 px of vertical padding makes the box at least 24 px.

**Round-1 CR3 (regions): mostly resolved.**
- Chip row: the active chip is measured against its own fill, and an inactive chip exists because the user has a second
  dashboard.
- Refresh line: the region runs from the end of the text Range to the button. At 390 px it is about 15 rows by well
  over 100 px, which clears the 200 px minimum with margin.
- Cross-filter: the top band runs from the border to `--space-2`. The indicator is about 36 px tall, so the band sits
  close to the text.
- Empty state: see CR1 below.

**Round-1 CR4 and CR5: addressed.**
- `hel2083-image-plates` and `hel2083-image-readability` are now in D5 and task 3.2.
- `expectPlate` (`hel2083-image-plates.spec.ts:56-82`) still holds after D1. The `background: var(--app-bg)` shorthand
  already resets `background-image` once the fill-layer line is dropped.
- D5 now has a file split, a matrix, a budget and a runtime. The median shard weight is 53 s (`e2e/shard-weights.tsv`,
  266 rows).

**Other checks.**
- D1 corrected the fill-layer rationale.
- The rejected scrim-gate option is recorded, and the Risks section names the change to the empty-state padding.
- DESIGN.md:73-78 has the two "image canvases" sentences D3 rewrites.
- The cross-filter path exists in `hel2083-image-tinted-rows.spec.ts:94-132` (pie, `clickPieChart`, Inspect,
  `Filter by day = …`, "Clear cross-filter").
- The authored worst case is `to-bottom` (`hel2103-banner.ts:72-76`). Dusk, Slate and Lagoon are `to-bottom` too
  (`theme.ts:78-84`).

### Verdict: REFUTE

### Change Requests

1. **The empty-state region does not sample what sits behind the text, so its before-figures and the choice of the
   "two strongest presets" are measured in the wrong place.**
   - The geometry:
     - `.ui-empty-state--main` is `min-height: 320px`, `justify-content: center`, `gap: --space-4`, with a 64 px icon
       wrap above the title (`EmptyState.css:10-26`).
     - So the title sits roughly 100-150 px below the box top.
     - D5's region is y = top + 2 to top + 10.
   - What goes wrong on a vertical gradient (the black-to-white worst case is `to-bottom`, and so are Dusk, Slate and
     Lagoon):
     - Before the fix, that band is a different colour from the pixels behind the title and body, by roughly
       255 × 120 / 900 ≈ 30-40 levels on black-to-white.
     - The recorded before-figure can therefore pass where the text actually fails. Example: dark-theme muted text
       against the near-black top band, when the real backdrop is a mid grey.
     - Task 1.3 picks the committed presets from these figures. The AC also requires a faithful "before" measurement.
   - The 8-row band is also a weak mutation-1 detector. A 900 px `to-bottom` black-to-white gradient changes by about
     2.3 levels over 8 rows, which sits right on the `max − min ≤ 2` uniformity threshold. In the dark theme the
     contrast check against a near-black band passes, so detection there rests on a borderline spread.
   - Revise D5's empty-state region to one that covers the text's own vertical span and exists both before and after
     the fix. Either of these works:
     - a full-height side strip: x = left + radius + 2 to left + radius + 12, y = top + radius to bottom − radius;
     - bands beside the title and body Range boxes, at their own y, left and right of the text, inside the box.
   - Give a minimum pixel count for whichever is chosen. After the fix both regions are plate pixels, so the
     uniformity assertion still proves the fix by construction.

2. **The phone budget's stated fallback cannot reduce per-user load, and 8 cells per test probably exceeds the 90
   target.**
   - My estimate, from code and prior measurements. It is not measured here, because no servers were started.
     - `hel2103-gradient-error-banner.spec.ts` peaked at 51 requests per user, with 6-7 cells and the panel list
       mocked to fail, so no panel or Output data loaded.
     - A pipeline-fed dashboard load also fetches Output rows per panel, Output and pipeline meta, and panel-status.
       HEL-1579 measured 13 `/api` requests per full pipeline-page load
       (`archive/2026-10-18-bound-hel1579-spec-request-volume/measurements.md:25`).
     - Per phone test: setup is about 14 (login, `seedBoard`'s ~10 calls, the second dashboard), plus 8 PATCHes, plus
       8 loads × about 12-13. That is roughly 115-125 requests inside about 60 s, against the 120 limit.
   - D5's fallback, "or 4 if split by theme and surface", does not help. Each surface test would still reload all 8
     cells under its own user, so the per-user count stays the same.
   - Revise D5 so that a split partitions the CELLS per user. For example, per theme:
     - test A: `default`, black-to-white and the two presets;
     - test B: `grain`, `#ff2d6f`, grid-only and colour + grid.

     That is at most about 5 loads per user. Alternatively, cite and use the HEL-2093 test-only rate-limit reset hook
     (`archive/2026-12-13-cut-e2e-leg-cost`), with its constraints read first.
   - Whichever is chosen, say which, and keep "record the measured count; a 429 is a finding".

### Non-blocking notes

- **Grid-only empty state and cross-filter are not asserted.** The spec delta says a grid-only dashboard plates "these
  surfaces and the panel-list error banner", but the committed spec asserts grid-only only on the banner and the phone
  surfaces. Mutation 3 removes every grid branch at once, so it goes red. Deleting only the empty-state grid branch
  would pass. Consider adding the grid-only cell to the empty-state test (7 cells), or narrow the spec wording.
- **Chip-row region width.**
  - `seedBoard` names the dashboard `hel2029 <label>`.
  - The region needs at least 500 px. At 8 rows that is about 63 px of free row to the right of the last chip.
  - Keep both dashboard names short (for example a one-letter label), or the pixel-count guard will fail. It fails
    loudly, not falsely.
- **Cross-filter band.** The band is 4 rows, about 10-20 px above the text. On a vertical gradient the drift before the
  fix is a few levels, which is acceptable. Note it in `measurements.md`.
- **Root-cause probe.** `workflow-state.md` still says `TICKET_TYPE: feature`. Task 1.3 is the bug's root-cause probe,
  as round 1 noted.
