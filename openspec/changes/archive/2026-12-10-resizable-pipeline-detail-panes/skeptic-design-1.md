## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD fdca1a0760b196cebe39675f5ba0dfd663c4725a (the change dir is untracked; the artifacts were read from the worktree).

### What I verified (with evidence)

- The spawn-cwd guard passed: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/resizable-pipeline-detail-panes/HEL-2033`.
- I read ticket.md, proposal.md, design.md, tasks.md, specs/pipeline-detail-resizable-panes/spec.md and the premise evidence in full.
- AC coverage. Every AC maps to a spec requirement and to tasks:
  - AC1 (four handles, keyboard, label): Requirement 1 and 2, tasks 1.2 and 2.2–2.4.
  - AC2 (outer scrollHeight == clientHeight): Requirement 5, D7, tasks 1.2, 1.4 and 2.5.
  - AC3 (min/max, window clamp): Requirement 3, D2/D3, tasks 1.2/1.3.
  - AC4 (chart larger and live): Requirement 6, D6, task 2.6. See CR3.
  - AC5 (phone): Requirement 8, D8.
  No AC is left uncovered. Nothing in scope goes beyond the ticket.
- No contract delta is needed. The change is frontend only, with no API or schema change. That is correct.
- Live code checked against the design's Context section:
  - `PipelineSpineLayout.tsx` is 374 lines, as claimed.
  - The grid tracks and clamps in `PipelineSpineLayout.css` match D2's description.
  - `THREE_COLUMN_MIN_WIDTH = 960` is in `liveOutput/useThreeColumnLayout.ts`.
  - `ContextListSeparator.tsx` (94 lines) has the contract described. It has no rAF coalescing, which is fine: D1 adds it.
  - The chart path is `LiveOutputRender` → `ChartRenderer` → lazy `ChartPanel` → `ReactECharts autoResize={true}` (ChartPanel.tsx:173). That supports D6's premise, but the design names the wrong layer ("ChartRenderer → echarts-for-react").
  - `state.auth.currentUser` exists (authSlice.ts:29), and the `helio.*` localStorage key convention exists (recentHistoryStore.ts:33).

### Verdict: REFUTE

The plan is close. Four defects need fixing before execution. One is a concrete design error against the live CSS. The other three are gaps where a competent implementer would have to guess.

### Change Requests

1. **`--pipeline-live-output-width` already exists, and D2's scheme for it is wrong.** D2 says every stored size becomes a new custom property set inline on `.spine-body`, read as `var(--x, <today's CSS>)`. That property is already in live use:
   - `PipelineSpineLayout.css:11` declares it as `0px` on `.pipeline-detail-page--spine`.
   - `PipelineSpineLayout.css:83` overrides it to `clamp(340px, 28cqi, 380px)` on `.spine-body[data-live-layout="column"]`.
   - `PipelineSpineLayout.css:35` and `:87` read it as the third grid track.

   This causes two problems:
   - The "fallback = today's CSS" pattern never takes effect for it.
   - Worse, the disclosure rule (`.spine-body[data-live-layout="disclosure"]`) does not override `grid-template-columns`. A stored output width set inline on `.spine-body` therefore leaks into the base rule's third track (`PipelineSpineLayout.css:32-35`) in the disclosure layout. That adds an empty 280–720px column at narrow-desktop widths, for example 1024px with the context list open, or after a window shrink below 960px.

   Required: give the stored or applied width a distinct property, for example `--pipeline-live-output-size`, consumed only inside the `[data-live-layout="column"]` rule, as in `--pipeline-live-output-width: var(--pipeline-live-output-size, clamp(340px, 28cqi, 380px))`. Alternatively, state that the inline property is removed whenever the layout is `disclosure`. Either way, add a test or e2e assertion that the disclosure layout has no third track when an output width is stored. Also audit the other three proposed names against existing properties: they are unused today (grep), but say so in the design.

2. **Where each handle sits in the DOM is unspecified, and the Risks section's mitigation is not true of this grid.** Risks says "the handle sits on the grid gap/border, not inside a scroller". `.spine-body` has no column gap, so the column boundaries are scrollers' own borders:
   - `.spine-body__spine` is `overflow-y: auto` (CSS:42).
   - The column-layout `.spine-body__live-output` is `overflow-y: auto` (CSS:93).

   The `ContextListSeparator` pattern (absolutely positioned, `right: -var(--space-1)`, ContextList.css:69-78) placed inside either of these would scroll with the content and be clipped by the overflow. D5 is also unconcrete about ownership: "a small `SpinePaneHandles` component (or the hook is consumed only by the handles)", and D9 says "possibly". The four handles render in three different places (the spine edge, between `.spine-body__editor` and `StepPreviewTable` inside the flex column with `gap: var(--space-3)`, and the Output edge), so a single `SpinePaneHandles` component cannot render them all without portals.

   Required, in design.md:
   - (a) For each handle, the exact parent element and the positioning: for example, a direct child of `.spine-body` (made `position: relative`) positioned at the track boundary, or explicit separator grid tracks/areas.
   - (b) How the editor/preview handle interacts with the main column's `gap`.
   - (c) Which component owns each handle's committed React state, so that D5's "commit re-renders only the handles" claim is concrete and testable.

3. **The Output chart cannot get taller, and the design does not say so.** `.live-output__card { height: 220px }` (`liveOutput/LiveOutputColumn.css`, the `.live-output__card` rule) fixes the chart's height. Widening the Output pane makes the chart only wider. D6 and the spec are silent on this. The ticket's intent is "so a chart can be made larger", and the AC is "making the Output pane larger also makes its chart larger". Required: decide this explicitly and record it in design.md and the spec, with one of these options:
   - (a) Width-only is the intended meaning. Say so, and keep Requirement 6 measuring width only.
   - (b) The card's height follows the pane, for example aspect-derived or filling the column. State the rule and add it to the e2e.

   An unexamined 720x220 strip is the kind of result the owner would reject at review.

4. **The sizing semantics of the two vertical panes are ambiguous.** Today both are content-sized with a cap:
   - The editor is `flex: 0 1 auto; max-height: 45%` (and `max(45%, 290px)` in disclosure).
   - The disclosure Output section is `max-height: min(30vh, 200px)`.

   For the editor, D2 switches to a fixed `flex: 0 0 var(--pipeline-editor-height)` once a value is stored. For `--pipeline-disclosure-output-height`, D2 never says whether it sets `height` or `max-height`. D2 also says `aria-valuenow` with no stored value "is the pane's measured size". For a short step config that is the content height, so the first ArrowDown converts a content-sized pane into a fixed one.

   Required: state for both vertical panes whether a stored value is a fixed `height` or a cap (`max-height`). State what the first key press or drag commits from a content-sized default. State whether a stored editor height is applied unchanged to every step, including a short-config step, which would then show empty space above the preview. Each must have an acceptance signal in the spec or tasks.

### Non-blocking notes

- D3 reinterprets AC3. "Resizing the window clamps stored sizes back into range" is implemented as clamping the applied size while keeping the stored preference. I accept the rationale: widening again restores the user's choice, and nothing is ever shown out of range. The executor should note it in the e2e (assert the applied and `aria-valuenow` values are clamped, then widen and assert the restore) so the evaluator does not read it as an unmet AC.
- tasks.md opens with an empty `## Standing Constraints` heading. Fill it with the brief's constraints (C1/C2/C3/C8/C13, timeouts, ports) or remove it.
- D6 should name the real resize mechanism: `ChartPanel` passes `autoResize={true}` to `echarts-for-react`, not `ChartRenderer` directly. The chart sits behind `React.lazy` (ChartRenderer.tsx:22), so the mid-drag e2e must wait for the canvas before it measures.
- D7: name the concrete ancestor scroll containers (the app shell's main region) in tasks 1.2, so the "every ancestor" probe has a fixed, reviewable list rather than "e.g.".
- With a stored spine width, the spine keeps its named `spine-column` container query (PipelineSpineLayout.css:47), so row compaction keeps working at any width. No action is needed, but this is worth a screenshot at the 180px minimum.
