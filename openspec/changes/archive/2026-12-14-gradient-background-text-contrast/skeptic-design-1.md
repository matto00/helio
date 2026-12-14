## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `bd4fff4198f59098fc67044ff08a6b73b879df09`. The change dir is untracked. Read: ticket.md, proposal.md,
design.md, tasks.md, specs/dashboard-backgrounds/spec.md, the driver brief, and HEL-2103's archived change (design,
measurements, skeptic-design-2, skeptic-final-1, evaluation-1). No servers were started. Every point below comes from
the code.

### What I verified (with evidence)

**(a) Which surfaces are descendants of `.panel-list`.** All five are.
- `frontend/src/features/panels/ui/PanelList.tsx:199` renders `<section className="panel-list" style={dashboardCanvas.gridStyle}>`.
- Its children are `DashboardRefreshLine` and `DashboardChipRow` (phone only, :200-205), `StatusMessage` (:220, a direct
  child, so HEL-2103's `>` still applies), `CrossFilterIndicator` (:261) and `PanelListEmptyStates` (:323).
- The share view's empty state is not inside `.panel-list`. The share grid wrapper is `.public-dashboard-viewer--grid`
  (`App.dashboardCanvas.css:150`). D2 therefore does not reach a grid-colour-only share view. That fits the non-goal.

**(b) The `[style*=...]` selector.**
- `useDashboardCanvasStyle.ts:76-79` writes `{"--dashboard-grid-background-override": ...}` inline. React writes custom
  properties with `style.setProperty`, so the serialized `style` attribute contains the property name. The same file
  already relies on that idiom with `[style*="--panel-surface-override"]` (:163, :224).
- `gridOverride` is set only in the `else` branch of `resolveDashboardCanvas` (`theme/dashboardCanvas.ts:241-249`), so
  no gradient or texture dashboard ever gets it. An image paint returns early (:205-208). D2's "only grid-only plus
  colour+grid" claim holds.
- Specificity: `.panel-list[style*=…] > .status-message--error` is (0,3,0). The only competing rule,
  `StatusMessage.css:11`, is (0,1,0). `.cross-filter-indicator` (`CrossFilterIndicator.css:5`) and `.dashboard-chip-row`
  are (0,1,0). The selector wins.
- **However:** the same specificity breaks D2's "overlap is harmless" claim for the refresh line. See CR2.

**(c) D1 against HEL-2103 and DESIGN.md.**
- The AC says the approach must match how HEL-2103 handled the banner. HEL-2103 plated every custom background
  (`App.dashboardCanvas.css:276`), so widening to `[data-dashboard-canvas]` is what the AC asks for.
- DESIGN.md §2's carve-out (lines 61-78) already names these plates. D3's wording change is an edit to that existing
  carve-out, and no token is added.
- Clear button on the plate, light theme. It is a ghost `IconButton` (`IconButton.css:57-60`), painted
  `--app-text-muted` with no background. Computed from `theme.colors.css`: the plate is `#f4f2ed` with 8% `#ea580c`,
  which gives rgb(243,230,219). Muted `#645e56` on that plate is **5.23:1 light** and **6.97:1 dark**. HEL-2103's 1.31
  was the canvas showing through. The plate fixes it, and the spec is told to measure Clear. AC (e) is covered.
- Visual cost on mild backgrounds: it is real but within the AC. See the non-blocking notes.

**(d) Feasibility of D5.**
- The red and mutation logic holds. Mutation 1 (revert to image-only) turns the black-to-white cells red. Mutation 2
  (restore the fill layer) puts the grain or paper tile under the plate: noise at 7-12% opacity varies by much more than
  2 levels, so the uniformity check goes red. Mutation 3 (remove D2) turns the grid-only banner red (HEL-2103 measured
  2.37 / 2.26).
- The request budget is plausible if the spec copies HEL-2103's harness: one user per test and one reload per cell.
  HEL-2103 recorded at most 51 requests per user per 60 s (evaluation-1.md:49).
- Three setup and sampling defects block a literal implementation: CR1 and CR3.

**(e) Coverage gaps.** The existing guards on D1's exact rules are missing from task 3.2. See CR4.

Other checks:
- D1 says App.canvas.css "clears [the fill layer] on every `[data-dashboard-canvas]` host". That is not quite true. The
  clear is `:root[data-canvas] .app-shell[data-dashboard-canvas]` (`App.canvas.css:93-97`), so the app shell only.
  On the share host a viewer's `:root[data-canvas="dots|grain"]` fill layer (:75-82) is never cleared. Dropping the
  fill layer is therefore an improvement there, not a no-op. The conclusion stands; the stated reason is wrong.
- Empty state padding. The plate's `padding: var(--space-3)` is (0,4,0) and overrides `.ui-empty-state--main`'s
  `var(--space-10) var(--space-7)` (`EmptyState.css:10-14`). With `min-height: 320px` and centred content, the visible
  effect is small, and the image canvas already has it. See the notes.

### Verdict: REFUTE

### Change Requests

1. **D5 builds the refresh line on a board where it never renders.** D5 says "one dashboard with no panels (empty state,
   refresh line, chip row)". `DashboardRefreshLine.tsx:101-117` returns `null` for an owner whose dashboard has no
   pipeline-fed panels: `fact === null` and `pipelineFed` is false. The line renders only with pipeline-fed panels, and
   it has text only once a run has produced a fact.
   - Name the board each phone surface is measured on. The refresh line and chip row go on the pipeline-fed board:
     `seedBoard` from `e2e/support/hel2029-backgrounds.ts` gives one, as `e2e/hel2083-image-plates.spec.ts:96-146` does.
     The empty state goes on the empty board.
   - Say how the spec waits for the refresh fact text, not the empty reserved slot. The cross-filter can share the
     pipeline-fed board.
   - Count the extra setup requests in the budget estimate (CR5).

2. **D2 lets the grid-colour rule override the refresh line's sideways-only padding.**
   - D2 says to "apply the D1 bodies" under `.panel-list[style*="--dashboard-grid-background-override"]`. Its generic
     body `.panel-list[style*=…] .dashboard-refresh-line { padding: var(--space-3) }` is (0,3,0). D1's override
     `[data-dashboard-canvas] .dashboard-refresh-line { padding: 0 var(--space-3) }` is (0,2,0).
   - On a colour + grid dashboard the grid rule wins whatever the source order. So "the overlap is harmless (same
     declarations)" is false.
   - On a grid-only dashboard, if the override is not copied, the same thing happens.
   - Either way the fixed-height slot (`DashboardMetaRow.css:108-121`) gets 12 px of vertical padding, and the cards
     move. HEL-2083 wrote the override to prevent exactly that.
   - Revise D2:
     - State that the sideways-only override is also written for the grid selector, at a specificity that beats the
       grid body in both cases. For example, list the override with both selectors after both bodies, so the grid one is
       (0,3,0) and comes later.
     - Add a spec assertion that the refresh line's rendered height equals the default cell's on the grid-only and the
       colour + grid cells.

3. **D5's sampling rule cannot be implemented as written for the chip row and the refresh line.** HEL-2103's design
   round 2 refuted the same vagueness.
   - **Chip row text.** `.dashboard-chip--active` paints its own `--app-text` fill with `--app-surface` text
     (`DashboardChipRow.css:76-80`). A user with one dashboard has only the active chip, so no chip text sits on the
     plate. Checking "each text colour the surface paints" against the plate's min and max compares `--app-surface` with
     `--app-bg`, which is about 1:1. That fails by construction, before and after the fix. Revise D5 to:
     - give the 390 user at least two dashboards, so an inactive chip exists;
     - measure inactive chip text against the plate region;
     - measure text that has its own opaque background against that background, as `expectPlate` already does
       (`e2e/hel2083-image-plates.spec.ts:62-75`).
   - **Chip row region.** The suggested "gap between chips" is `--space-2` (8 px). Without the 1 px chip borders and
     anti-aliasing that is about 4 px x 28 px, which is under the stated 200-pixel minimum. Name a region that fits:
     for example, the row's area right of the last chip, inset from the row's edges (two short chips leave most of the
     390 px row empty).
   - **Refresh line region.** On current code the line has no padding and a 19.2 px slot with line-height 1 text. There
     is no "padding band above the text" and no side padding to sample. Name a region that exists both before and after
     the fix: for example, from the end of the text Range's bounding box + 2 px to the refresh button's left edge − 2 px,
     the full slot height inset 2 px. Say what happens if that region is too small at 390, for example a short fact
     string.
   - **Empty state and cross-filter regions.** Name them concretely in pixel terms, as HEL-2103's banner band is:
     y from border+2 to border+N, x inset past the radius. Name the minimum pixel count for each.

4. **Add the specs that guard D1's exact rules to D5's "stay green" list and to task 3.2.**
   - `e2e/hel2083-image-plates.spec.ts`: refresh line, chip row and share empty-state plates on image.
   - `e2e/hel2083-image-readability.spec.ts`: empty-state plate, lines 124-128.
   - Both read the rules D1 rewrites and drops the fill layer from. Today only `hel2083-image-tinted-rows`, `hel2103`
     and the `hel2029-backgrounds*` specs are listed.

5. **State the spec's size against the shard weight.** The brief says new spec files default to the median shard weight,
   which is 52 s in `e2e/shard-weights.tsv`. The closest prior art is much heavier: `hel2083-image-tinted-rows.spec.ts`
   is 184 s, and HEL-2103's spec ran 28 tests in 3.4 min with the banner spec. D5 sets no partition. Revise D5 to:
   - give the test matrix (tests x cells x reloads) and the per-user request estimate, starting from HEL-2103's 51 and
     adding CR1's setup;
   - give an expected runtime;
   - split the spec into files (for example, desktop surfaces and phone surfaces), so that no file is far above the
     median and each stays under about 400 lines.

### Non-blocking notes

- D1's justification for "fill layer is `none` on image" is wrong about scope. The clear is app-shell-only under
  `:root[data-canvas]`. On the share view a signed-in viewer's dots or grain layer is under the image plate today.
  Correct the sentence: dropping the fill layer is an improvement there, not a no-op.
- Name in Risks that the plate's `--space-3` padding replaces the main empty state's own `--space-10`/`--space-7`
  padding on every custom background (the image canvas already has this). Either keep the empty state's own padding,
  since it has padding and only the refresh line and chip row lacked it, or record a screenshot comparison at the final
  gate.
- Mild backgrounds. On a pastel window colour the empty state becomes a 320 px `--app-bg` block. That is AC-consistent
  (it matches the banner) and it is the image look. Record in the Rejected list why plating only strong backgrounds
  (`[data-dashboard-scrim]`) was not chosen: the guard checks body text, while these surfaces use muted text, which can
  fail where body text passes, so a scrim gate is not a construction proof. The final gate judges cohesion in both
  themes.
- `workflow-state.md` says `TICKET_TYPE: feature` for a bug ticket. Task 1.3's current-code measurement serves as the
  root-cause probe. Make sure the evaluator treats it as one.
- The share view's grid-only case (its empty state over `.public-dashboard-viewer--grid`) stays unplated. That matches
  the non-goal. It is a possible follow-up candidate if it measures below 4.5:1.
