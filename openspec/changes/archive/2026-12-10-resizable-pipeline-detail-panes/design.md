## Context

The desktop pipeline detail page is `PipelineSpineLayout` (`frontend/src/features/pipelines/ui/spine/`). Its body is
the CSS grid `.spine-body` with areas `spine main live-output` and no column gap:

- spine column `clamp(180px, max(34cqi, min(240px, 100cqi - 320px)), 340px)` (two-column) or
  `clamp(220px, 28cqi, 340px)` (three-column). `.spine-body__spine` is itself a scroller (`overflow-y: auto`) and the
  named `spine-column` size container;
- the live Output column: the existing custom property `--pipeline-live-output-width` is declared `0px` on
  `.pipeline-detail-page--spine` (CSS:11), overridden to `clamp(340px, 28cqi, 380px)` on
  `.spine-body[data-live-layout="column"]` (CSS:83) and read as the third grid track by the base rule (CSS:35) and the
  column rule (CSS:87). The column layout applies when the body is at least `THREE_COLUMN_MIN_WIDTH` (960px,
  `liveOutput/useThreeColumnLayout.ts`); there `.spine-body__live-output` scrolls (`overflow-y: auto`). Below it
  (`data-live-layout="disclosure"`, e.g. 1024px with the context list open) the Output is a collapsible section under
  the centre column, `max-height: min(30vh, 200px)`, scrolling; the disclosure rule does NOT override
  `grid-template-columns`;
- the centre column `.spine-body__main` is a non-scrolling flex column with `gap: var(--space-3)`, stacking
  `.spine-body__editor` (`flex: 0 1 auto; max-height: 45%`, or `max(45%, 290px)` in disclosure; scrolls) over
  `StepPreviewTable`;
- the Output card `.live-output__card { height: 220px }` (`liveOutput/LiveOutputColumn.css`); a chart inside it is
  `LiveOutputRender` -> `ChartRenderer` -> lazy `ChartPanel` -> `ReactECharts autoResize={true}` (ChartPanel.tsx:173).

The phone layout is a separate component (`mobile/PipelineMobileLayout`, chosen by `useIsPhoneShell`).

An accessible splitter already exists: `app/shell/ContextListSeparator.tsx` (DESIGN.md "Context list"). No splitter
dependency is in `frontend/package.json`, and none is added. `PipelineSpineLayout.tsx` is 374 lines.

## Goals / Non-Goals

Goals: every ticket acceptance criterion; no per-pointer-move React re-render of the editor, list or preview; red-first
proof in the running app (both themes, 1280x800, a narrow desktop width that uses the disclosure layout, 390x844).

Non-goals: server-side persistence; refactoring `ContextListSeparator`; collapsing panes; changing the phone layout or
the 960px threshold; a new npm dependency; resizing Output cards that are not charts.

## Decisions

### D1. A shared `PaneSeparator` primitive, modelled on `ContextListSeparator`

New `frontend/src/shared/ui/PaneSeparator.tsx` (+ `.css`): a WAI-ARIA window splitter with props
`orientation: "vertical" | "horizontal"` (the separator's own orientation: a vertical bar resizes widths), `label`,
`controlsId`, `value`, `min`, `max`, `direction: 1 | -1` (whether moving the handle right/down grows the controlled
pane: the Output handles sit on the Output's leading edge, so they are `-1`), `getStartValue()` (the pane's current
applied or measured size, read at drag/key start), `onPreview(px)`, `onCommit(px)`, `onReset()`. Behaviour:

- `role="separator"`, `aria-orientation`, `aria-label`, `aria-controls`, `aria-valuenow/min/max` (rounded px),
  `tabIndex=0`, shared focus ring; an 8px hit area centred on a 1px hairline drawn with `--app-border-subtle`, hover
  and drag colour per DESIGN.md tokens.
- Keyboard: the arrows on the handle's axis (Left/Right for a vertical bar, Up/Down for a horizontal bar) move the HANDLE
  16px in the arrow's direction (64px with Shift); the pane changes by `direction * delta` from `getStartValue()`.
  Home/End set the pane to `min`/`max`. Each key commits immediately (`onCommit`); no Enter/collapse behaviour.
- Pointer: `pointerdown` (primary button) captures the pointer and records `getStartValue()`; `pointermove` computes
  the clamped size and calls `onPreview`, coalesced to one call per animation frame; `pointerup` calls `onCommit` once
  (only if the pointer moved); `pointercancel` restores the start size via `onPreview` and commits nothing.
- `dblclick` calls `onReset`.
- `aria-valuenow` is updated imperatively during a drag, without a React render.

Why not reuse `ContextListSeparator`: it is hard-wired to the context-list layout hook, Enter/double-click collapse and
one axis. Why not a dependency (`react-resizable-panels` etc.): the behaviour is ~100 lines already proven in-tree and
DESIGN.md already specifies this splitter contract.

### D2. Panes, ranges and CSS custom properties

All sizes are CSS pixels. `min` is fixed; `max` is derived from the live measured body so other panes keep their
minimum. If a max falls below its min (a tiny window), the min wins.

| Pane (layout) | Min | Max | Default (no stored value) |
| --- | --- | --- | --- |
| Steps list (both) | 180 | `min(480, bodyWidth - outputWidth - 320)` (outputWidth 0 in disclosure) | today's CSS clamp |
| Output (column) | 280 | `min(720, bodyWidth - spineWidth - 320)` | today's `clamp(340px, 28cqi, 380px)` |
| Output section (disclosure, open) | 120 | `bodyHeight - centreColumnMin - 2` (centreColumnMin = editor min 96 + preview min 133 + gap + padding = 273; cycle 2 replaced the first design's `bodyHeight - 240`) | today's content-sized, `min(30vh, 200px)` cap |
| Step editor (both, a step selected) | 96 | `mainHeight - previewMin - var(--space-3)` | today's content-sized, 45% / `max(45%, 290px)` cap |

`previewMin` = the HEL-1704 title row (`calc(1px + 2 * var(--space-2) + 1lh)`) plus 96px of rows; the executor
measures it in the running app and records the number in tasks.md. The numbers 180/280/320/480/720/96/120/240 are
self-approved defaults; the executor may adjust one only with a measured reason recorded in tasks.md.

New custom properties, each set inline on the `.spine-body` element ONLY when the user has a stored value, and each
consumed only by the layout rule it belongs to (all four names are unused in the tree today: `grep -rn` over
`frontend/src` for each returns nothing):

- `--pipeline-spine-size`: the spine track in both layouts, `var(--pipeline-spine-size, <that layout's clamp>)`.
- `--pipeline-live-output-size`: read ONLY inside the column rule:
  `--pipeline-live-output-width: var(--pipeline-live-output-size, clamp(340px, 28cqi, 380px))`. The existing
  `--pipeline-live-output-width` keeps its role (the third track; `0px` outside the column rule), so a stored Output
  width can never create a third track in the disclosure layout. An e2e asserts that with a stored Output width the
  disclosure layout's computed `grid-template-columns` has two tracks (or a `0px` third track) and the centre column
  fills the rest.
- `--pipeline-disclosure-output-size`: read ONLY inside the disclosure rule, as `height` (see D10).
- `--pipeline-editor-size`: read ONLY by `.spine-body__editor`, as a fixed `flex: 0 0 <size>` with `max-height: none`
  (see D10).

The applied value written is always the clamped one (D3). With no stored value no property is written and the CSS is
exactly today's, so a user who never drags sees no change.

### D3. Window resize clamps the applied size; the stored preference is kept

A `ResizeObserver` on `.spine-body` (and on `.spine-body__main` for the editor split) recomputes every pane's applied
size as `clamp(stored, min, maxNow)` and rewrites the property imperatively, so a narrower window immediately pulls
every pane into range, and updates the handles' `aria-valuenow`/`aria-valuemax`. The STORED value is not rewritten by a
window resize: widening again restores the user's chosen size. A drag/key commit stores the clamped value. The e2e
asserts both halves: applied and `aria-valuenow` clamped after narrowing, the original size back after widening.

Cycle 3 amendment (final-gate skeptic CR1, self-approved): keeping a stale stored size ratcheted. After a shrink the
Output (stored 636, applied 383) still chased 636, so a user drag of the steps list locked it (`valuenow == valuemax`)
and the Output grew into every pixel freed. Rule: on any user commit (drag end, key, reset) of a pane, every OTHER
pane's stored size is re-based to its currently applied size (`PaneSizeStore.rebased`), when it differs. A narrow then
widen with no intervening commit still restores the stored size. CR2: capping the editor's narrow-desktop default `max(45%, 290px)` in CSS
broke HEL-1685/HEL-1704 (the first input row must stay in view), so instead, while the editor is unsized, the handle
is applied at its PAINTED height (`PaneSizeStore.settle`; neighbour range math therefore always sees what is on
screen, which also fixes an unsized Output wider than a shrunk window leaves room for squeezing the centre column) and
the handle reports it as `aria-valuenow` with `aria-valuemax = max(rangeMax, painted)` (`SpinePaneHandle`). Drags and
keys start from the painted size. A growing move leaves such a pane at its painted size; the first shrinking pixel or
key lands inside the range (at the real range maximum, `rangeMax`) and then follows the pointer, so a pointer or key
never moves the pane against its direction and no frame is painted outside `[min, rangeMax]` (the untouched unsized
default aside). A drag paints exactly what it commits, and `commit` stores a value clamped to the range (what
`settle` applies), so a release never snaps. End jumps to the real range maximum. The handle itself sets
`user-select: none`, so a double-click reset leaves no text selection that would turn the next press into a native drag
and a `pointercancel`. The preview may sit under its 133px minimum
in that unsized default only (down to its title row), as before this ticket.

### D4. Persistence: localStorage per user

`spine/paneSizesStore.ts`: key `helio.pipelinePaneSizes.<userId>` (user id from `state.auth.currentUser.id`), value JSON
`{ spineWidth?, outputWidth?, disclosureOutputHeight?, editorHeight? }`, one set for every pipeline. Read once on mount;
each field validated (finite number, else dropped); a JSON parse error or unavailable storage reads as `{}`. Writes
only on commit (drag end, key press, reset), never per pointer move; reset deletes the field. No user id means no read
and no write.

### D5. Handle placement and state ownership

Placement (none inside a scroller):

- **Steps-list handle and column Output handle**: direct children of `.spine-body`, which becomes
  `position: relative`. Each is absolutely positioned `top: 0; bottom: 0`, centred on its track boundary. The boundary
  is computed from the same expressions as the tracks: the spine track expression moves into one property
  `--pipeline-spine-track` (defined per layout rule, `var(--pipeline-spine-size, <clamp>)`), used by both
  `grid-template-columns` and the handle's `left: calc(var(--pipeline-spine-track) - 4px)`; the Output handle uses
  `right: calc(var(--pipeline-live-output-width) - 4px)` and renders only in the column layout. `cqi` in these
  expressions resolves against the page container exactly as the tracks do, since the handles are children of
  `.spine-body` like the track definitions' consumer. The handles sit above the columns (`z-index` from the existing
  scale) and never scroll.
- **Editor/preview handle**: a flex item in `.spine-body__main` (a non-scrolling flex column) between
  `.spine-body__editor` and `StepPreviewTable`, rendered only while a step is selected. Because `main` has
  `gap: var(--space-3)`, the handle box has `height: 0` and `margin-block: calc(var(--space-3) / -2)` so the total space
  between editor and preview stays exactly `var(--space-3)` as today; its 8px hit area is an absolutely positioned
  child centred on that gap. A screenshot pair (main vs branch, no stored sizes) shows identical editor/preview spacing.
- **Disclosure Output handle**: `.spine-body__live-output` stops scrolling in the disclosure layout
  (`overflow: visible`, `display: flex; flex-direction: column`); its scrolling and `max-height`/`height` move to a new
  inner wrapper `.spine-body__live-output-scroll` around `LiveOutputColumn`. The handle is the wrapper's first child, a
  horizontal bar on its top border, rendered only while the section is open. In the column layout the inner wrapper is
  the scroller too (the outer keeps `overflow: hidden`, padding moves inward), so both layouts share one structure.

State ownership (makes "a commit re-renders only the handles" testable):

- `usePaneSizeController(bodyRef, mainRef, layout)` (new, `spine/usePaneSizeController.ts`) is called once by
  `PipelineSpineLayout`. It creates, once (`useRef`), a small external store holding `{stored, applied, ranges}` per
  pane, reads localStorage, installs the `ResizeObserver`s and writes the CSS properties imperatively in a layout
  effect. It returns only the stable store object: it holds no React state, so `PipelineSpineLayout` never re-renders
  because of a size change.
- Each handle is a `SpinePaneHandle` component (`spine/SpinePaneHandle.tsx`) taking `store` and `pane`, subscribing with
  `useSyncExternalStore` to that pane's `{applied, min, max}` only, rendering one `PaneSeparator`. `onPreview` writes the
  CSS property and `aria-valuenow` directly (no store notification); `onCommit`/`onReset`/a resize clamp update the store
  and notify, which re-renders only the subscribed handles.
- Proof: a jest test renders the layout with a render counter on `PipelineSpine`, `StepCardFocused` and
  `StepPreviewTable` (mocked children counting renders), fires 50 pointermoves on a handle and asserts zero additional
  renders of each before pointerup and zero after pointerup; plus the same for a keyboard commit. Red-first: committed
  failing before the handles exist; a mutation that makes `onPreview` set React state in `PipelineSpineLayout` must turn
  it red.

### D6. The chart resizes live and grows in both dimensions

Width: `ChartPanel` passes `autoResize={true}` to `echarts-for-react`, which resizes the chart when its container's
size changes. Painting `--pipeline-live-output-size` changes the container width on the same frame, so the chart
re-lays out during the drag without React state. The chart is lazy (`ChartRenderer.tsx:22`), so the e2e waits for the
canvas before measuring.

Height: today's fixed 220px card makes a wider pane draw only a wider, flatter chart. In the column layout, a card
rendering a chart Output (`LiveOutputBody` adds a `live-output__card--chart` modifier when `output.kind` is a chart
kind) uses `height: auto; aspect-ratio: 3 / 2; min-height: 220px; max-height: 480px`. At the default ~348px inner
width that is ~232px (close to today's 220px); at 720px it reaches the 480px cap. Non-chart cards (table, metric,
insight, ...) keep 220px. In the disclosure layout the card keeps 220px: there the chart already spans the centre
column's full width, and the disclosure handle sizes the section (which scrolls), not the card. The e2e asserts, in the
column layout, that both the canvas width and height are larger mid-drag (before pointerup) than before the drag, and
that a table card's height is unchanged. If `autoResize` does not resize mid-drag in the running app, the executor adds
a `ResizeObserver`-driven `resize()` and says so in tasks.md.

### D7. The outer container never scrolls at desktop widths

Red-first probe at 1280x800 and the narrow desktop width, with 30+ steps and a tall step config (an aggregate or filter
with many rows): assert `scrollHeight === clientHeight` on `.pipeline-detail-page--spine`, on the routed `<main>`
landmark (`#app-main-content`, `app/App.tsx`), on `.app-body`, and on every other ancestor of the page whose computed
`overflow-y` is `auto` or `scroll` (the e2e enumerates them at runtime and records the list in evidence; the fixed
list above must be a subset). If the probe is green on main, record that as a finding (the premise was partially true)
and keep the probe as a guard that a mutation (removing `min-height: 0` on `.spine-body`) turns red. If red, fix the
offending rule and keep the probe.

### D8. Phone and narrow desktop

Handles render only in `PipelineSpineLayout`, never in `PipelineMobileLayout`. In the disclosure layout the Output
handle renders only while the section is open; the editor/preview handle only while a step is selected.

### D9. Files and size limits

New files: `shared/ui/PaneSeparator.tsx` + `.css`, `spine/usePaneSizeController.ts`, `spine/SpinePaneHandle.tsx`,
`spine/paneSizesStore.ts`, `spine/paneSizeRanges.ts` (pure min/max/clamp math, unit-tested). Every file the PR creates
or grows stays under ~400 lines; `PipelineSpineLayout.tsx` stays under 400 (move code out if needed). DESIGN.md gets a
short "Pipeline detail panes" entry next to the context-list one: the table in D2, the chart aspect rule, and that these
handles follow the window-splitter contract with double-click = reset and no collapse.

### D10. Vertical panes: a stored value is a fixed height

Both vertically sized panes (the step editor, the disclosure Output section) are content-sized with a cap by default
(today). Once the user drags or keys a handle, the stored value is a FIXED height, not a cap:

- the editor gets `flex: 0 0 var(--pipeline-editor-size); max-height: none`, the preview takes the rest
  (`flex: 1 1 0; min-height: 0`, scrolling inside), so the handle always follows the pointer;
- the disclosure section's inner scroller gets `height: var(--pipeline-disclosure-output-size); max-height: none`.

The first drag or key press starts from `getStartValue()`, the pane's measured rendered height at that instant, so a
content-sized pane does not jump: a drag of 0px commits nothing, and ArrowDown commits measured + 16. A stored editor
height applies to every step, including a short-config step, which then shows space under its config: that is the size
the user chose, and a double-click returns to content sizing. Acceptance signals (e2e): the editor's height equals the
stored value on two steps with different config heights; a pointerdown + pointerup with no movement leaves the size and
storage unchanged; after reset the editor is content-sized again (height equals its content height when that is under
the cap).

## Risks / Trade-offs

- A stored px value replaces a pane's responsive `cqi` default; reset restores it. Accepted.
- Moving the Output's scroll to an inner wrapper touches `LiveOutputColumn`'s container: existing live-output jest and
  e2e suites must stay green, and the disclosure toggle must keep its current behaviour.
- Concurrent lanes: HEL-2032 (dashboard toolbar) and HEL-2028 (panel grid) touch disjoint files.

## Gate-Chain Implications Checklist

The only gate-chain file touched is `scripts/check-tokens.mjs` (run by `.husky/pre-commit` as `check:tokens`): a data-only
edit adding four entries to its `ALLOWLIST` object for the runtime-set pane-size custom properties. No logic changed.

- **What does it execute?** `node scripts/check-tokens.mjs` scans every `.css` file under `frontend/src` for `var(--x)`
  references and fails when a name is neither defined by a `--x:` declaration nor in `ALLOWLIST`. The change adds four
  `ALLOWLIST` keys (`--pipeline-spine-size`, `--pipeline-live-output-size`, `--pipeline-disclosure-output-size`,
  `--pipeline-editor-size`), each with a string naming `PaneSizeStore.ts` as its runtime setter. Nothing new is executed.
- **What environment does it inherit, and from where?** The hook's git environment (possibly `GIT_DIR` and
  `GIT_INDEX_FILE` from a linked worktree) and the shell's PATH. The script uses none of it: it resolves the repo root
  from its own file location and reads files by path, never shelling out to git.
- **Does it write anything outside its own sandbox?** No. It only reads CSS under `frontend/src` and prints to stdout and
  stderr; it writes no file.
- **Does it behave differently from a linked worktree than from a main checkout?** No. It locates `frontend/src` relative
  to its own path, so a linked worktree scans that worktree's CSS exactly as a main checkout scans its own.
- **What happens on its first run?** With the four entries present, `check-tokens: OK` (verified in this worktree, and
  the full pre-commit hook passed in commit 46ca50762). Without them it exits non-zero naming the eight undefined
  references, which is how the omission was found.
