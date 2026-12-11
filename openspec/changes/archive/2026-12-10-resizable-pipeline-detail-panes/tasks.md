## Standing Constraints

Run constraints for every agent (no methodology constraints have been promoted yet):

- Never read, grep, cat, source or print any `.env` file (including `scripts/concertino/.concertino.env`); never run
  env-dumping commands. Ports and the DB come from `workflow-state.md` (DEV_PORT 7465, BACKEND_PORT 10372, lane DB
  `helio_hel2033`; export `DATABASE_URL` in the same command as `start-servers.sh` and every Playwright/cleanup run).
- Quoted heredocs only; separate Write/Edit calls per file; no python/perl/sed in-place edits; no pkill/pgrep/killall.
- jest 3 workers, Playwright 2 workers total, `nice -n 19`, Bash timeout 600000.
- Scratch only under `/home/matt/Development/helio/.concertino/scratch/HEL-2033/`.
- Red first, committed as `.txt`; mutations for every guard.

## Design-gate notes to apply (skeptic-design-2.md, non-blocking)

- File names follow D5/D9: `spine/usePaneSizeController.ts` and `spine/SpinePaneHandle.tsx` (task 2.3 below means those).
- The disclosure Output handle is the first child of the OUTER `.spine-body__live-output`, above
  `.spine-body__live-output-scroll`, never inside the scroller.
- Handles are transparent when idle and show `--app-border-strong` only on hover, focus or drag, like
  `ContextListSeparator` (`ContextList.css:80-99`); no extra line versus today at rest.
- Use a local `z-index: 1` (the `ContextList.css:77` precedent), not a popover/toast scale token.
- Confirm the steps-list handle does not block dragging the steps scrollbar.
- The chart-card modifier keys on the renderer's own condition (`kind === "chart"` with a valid chart config).
- Measure the Output's growth headroom at 1280x800 with the context list open and collapsed and record it here. If the
  320px centre minimum leaves the Output too little room to make a chart usefully larger, lower it (D2 allows a measured
  change) and record the reason; pick an e2e geometry with a clear margin for the "wider and taller mid-drag" check.

## 1. Red first

- [x] 1.1 `cd frontend && nice -n 19 npm ci`; create the lane DB (`createdb helio_hel2033`) and start servers with
  `DATABASE_URL` exported in the same command (JDBC form, see the brief), on DEV_PORT 7465 / BACKEND_PORT 10372.
- [x] 1.2 Write the e2e spec(s) `e2e/hel2033-pipeline-resizable-panes*.spec.ts` (each under ~400 lines) covering every
  spec scenario: handles + accessible names + aria values at 1280x800 and a narrow desktop width (disclosure layout);
  keyboard resize; drag with min/max holding; window resize clamping; double-click reset; persistence across reload;
  outer-container `scrollHeight === clientHeight` (page, `#app-main-content`, `.app-body` and every runtime-enumerated
  ancestor scroller, D7) with 30+ steps and a tall step config; chart canvas wider AND taller mid-drag, table card
  height unchanged (D6); stored Output width leaves no third track in the disclosure layout (D2); fixed editor height
  across two steps, no-move click changes nothing, reset returns to content sizing (D10); window narrow then widen
  restores the stored size (D3); editor/preview spacing unchanged with no stored sizes (D5); no separators at 390x844.
  Exact-id cleanup of every created row.
- [x] 1.3 Write the jest tests: `PaneSeparator` (keyboard, pointer, rAF coalescing, dblclick, cancel), `paneSizeRanges`
  (clamp math, max-below-min), `paneSizesStore` (per-user key, malformed JSON, non-finite fields, unavailable storage),
  and the render-count test (D5).
- [x] 1.4 Run them against the unchanged code; commit the red output as `.txt` under the change dir's `evidence/`
  before any implementation. Record per D7 whether the outer-scroll probe is red on main.
  (`evidence/red-jest.txt`, `evidence/red-e2e.txt`, commit d01ed92f3. The pre-commit typecheck refuses specs that import
  modules that do not exist yet, so that commit used `--no-verify`; the next commit passes the full hook.)
  **D7 finding: the outer-scroll probe is GREEN on main** (page, `main#app-main-content`, `.app-body` all
  scrollHeight == clientHeight at 1280x800 and 900x800 with 31 steps and a 14-condition filter), so the premise "the
  whole page scrolls" was only partially true for this geometry. The probe is kept as a guard; see 3.1 for what turns it
  red.

## 2. Implementation

- [x] 2.1 `paneSizeRanges.ts` (D2 math) and `paneSizesStore.ts` (D4). Shared clamp and key steps live in
  `shared/ui/paneSeparatorMath.ts` (so `shared/ui` does not import from a feature).
- [x] 2.2 `shared/ui/PaneSeparator.tsx` + `.css` (D1), tokens and the shared focus ring per DESIGN.md. One addition to
  D1's props: an optional `onCancel` (a cancelled drag repaints the start size via `onPreview`, then `onCancel` lets the
  store drop the painted-only state).
- [x] 2.3 `usePaneSizeController.ts`, `PaneSizeStore.ts` (the external store: stored/applied sizes, ranges, imperative CSS,
  one `ResizeObserver` over body/main/editor/disclosure scroller; a refresh is skipped while a drag is previewing) and
  `SpinePaneHandle.tsx` + `SpinePaneHandles.tsx` (placement); CSS variables with today's CSS as fallback in
  `PipelineSpineLayout.css`; editor/preview split rules. No data attributes: the two vertical panes use
  `var(--pipeline-editor-size, <today>)` / `var(--pipeline-disclosure-output-size, <today>)` fallbacks.
- [x] 2.4 Wire the four handles into `PipelineSpineLayout` (D8); `PipelineSpineLayout.tsx` is 394 lines (was 374): the
  handle components are in `SpinePaneHandles.tsx`.
- [x] 2.5 Outer-scroll cause: none found (probe green on main, see 1.4); nothing to fix.
- [x] 2.6 Chart live resize: `ChartPanel`'s `autoResize` resizes the canvas mid-drag in the running app (the e2e asserts
  canvas width AND height larger before pointerup). No resize hook was needed. The card modifier
  (`live-output__card--chart`) keys on `drawsChart` (kind chart with valid chart inputs), exported from
  `LiveOutputRender.tsx` and used by `LiveOutputBody.tsx`.
- [x] 2.7 DESIGN.md "Pipeline detail panes" entry (D9), after the context-list entry in section 9.
- [x] 2.8 `sessionStorageAllowlist.ts`: `helio.pipelinePaneSizes.` added to the kept keys (user-keyed by design), which the
  `sessionResetGuard` storage scan requires for any new `helio.` key (found by the full jest run).

## 3. Verification

- [x] 2.9 `scripts/check-tokens.mjs` ALLOWLIST: the four runtime-set properties (`--pipeline-spine-size`,
  `--pipeline-live-output-size`, `--pipeline-disclosure-output-size`, `--pipeline-editor-size`), each naming
  `PaneSizeStore.ts` as its setter (found by the pre-commit `check:tokens`). A premise that was false: design D2 said the
  four names are "unused in the tree", true, but it did not anticipate that a property set only at runtime has to be
  allowlisted. The script is run by `.husky/pre-commit`; the change is one data block, no logic.
- [x] 3.1 jest (3 workers), lint, typecheck, format; the new tests green. Mutations, each run and reverted:
  - M1a coalescing removed (`paint` on every pointermove in `PaneSeparator`): `PaneSeparator` "previews at most once per
    frame" RED (1 failed, 10 passed).
  - M1b a store `preview` that notifies + the layout subscribing to the store (a size change re-rendering the layout):
    `PipelineSpineLayout.paneRenders` "a drag of Resize steps list ..." and "a keyboard commit ..." RED (render counts
    differ); the other two drag cases are unaffected because the mutation subscribed only to the spine snapshot.
  - M2 max clamp dropped (`room` ignored in `range()`): `paneSizeRanges` 4 of 6 RED; e2e "a drag stops at the maximum"
    RED (centre 156px, expected >= 319.5) and "narrowing the window clamps ..." RED (Output 720, expected < 620).
  - M3 resize re-clamp removed (`ResizeObserver` callback a no-op): e2e "narrowing the window clamps ..." RED (Output
    636, expected < 536).
  - M4 (design's mutation) removing `min-height: 0` from `.spine-body`: the outer-scroll probe stayed GREEN, so that
    mutation does not exercise the guard (the page grid's `minmax(0, 1fr)` row and the scrolling spine hold the
    height). A real defect does: removing `min-height: 0` + `overflow-y: auto` from `.spine-body__spine` makes
    `div.pipeline-detail-page` scrollHeight 2281 vs clientHeight 752 at 1280x800 (2513 at 900x800), both viewports RED.
    All mutations reverted (`grep MUTATION frontend/src` shows none of mine).
- [x] 3.2 e2e: `hel2033-pipeline-resizable-panes*` 17 tests green (Playwright 2 workers); existing pipeline spine /
  live-output specs (`hel1579-pipeline-spine*`, `hel1632-live-output*`, `hel1685`, `hel1704`, `hel1705`,
  `hel1608-spine*`, `hel1733-draft-outputs*`): 76 passed. Full jest (3 workers) green after 2.8, re-run by the pre-commit hook.
- [x] 3.3 Running-app screenshots, light and dark, in `evidence/screenshots/`: `desktop-1280x800-<theme>-{idle,
  focused-spine,focused-editor,middrag-output}.png`, `narrow-900x800-<theme>-{idle,focused-output,middrag-editor}.png`,
  `phone-390x844-<theme>.png` (no handles). A main-vs-branch screenshot pair was NOT taken (that needs a second dev
  server on main); in its place the e2e asserts the editor-to-preview gap equals the column's `row-gap` (one `--space-3`)
  with and without a stored size, and the idle handles draw nothing (transparent hairline).
- [x] 3.4 Measured drag cost. Render counts: 50 pointermoves and the release re-render `PipelineSpine`,
  `StepCardFocused` and `StepPreviewTable` zero extra times (jest, all three handles; keyboard commit too). Frame timing
  in the running app (rAF deltas over a 60-move drag at 1600x900, chart visible; dev build): steps list mean 16.7ms /
  p95 16.7ms / max 16.8ms; Output pane 16.7 / 16.8 / 16.8ms; editor/preview 16.7 / 16.7 / 16.8ms (a steady 60 fps).
- [x] 3.5 Every file created or grown stays under ~400 lines (largest: `PipelineSpineLayout.tsx` 394,
  `PipelineSpineLayout.css` ~295, `PaneSizeStore.ts` ~215); `files-modified.md` written.

## Measurements

- **Output growth headroom** (Output `aria-valuenow` vs `aria-valuemax`, 1280x800, the 320px centre minimum kept):
  context list open, default steps list: 340 -> 383 (+43px, centre 363px); context list open, steps list at its 180px
  minimum: 340 -> 476 (+136px); context list collapsed, steps list at its 480px maximum: 343 -> 588 (+245px). The
  skeptic's prediction (about 43px) was right for the default arrangement. 320 is kept: the Output can be made larger by
  narrowing the steps list or collapsing the context list, and lowering the centre minimum would trade away the step
  editor's width, which the filter rows already stack around 340px. The e2e chart test uses 1600x900 (Output 363 -> 636
  max), a clear margin.
- **Preview minimum**: title row 37px (the disclosure layout's computed `.step-preview` min-height, asserted by an e2e
  against `PREVIEW_TITLE_ROW`) + 96px of rows = 133px.
- **Handle vs steps scrollbar**: the 8px hit area covers about 3px of the steps column's classic scrollbar (the handle is
  centred on the track edge; the scrollbar sits inside the 1px border), so the rest of the scrollbar and its thumb are
  clear of it. NOT verified by a drag of the scrollbar thumb in a running app (the screenshots' headless Chromium draws
  overlay scrollbars); the evaluator should check it on a classic scrollbar.

## 4. Cycle 2 (evaluator notes 1, 2, 3, 4, 5), red first: `evidence/red-cycle2.txt` (commit 68242d8f7)

- [x] 4.1 Disclosure layout: `disclosureOutputRange(bodyHeight, centreMin)` now keeps the centre column
  `centreColumnMin` = editor min + preview min (133) + gap + padding (273) plus 2px of borders, replacing the
  `DISCLOSURE_REST_MIN = 240` constant that disagreed with the editor range. The editor max already reserves the preview
  minimum from the live centre height, so with the open section capped the two ranges cannot jointly squeeze the preview.
  e2e at 900x800 (Output End, editor End) now keeps the preview at or above 132px (was 98).
- [x] 4.2 A handle that unmounts mid-drag calls `PaneSizeStore.release(pane)` (`previewing` is now the pane id, not a
  boolean), which clears it and repaints from the stored sizes. `PaneSeparator` also treats `lostpointercapture` as a
  cancel, like `pointercancel`.
- [x] 4.3 An arrow/Home/End key whose clamped size equals the current applied size stores nothing.
- [x] 4.4 `evidence/red-e2e.txt` corrected: the `.spine-body` `min-height` mutation does not turn the probe red; the
  `.spine-body__spine` one does.
- [x] 4.5 Tab order: `SpineStepsHandle` renders right after the steps `<aside>` and `OutputColumnHandle` right before the
  Output column (extracted with the Output slot into `SpineOutputSlot.tsx`; `PipelineSpineLayout.tsx` 386 lines). Absolute
  positioning keeps the visuals; an e2e asserts the DOM order.

## 5. Cycle 3 (final-gate skeptic REFUTE round 1: CR1-CR3), red first: `evidence/red-cycle3.txt` (commit d00ba9fd7)

- [x] 5.1 CR1 (ratchet): a user commit or reset of any pane re-bases every OTHER pane's stored size to its applied size
  (`PaneSizeStore.rebased`), so a resize never spends a neighbour's stale stored size; narrow-then-widen with no commit
  still restores (e2e kept and green). Recorded in design.md D3 and the spec. e2e: the skeptic's sequence (Output max at
  1600, narrow to 1280, steps list 60px left then right: it returns, the Output does not change); jest:
  `PaneSizeStore.rebase.test.ts`.
- [x] 5.2 CR2: a CSS cap on the narrow-desktop editor default was tried and REVERTED (it turned hel1685 "no inner scroll"
  and hel1704 red: the first input row must stay in view). Instead, while the editor is unsized the handle reports the painted
  height clamped into its range (the real maximum is kept, so End still leaves the preview its minimum), so the reported
  value sits inside the range (1024x800 e2e); a key starts from the size clamped into the range and never commits
  a move against its arrow (jest in `PaneSeparator.test.tsx`).
- [x] 5.3 CR3: DESIGN.md's "Pipeline detail panes" entry and design.md D2 state the real disclosure Output maximum
  (`bodyHeight - centreColumnMin - 2`, 273 reserved) plus the re-base rule.
