## Evaluation Report — Cycle 3 (evaluation-3.md)

- **Reviewed:** HEAD `8ec041d6682ad84757026bfdda3d8fb40fb1ec0a`.
- **Base:** `dd7ea5b03547990c29c4282b6d0d6e0d8e3f3dc7`, resolved live from origin/main. main moved; HEL-2047 was merged in
  at 0cd157fd7.
- **Delta since cycle 2:**
  - 037177989: the evaluation-2 nits.
  - 0cd157fd7: the main merge.
  - 8ec041d66: the owner's D5 ruling `remove-scroll-fade-mask` (`escalation.answered`, events.jsonl).

### Fresh gate evidence (my own runs)

- **Hook gates:** all 15 of the following exit 0: `check:repo-integrity`, `lint`, `typecheck`, `check:e2e-types`,
  `check:helio-mcp-types`, `format:check`, `check:schemas`, `check:spec-structure`, `check:openspec`,
  `check:scala-quality`, `check:e2e-evidence-paths`, `check:e2e-user-cleanup`, `check:no-credential-leak`,
  `check:eslint-ts-rules` and `check:tokens`.
- **jest:** root 1309 / 1309; frontend 11885 / 11885, including the new `PanelContent.tableFade.css.test.ts`.
- **Build:** `npm --prefix frontend run build` exits 0.
- **sbt** (`nice -n 19 sbt -J-Xmx3g testOnly`, after the main merge): 329 / 329, 38 suites.
  - Specs: `ApiRoutesDashboardCanvasSpec`, every `com.helio.api.routes.dashboards.*` spec, `DashboardCanvasPathsSpec`,
    `ApiRoutesDuplicateExportImportSpec` and `SchemaContractSpec`.
- **e2e:** all seven `e2e/hel2029-*.spec.ts` files in full, 2 workers, one batch, lane DB, ports 7461/10368.
  **78 / 78 passed** on the first run.

### Verification of the executor's claims

1. **Site list.** Correct: the table is the only masked surface with sticky or pinned cells.
   - Panel-hosted `position: sticky` exists only in `shared/ui/DataGrid.{frame,chrome,cells}.css`.
   - In a panel, DataGrid is rendered only by `TableRenderer`, inside `.panel-content--table` in both of its branches. The
     other DataGrid user, `PanelInspectView`, is an opaque modal and never sits on a dashboard canvas.
   - None of the remaining `mask-image` sites hold sticky or pinned cells: `PanelContent.layout.css:92` (shared text and
     form rule), `MarkdownPanel.css`, `CollectionRenderer.css`, `TimelineRenderer.css`, `PanelGrid.editGuide.css` and the
     two Home stylesheets.
   - The mobile stack and story cards have no mask of their own.
   - A table with no fade while text and form panels keep theirs matches DESIGN.md as amended. The "Panel scroll hint"
     paragraph now exempts table panels, and no canonical spec under `openspec/specs/` requires a table fade.
2. **M7 red evidence is real.** I reproduced it without editing source, in the scratch spec
   `eval1-mutation/eval3-blur-restored.spec.ts`. That spec injects the original D5 blur into the running page: a
   transparent `--canvas-pinned-bg`, a translucent `--canvas-header-bg` tint, and `backdrop-filter: blur(24px)` on the
   header, filter-row and pinned cells. The scroller is the shipped, mask-free one (computed `mask-image: none`). The spec
   then measures exactly as `hel2029-backgrounds-pinned.spec.ts` does.

   Leak, measured against a threshold of 25% of the legible spread:

   | Case | Variant | Header leak | Pinned leak | Threshold |
   | --- | --- | --- | --- | --- |
   | soft gradient, light, 1280 | blur restored | **61** | **159** | 51.2 |
   | strong gradient, dark, 390 | blur restored | **52** | **152** | 51.4 |
   | soft gradient, light, 1280 | shipped | 0 | 31 | 51.2 |
   | strong gradient, dark, 390 | shipped | 18 | 29 | 51.4 |

   The blur-restored numbers match the executor's M7 ranges (header 49-61, pinned 145-159). In the screenshot
   (`eval1-mutation/eval3-blur-restored-soft-gradient-light-1280.png`), "the quick br..." is crisp under the pinned
   `day-000` cell. Keeping the opaque fallback for gradients is therefore what the ruling requires ("keep the opaque
   fallback wherever blur still leaks").
3. **Regressions where the fade used to be.** I found no lost affordance. The fade being removed never painted on a
   table, as this probe shows (`eval1-mutation/eval3-scrollhint.spec.ts`, default canvas, light 1280 and dark 390):
   - The element that actually scrolls a table is the DataGrid's own `.ui-data-grid` (`overflow-y: auto`, scrollable).
     `.panel-content--table` does NOT scroll at either width.
   - The mask was `scroll(self)`-driven on that non-scrolling ancestor, so its timeline was inactive.
     `--scroll-fade-bottom` therefore stayed at its `0px` initial value (`panelScrollFade.css` `@property`). That made the
     old mask `linear-gradient(#000 100%, transparent)`, which is fully opaque, so it never drew a visible fade.
   - What the mask did do was make an ancestor of the cells a Backdrop Root.
   - The DataGrid's own horizontal scroll-edge shadows (`useScrollEdges`, `--scroll-left/right`) are unaffected.
   - The maskless screenshots show nothing clipped beyond the normal partial last row: default and gradient, both themes,
     1280 and 390 (`e2e-evidence/HEL-2029/maskless-table-*.png`, and I inspected `default-light-390` and
     `gradient-dark-1280`).
4. **Coherence.**
   - C1 still holds: `contrastFloor.ts` is the one `CONTRACT_RATIO` definition, and no floor was lowered.
   - design.md D5 records the ruling and the per-case outcome table.
   - mutations.md M7 matches what I measured.
   - The DESIGN.md §3 parenthetical and the "Panel scroll hint" exemption match the code.
   - spec.md needs no change: its pinned and header requirements describe the opaque fill that ships.
   - The cycle-2 nits are fixed: `DashboardProtocol.scala:301-302` is aligned, the tolerance formula is in spec.md, and
     the mentions of the removed token are worded as removed.

### Phase 1: Spec Review — PASS

- The owner ruling is applied as instructed:
  - the mask is removed;
  - the blur was re-measured red first;
  - the opaque fallback is kept where the blur leaks;
  - the ruling is recorded in D5;
  - other fade surfaces were checked and are out of the ruling's scope, as item 1 shows;
  - the removal is proven in both themes at 1280 and 390 px (`hel2029-backgrounds-maskless.spec.ts`, 8 tests).
- No scope creep. The main merge brings only HEL-2047 files.

### Phase 2: Code Review — PASS

- The change is minimal: two declarations on `.panel-content--table`, the comments, and a CSS test that fails if the mask
  returns. The new CSS test also pins the shared text and form fade, so it guards both halves.
- No dead code: the blur plumbing stays removed.

### Phase 3: UI Review — PASS

- 78 / 78 e2e passed.
- The maskless table renders and scrolls on the default and gradient canvases in both themes at 1280 and 390 px.
- The pinned and header measurements are unchanged from cycles 1-2. On the shipped opaque fill, header leak is 0-24 and
  pinned leak 28-31.

### Overall: PASS

### Non-blocking Suggestions

- Comment accuracy, because the table's scroller is the inner `.ui-data-grid`, not `.panel-content--table`:
  - `PanelContent.layout.css:103-105` says the mask "makes the scroller a Backdrop Root". It was an ancestor of the
    scroller.
  - The same comment says "the thin scrollbar still marks the region". The thin scrollbar is styled on
    `.panel-content--table`, which does not scroll; the visible scrollbar is the DataGrid's own.
  - Both are worth correcting when that file is next touched.
- The DESIGN.md "Panel scroll hint" parenthetical gives the opaque fills as the reason a table has no fade. The reasons
  are the owner ruling, the Backdrop-Root effect, and the fact that the table fade never painted (item 3). Stating that
  would stop a future reader from re-adding the fade.
- Pre-existing, not this PR: `openspec/specs/panel-content-sizing/spec.md:48` says `.panel-content--table` "SHALL scroll
  vertically", but the DataGrid inside it is what scrolls.
