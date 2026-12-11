## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Scope: slice A only (owner ruling 2026-12-11). The image kind and helio-mcp/proposals are follow-ups, not defects.
Tree: worktree HEAD ae06224dcf3e790674f5d5d90fc20c00d4db4c9e. The planning artifacts are uncommitted files in the change folder.

### What I verified (with evidence)

- **Round-1 CRs 1-6 are addressed in the text.**
  - CR1: D6 names a share host (`.public-dashboard-canvas` with a fixed `::before`), the grid colour, the default and the 390 px assertions. The hook's consumers are named consistently in D3 and task 4.3.
  - CR2: D8 has three bounded carve-outs. DESIGN.md:46, :59 and :192 exist as cited.
  - CR3: D4 defines the panel backdrop and records the scrimmed flat presets.
  - CR4: rule 2 is evaluated at 11 sRGB sample points.
  - CR5: existing helpers are reused, and the rendered text colours are tabled.
  - CR6: `data-dashboard-canvas="color|..."` is used, and the scrim elements are named.
- **The share host is feasible.** `body` paints `--app-bg`, and `html` has no background (`theme/theme.base.css:13-30`), so body's background goes to the canvas. A `z-index:-1` fixed pseudo-element therefore paints above it. `.public-dashboard-viewer` paints nothing (`PublicDashboardViewerPage.css:4-8`). The share grid cards are `.panel-grid-card` (`PublicPanelGrid.tsx:123`), so the scrim selector reaches them. ThemeProvider wraps every route (`main.tsx:103`).
- **The backend sites match D2.** A grep of `backend/src/main` finds: `DashboardServiceValidation:135-138`, `PatchSetUndoInverse:98`, `PatchSetApplyRollback:357`, `DashboardSnapshotRepository:112/155`, `DashboardProtocol:159/252/256/260` (`jsonFormat2`), the `DashboardRepository:264` column type, `PatchSetUndoConflictCheck:150/179` and `PatchSetPreviewDashboardProjection:48/63`. Refinement patch-sets reuse `UpdateDashboardRequest` (`RefinementEditShape.scala:154`; `patch-set.schema.json` does not `$ref` it), so they inherit `canvas` with no schema change.
- **The schemas match task 3.1.** `dashboard-appearance.schema.json` has `additionalProperties:false`. `update-dashboard-request` and `dashboard.schema.json` `$ref` it.
- **Painters, per the tree:**
  - `.panel-grid-card` paints `var(--panel-surface-override, transparent)`. `--panel-surface` resolves through `--dashboard-grid-background-override` → `--dashboard-background-override` → `--app-bg` (`PanelGrid.layout.css:65-75`).
  - Edit, drag and resize cards paint `--panel-surface` over `--app-surface` (`:88-114`).
  - Pinned body cells paint `var(--panel-surface, var(--app-surface))` (`DataGrid.frame.css:213`, `TableRenderer.css:142-211`).
  - Sticky header and filter-row cells paint opaque `--app-surface-soft` (`DataGrid.frame.css:165-176`, `DataGrid.chrome.css:80-82`). They do not read `--panel-surface`.
- **Story and group markup.** The mobile story entry is a single element: `StoryStackCard` renders `panel-grid-card story-card story-card--stack` plus the `mobile-panel-stack__item` className passed in (`MobilePanelStack.tsx:168-174`, `StoryStackCard.tsx:84`). Desktop `StoryPanelCard` is `.panel-grid-card` (`:229`). Members are `.story-card__member`, not `.panel-grid-card`. So there is exactly one scrim layer, though for a different reason than D4 states (see notes).
- **The editor sets the colours separately.** It has independent Window and Grid colour inputs (`DashboardAppearanceEditor.tsx:90-92, 294-311`), so `background:"transparent"` with a non-transparent `gridBackground` is a reachable stored state. `PanelList` paints the grid colour whenever `gridBackground != transparent`.
- **The tint blends match D3/D4.** `resolveDashboardBackground` uses 0.55 over `appBackground`, and `resolveDashboardGridBackground` uses 0.62 over `gridBackground` (`theme/appearance.ts:150-191`). The palette values match `theme.colors.css`.

### Verdict: REFUTE

The plan is close. Three gaps would let the final gate fail an AC or a spec scenario, or force the executor to choose between readings. Two smaller items are contradictions that are cheap to fix.

### Change Requests

1. **On a scrimmed FLAT colour, pinned cells paint the bare, failing colour (D4 against D5; AC "table panels stay readable").**
   - D4 decides that flat colours which fail rule 2 are scrimmed, e.g. Twilight in light theme (about 4.2:1) and Paper in dark theme (about 3.3:1). D5 says "Flat colours are unchanged".
   - Pinned body cells paint `var(--panel-surface, …)` (`DataGrid.frame.css:213`, `TableRenderer.css:142-211`). On a flat-colour dashboard `--panel-surface` resolves to `--dashboard-grid-background-override` or `--dashboard-background-override` (`PanelGrid.layout.css:69-72`), which is the unscrimmed colour.
   - So inside a scrimmed card, a pinned column shows an un-scrimmed band. Its cell text sits on exactly the colour that rule 2 just found below the floor.
   - Required:
     - On any scrimmed host, the pinned fill must be the scrim composite. For a flat colour this is exact: `color-mix(in srgb, var(--app-bg) 82%, <backdrop>)`, set as `--panel-surface` or as `--canvas-pinned-bg`. Choose one and name it.
     - D5 "Other kinds: Flat colours are unchanged" must be amended to "unchanged unless scrimmed".
     - Proof: the unit test covers it. The e2e running-app proof samples a pinned body cell on a scrimmed flat-colour preset, in both themes, within 3 levels of the composite.

2. **The sticky header and filter row are not in the plan, but the spec scenario and the D5 measurement depend on them (D5, spec "Sticky header on a gradient").**
   - The table panel's sticky header cells (`DataGrid.frame.css:165-176`) and filter-row cells (`DataGrid.chrome.css:80-82`) paint opaque `--app-surface-soft`, not `--panel-surface`.
   - D5 and the Context list only the `--panel-surface` consumers (`TableRenderer.css` x6 and `DataGrid.frame.css:213`). Yet:
     - the spec scenario says the sticky header "shows no flat band against the gradient";
     - D5's measurement requires "a sticky header at the top … within 3 levels of the canvas beside it".
   - As planned, the header keeps an opaque near-`--app-bg` band and the measurement fails. Alternatively, the executor silently restyles the header chrome. Decide one of these and write it down:
     - (a) The header and filter-row `th` consume the tokens on a gradient canvas. Name both sites. State what remains of the header's distinct band, e.g. a translucent `--app-surface-soft` tint over the blur, and verify that `--app-text-muted` header text meets 3:1 at the top and bottom of a strong and a soft preset.
     - (b) The header band is intentional chrome and stays. Then rewrite the spec scenario and D5's measurement to target pinned body cells, and state that the header is an opaque band on every canvas kind, as on flat colours today.

3. **The "grid colour only" state is mis-derived (D1 kind derivation; D4 backdrop).**
   - The editor sets Window and Grid colours independently, so `background:"transparent"` with `gridBackground:"#…"` is reachable. `.panel-list` paints that grid colour.
   - D1 derives this state as "app default".
   - D4's backdrop chain then falls through to "the resolved dashboard colour", which is undefined for a transparent background. A grid-only colour that fails the floors is therefore never evaluated, and never scrimmed.
   - Required:
     - Derive "flat colour" when EITHER colour is non-transparent.
     - Make D4's backdrop be the grid colour when grid is set, else the dashboard colour, else the theme base.
     - State that choosing Default in the editor clears BOTH colours.
     - Add a unit case for the grid-only state.

4. **The artifacts disagree on the wire field name.** `proposal.md` says the share response gains "an allow-listed `background` object". design.md D6 and spec.md say `dashboardBackground`. Make proposal.md say `dashboardBackground` too, so the schema, seam fixtures and parser are written against one name.

5. **Fix D4's inaccurate claim about story entries.** D4 says the `.mobile-panel-stack__item` story entries "have no `.panel-grid-card`". In the tree they are the SAME element as a `.panel-grid-card` (`StoryStackCard.tsx:84` plus the className passed at `MobilePanelStack.tsx:174`).
   - The single layer holds because both selectors hit one element. The `.panel-grid-card .panel-grid-card` exclusion is not what guarantees it.
   - Correct the statement, so that the executor does not add a separate rule for `.mobile-panel-stack__item` that paints a second layer, for example via a pseudo-element.
   - Name the actual nested-content selector that is excluded (`.story-card__member`), or say that none is needed.

### Non-blocking notes

- Refinement patch-sets reuse `UpdateDashboardRequest`, so once `DashboardAppearancePayload` gains `canvas`, a model-generated refinement can set a canvas. The proposal's "slice C" non-goal names only helio-mcp and dashboard proposals. That is fine, but say so explicitly, and confirm that the refinement prompt's dashboard example (`RefinementEditShape.scala:154`) needs no change.
- On a strong gradient with the scrim, the pinned cell's transparent+blur backdrop shows the card's scrim layer only when the cell's Backdrop Root is the card or above. In the mask-image scroller case, the cell is transparent over scrim and canvas. Either way the composite matches. The D5 measurement should sample on a scrimmed card, not only a soft one.
- `--panel-surface` on a gradient or texture canvas resolves to `--app-bg`, because no colour override is set. Make sure the hook sets `--dashboard-background-override` for the colour kind only, so that the chain stays correct.
