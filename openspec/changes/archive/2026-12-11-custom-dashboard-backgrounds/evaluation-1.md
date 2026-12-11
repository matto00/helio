## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `0ce91d07749cdf49bf769e9f167669d5a5ef64f6` against the live-resolved base `76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c`
(origin/main). Scope: slice A (default, flat colour, gradient, texture). The image kind, helio-mcp and proposals are
owner-ruled out of scope and were not expected.

### Fresh gate evidence (my own runs, not the executor's)

- `npm run lint`, `npm run format:check`, `npm run typecheck`: clean.
- Hook checks (e2e-types, schemas, spec-structure, openspec, scala-quality, e2e-evidence-paths, e2e-user-cleanup,
  no-credential-leak, tokens, repo-integrity): all exit 0.
- `npm test` (root 128 suites / 1309 tests, frontend 1155 suites / 11869 tests): all pass.
- `npm --prefix frontend run build`: succeeds.
- sbt (`nice -n 19 sbt -J-Xmx3g testOnly ...`, 3 shards, 39 specs): 52 + 274 + 93 tests, 0 failed. Covered
  ApiRoutesDashboardCanvasSpec, DashboardBackgroundSeamSpec, DashboardCanvasPathsSpec, PublicLayoutAndFormSchemaRoutesSpec,
  SharedDashboardPanelsSeamSpec, PanelOutputAccessSeamSpec, the PublicRouteOwnerIdLeak specs, PatchSetTargetFingerprint /
  UndoInverse / UndoPanelDashboard / ApplyService / PreviewService / PreviewWriteParity / PreviewCumulative /
  PreviewGhostLayout, DashboardSnapshotValidation, ApiRoutesImportRoundTrip, ApiRoutesDuplicateExportImport,
  PublicDashboardRoutes(+Rows), ShareToken* specs, DashboardApplyProposal, protocol specs, SchemaContractSpec and others.
- e2e: all six `e2e/hel2029-backgrounds-*.spec.ts` files, 2 workers, lane DB, ports 7461/10368: **70 passed**.
- File length: no source file this PR creates or grows is over ~400 lines (largest: App.test.tsx 396, App.tsx 387 (shrank),
  PatchSetApplyRollback.scala 382 (unchanged length)).

### Phase 1: Spec Review — FAIL

- ACs: every slice-A AC is addressed (four kinds from the editor, kept across reload and a second context; markdown/table/
  chart readable on every preset in both themes; share view paints the background; schemas updated in the same change).
- Round-trips (round-trips.md) verified in code and by test: PATCH replace semantics, lowercase hex, 400 naming the field
  with the stored value unchanged, stored-bad canvas reads absent, duplicate, export/import (import rejects `marble` with
  400 naming `texture`), undo inverse, apply rollback, conflict-check equality, fingerprint unchanged for no-canvas
  dashboards, preview projection validation. `canvas` is omitted (never null) in response, stored column and export.
- Public panel list: `PublicDashboardBackground.fromDomain` builds color/gridColor/canvas field by field; canvas
  re-serialised from the domain type. The seam spec asserts the exact key set for owner, share-token and public callers
  and validates each body against the schema.
- C1: every floor is 4.5 and none is lowered; the frontend reuses the exported `CONTRACT_RATIO`. The e2e files restate
  the literal (see Change Request 4).
- **Issue (spec divergence): planning artifacts do not reflect the shipped D5 fallback.**
  - `specs/dashboard-backgrounds/spec.md:78` still REQUIRES "the sticky header and filter row SHALL show the canvas through a
    translucent header tint", and the scenarios require the header to "show the gradient through its tint" and the pinned
    cells to show "no flat band". Shipped: an opaque mean fill and an opaque 55% tint over it, with a measured band. This
    spec is archived into `openspec/specs/`, so it would ship a requirement the code does not meet.
  - design.md D8 item 2 still lists `--canvas-pinned-backdrop` and the translucent `--canvas-header-bg` as DESIGN.md
    exceptions; D5's "Why the gradient case works" and the Risks section still describe the blur.
  - The recorded tolerance is wrong: design.md D5 and mutations.md say "the soft light gradient: 8 levels range, so 5
    levels tolerance". The e2e computes `max(3, ceil(band / 2) + 1)` (`e2e/support/hel2029-pinned.ts:71`), i.e. **6**
    for the light soft gradient (band 8.25) and **8** for the dark soft gradient (band 12.65).

### Phase 2: Code Review — FAIL

Verified:
- Owner-required round-6 items, in code and in the e2e:
  - Phone-stack `.mobile-panel-stack .panel-grid-card` branch on the carrier rule (`App.dashboardCanvas.css:131-134`), the
    scrim rule (`:152-153`), the scrimmed-flat `--panel-surface` rule (`:172-175`) and the gradient pinned-fill rule
    (`:192-195`).
  - `resolveChartTheme(host)` reads `--panel-tone-*` from the host and falls back to the root `--app-*`
    (`chartAppearance.ts:96-107`). `textMuted` reads `--app-text-muted` off the host, which the carrier re-binds.
    `ChartPanel` passes its container only on an adapted canvas, and `useChartOption` depends on `adaptedKey` and `host`.
  - The 390 px wiring test asserts a `success`-toned reference-line label (`#115333`, 5.30:1) and table meta (5.69:1) on
    the light `#9ca3af -> #a1a1aa` gradient.
- **Mutation re-run (mine, no source edited).** M2 was re-run at runtime in a scratch spec
  (`.concertino/scratch/HEL-2029/eval1-mutation/eval1-carrier-phone-branch.spec.ts`). It rewrote the carrier rule's
  selector list in the page's CSSOM to drop the `.mobile-panel-stack` branch, then remounted the route client-side.
  - Unmutated, 390 px: meta 5.69:1, tone `#115333` 5.30:1.
  - Mutated: meta `rgb(100,94,86)` 4.499:1, tone `#166d43` 3.71:1. Both are red, which matches mutations.md M2.
  - Note: the meta check is only marginal on its own (unadapted it is 4.499). The tone check is the decisive guard.
- `panelReadableTones` refactor: `adaptReadableTones` with one sample keeps `resolvePanelReadableTones` byte-identical
  (same backdrops, same picks, `max(default, mix)` is the same as the old `mix > default`).
- Executor slips: the `sed -i` on DashboardProtocol.scala left only a cosmetic missing space at
  `DashboardProtocol.scala:302` (`publicPanelListResponseFormat:RootJsonFormat`). The code is correct, and both formats
  are `jsonFormat3`/`jsonFormat6` with matching arity. The `git commit -n` red commit 9f5e98d42 is acceptable as the C12
  red-first record.
- Security: the share parser is strict about shape and falls back to the default. Colours reach CSS only through React
  inline custom properties. The backend decode is strict with no coercion.

Issues:
- **DESIGN.md §6 [mechanical] shared components (raw-element detection):**
  `frontend/src/features/dashboards/ui/DashboardGradientEditor.tsx:90` hand-rolls a native `<select>` for the direction.
  It is the only raw `<select>` in the whole frontend; `shared/ui/Select.tsx` is the canonical primitive.
- **Dead code and stale comments left over from the abandoned blur:**
  - `--canvas-pinned-backdrop` is now always `none` (`App.dashboardCanvas.css:198`), yet three cells still declare
    `backdrop-filter: var(--canvas-pinned-backdrop, none)` (`DataGrid.frame.css:178`, `:220`; `DataGrid.chrome.css:83`).
    DESIGN.md §3 now says this backdrop-filter "is not used".
  - Comments that describe the old behaviour:
    - `DataGrid.frame.css:176` says "the translucent header band";
    - `DataGrid.frame.css:215-216` says "`--canvas-pinned-bg` is transparent and `--canvas-pinned-backdrop` blurs what
      scrolls beneath";
    - `App.dashboardCanvas.css:2` lists `--canvas-pinned-backdrop` as a token HEL-2046 builds on;
    - `e2e/hel2029-backgrounds-wiring.spec.ts:44` says "header tint and blur included".
- **C1 "reused not restated":** the e2e restates `4.5` instead of importing `CONTRACT_RATIO`. The e2e already imports
  `frontend/src` elsewhere (e.g. `e2e/hel813-mobile-touch-target-floor.spec.ts`). Sites:
  - `e2e/hel2029-backgrounds-header.spec.ts:92-93`;
  - `e2e/hel2029-backgrounds-wiring.spec.ts:85-86`;
  - `e2e/hel2029-backgrounds-render.spec.ts:130,132`.

### Phase 3: UI Review — PASS (objective checks)

- Happy path: the hel2029 e2e passed 70/70. It sets every kind through the editor, checks reload and a second context,
  the share view at 1280 and 390, and the scrim present exactly when strong. Screenshots are in
  `e2e-evidence/HEL-2029/`.
- Breakpoints (my scratch spec `eval1-breakpoints.spec.ts`): strong radial gradient at 1440 / 1100 / 768 / 390 in both
  themes. Every width has `data-dashboard-canvas=gradient` and `data-dashboard-scrim`, a scrim layer on the card, no page
  overflow, and no console errors after sign-in.
- Keyboard and accessibility: the kind picker buttons have accessible names and `aria-pressed`. Enter on a focused
  "Background kind: Texture" selects it and shows the texture chooser.
- **D5 deviation, measured by me (for the owner escalation; not failed on its own).** The rows below are from my e2e run.

  Pinned body cell vs. the surface beside it (max channel delta / band / tolerance):

  | Case | Light 1280 | Light 390 | Dark 1280 | Dark 390 |
  | --- | --- | --- | --- | --- |
  | Soft gradient | 3.08 / 8.25 / 6 | 3.71 / 8.25 / 6 | 3.25 / 12.65 / 8 | 4.21 / 12.65 / 8 |
  | Strong (scrimmed) gradient | 1.04 / 2.28 / 3 | 1.08 / 2.28 / 3 | 0.54 / 1.49 / 3 | 0.67 / 1.49 / 3 |
  | Scrimmed flat preset | 0.71 / 0 / 3 | 0.67 / 0 / 3 | 0.54 / 0 / 3 | 0.54 / 0 / 3 |

  So on a soft gradient the pinned cell is visibly off by 3-4 levels, which is outside the original "within 3 levels".

  Scrolled-under leak. A legible body cell spans about 192-209 levels, and the test fails above 25% of that:
  - header leak: 0 at 1280 px and 19-24 at 390 px;
  - pinned-column leak: 28-30 at every case and width.

  The blur implementation measured 90-98 (header) and 196-216 (pinned), per mutations.md. I inspected
  `scrolled-soft-gradient-light-1280.png`: the scrolled note text stops at the opaque pinned column's edge and the header
  band is opaque. Scrolled rows are not legible under either.

  Other measurements:
  - Header muted text: 5.09-7.38:1 at top and bottom.
  - User-coloured panel and edit-mode pinned cells: delta 0 against the card colour.
  - 500-row scroll: 0 long tasks.

  DESIGN.md's carve-out text matches what shipped. It says "opaque mean of the gradient", and §3 says the pinned-cell
  `backdrop-filter` is "not used". There is no stale blur claim in DESIGN.md itself; the stale ones are in design.md,
  spec.md and code comments (above).
- Out of scope by design and not a finding: text outside panels ("refreshed N seconds ago", the dashboard chip) has no scrim
  on a strong canvas (design.md D4).

### Overall: FAIL

### Change Requests

1. `frontend/src/features/dashboards/ui/DashboardGradientEditor.tsx:88-104`: replace the native `<select>` with the shared
   `Select` from `frontend/src/shared/ui/Select.tsx`. Keep the accessible name "Gradient direction" and the five
   labelled options, and update `DashboardAppearanceEditor.kinds.test.tsx` and any e2e that drives the direction through
   `selectOption`. (DESIGN.md §6 [mechanical].)
2. Remove the dead blur plumbing and fix the stale comments:
   - delete `--canvas-pinned-backdrop: none;` (`App.dashboardCanvas.css:198`);
   - delete the three `backdrop-filter: var(--canvas-pinned-backdrop, none);` declarations (`DataGrid.frame.css:178`,
     `:220`; `DataGrid.chrome.css:83`);
   - drop `--canvas-pinned-backdrop` from the token list in `App.dashboardCanvas.css:2` and the sentence at `:187`;
   - rewrite the comments at `DataGrid.frame.css:176` and `:215-216` to describe the opaque mean fill and the opaque
     header tint;
   - fix `e2e/hel2029-backgrounds-wiring.spec.ts:44` ("blur").

   Then confirm that `npm run check:tokens` and the hel2029 pinned and header e2e still pass.
3. Make the planning artifacts match the shipped D5 fallback:
   - `specs/dashboard-backgrounds/spec.md`, requirement "Pinned cells over a gradient": opaque mean pinned fill within
     the recorded band of the local gradient colour, an opaque header tint over that mean whose muted text meets 4.5:1,
     and scrolled rows not legible. Change the two gradient scenarios to match.
   - design.md D8 item 2: remove the `--canvas-pinned-backdrop` and translucent-header exceptions.
   - design.md D5 "Why the gradient case works" and the Risks bullet: remove the blur text.
   - design.md D5 and mutations.md: correct the tolerance. The e2e uses `max(3, ceil(band / 2) + 1)`, i.e. 6 for the
     light soft gradient (band 8.25) and 8 for the dark soft gradient (band 12.65), not 5.

   Keep the "needs the owner's acknowledgement" note until the orchestrator's escalation is answered.
4. C1: import `CONTRACT_RATIO` from `frontend/src/theme/panelReadableTones` in
   `e2e/hel2029-backgrounds-header.spec.ts:92-93`, `e2e/hel2029-backgrounds-wiring.spec.ts:85-86` and
   `e2e/hel2029-backgrounds-render.spec.ts:130,132` instead of the literal `4.5`.

### Non-blocking Suggestions

- `DashboardProtocol.scala:302`: restore the space in `publicPanelListResponseFormat: RootJsonFormat` (the `sed` slip).
- `DashboardBackgroundSeamSpec` grants public access BEFORE the share-token call, so the "share-token" caller would also
  pass with an invalid token. Seeding a non-public dashboard for the share-token caller, or calling it before
  `publicGrant`, would make that caller's assertion independent.
- `DashboardBackgroundKindPicker` hand-rolls an `aria-pressed` button group. `shared/ui/SegmentedRadioGroup` may fit a
  single-choice kind selector ([judgment]; for the skeptic).
- Pinned-cell e2e: the tolerance `ceil(band / 2) + 1` cannot fail for a linear gradient whose fill is its mean. It
  guards that the fill IS the mean, not that it matches visually. The owner should see the measured 3-4 level offsets
  above when ruling on the D5 deviation.
