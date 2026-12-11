## Evaluation Report — Cycle 2 (evaluation-2.md)

**Reviewed:** HEAD `b96605dd0c351009ea720c2a03eea26f868ac04b` (commit b96605dd0 addresses evaluation-1).
**Base:** `76649ba9f596f1ae7cbd8ecb9b65c6c6af0dcb2c`, resolved live from origin/main.
**Scope:** the cycle-2 delta `0ce91d077..b96605dd0` is reviewed against the cycle-1 change requests. The rest of the diff is
unchanged since evaluation-1.

### Fresh gate evidence (my own runs)

- **Static checks:** `lint`, `format:check`, `typecheck`, `check:e2e-types`, `check:tokens`, `check:schemas`,
  `check:openspec`, `check:scala-quality` and `check:spec-structure` all exit 0.
- **jest:** root 1309 / 1309, frontend 11869 / 11869.
- **Build:** `npm --prefix frontend run build` exits 0.
- **sbt:** `nice -n 19 sbt -J-Xmx3g testOnly`, 14 specs, 128 / 128. The specs covered `ApiRoutesDashboardCanvasSpec`,
  `DashboardBackgroundSeamSpec` (including the new invalid-token test), `DashboardCanvasPathsSpec`,
  `PublicLayoutAndFormSchemaRoutesSpec`, `SharedDashboardPanelsSeamSpec`, `PanelOutputAccessSeamSpec`, both
  `PublicRouteOwnerIdLeak` specs, `PublicDashboardRoutesSpec`, `ShareTokenPublicAccessSpec`,
  `ApiRoutesDuplicateExportImportSpec`, `PatchSetUndoInverseSpec`, `PatchSetTargetFingerprintSpec` and `SchemaContractSpec`.
  The main-source backend change is one whitespace line, and the seam spec change is test-only.
- **e2e:** all six `e2e/hel2029-backgrounds-*.spec.ts` files in full, 2 workers, one batch at a time, lane DB, ports
  7461/10368. Run 1: 69 passed, 1 failed (root-caused below). Run 2: **70 / 70 passed**.

### e2e failure investigation (not a flake label: root cause from the trace)

- **What failed in run 1:** `hel2029-backgrounds-pinned.spec.ts:196` ("scrimmed flat light: an edit-mode card keeps its own
  pinned fill"). The wait in `openBoard` (`support/hel2029-backgrounds.ts:131`) timed out after 30 s because no
  `.panel-grid-card` appeared.
- **What the trace shows** (unpacked to `.concertino/scratch/HEL-2029/eval2-trace/`):
  - The page after `goto` is blank white.
  - Dozens of Vite dev-module requests (`GroupPanels.css`, `MessageComposer.tsx`, `useRefinement.ts`, ...) failed in the
    same millisecond with `net::ERR_NETWORK_CHANGED`.
  - The app's module graph never finished loading, so React never mounted.
  - No `/api/dashboards/:id/panels` request was ever made.
  - No application error was raised.
- **Diagnosis:** this is Chromium aborting in-flight loads when it sees a host network change. It is environmental and
  unrelated to the diff. The host has docker bridges and veth interfaces, and other lanes run concurrently. I could not
  find a matching journal entry (the journal showed nothing in that window), so the specific network event is not
  identified.
- **Run 2:** it passed, as did all 70 tests.
- **The executor's two reported failures did not recur in either of my runs:**
  - color-kind dark 1280 `toHaveAttribute`;
  - pinned scrimmed-flat light 390 scrolled `toBeVisible`.

  Both are failures inside the same `openBoard` / first-paint window. A blank-page abort of the same kind is a plausible
  shared cause, but I could not confirm it because their traces were not preserved.

### Phase 1: Spec Review — PASS

- **CR3:** `specs/dashboard-backgrounds/spec.md` "Pinned cells over a gradient" now describes what shipped: an opaque mean
  fill within the recorded band, an opaque `--app-surface-soft` tint whose muted text meets 4.5:1, and scrolled rows not
  legible. Both gradient scenarios were updated.
- **design.md:**
  - D5 now says "as shipped".
  - D8 item 2 drops the backdrop and translucent-header exception.
  - Risks describes the band.
  - The tolerance is corrected to `max(3, ceil(band/2)+1)`: 6 light and 8 dark, with 3.1-4.2 levels measured.
- **mutations.md:** the tolerance is corrected and M6 is recorded.
- **C1 holds.**
  - `frontend/src/theme/contrastFloor.ts` is the only `CONTRACT_RATIO =` definition in `frontend/src` and `e2e`.
  - `panelReadableTones.ts` re-exports it, so the existing importers are unchanged.
  - The three e2e files import it instead of restating `4.5`.
  - No floor was lowered.

### Phase 2: Code Review — PASS

- **CR1:** `DashboardGradientEditor.tsx` uses the shared `Select` (accessible name "Gradient direction", five labelled
  options). The kinds jest test now drives it through the `combobox` and `option` roles. No raw `<select>` remains in the
  frontend outside `Select.tsx` itself.
- **CR2:** the `--canvas-pinned-backdrop` token and all three `backdrop-filter` declarations are gone. The comments at
  `DataGrid.frame.css:176-177` and `:215-216`, `App.dashboardCanvas.css:2` and `:187`, and `wiring.spec.ts:45` now
  describe the opaque fill. `check:tokens` is clean.
- **Suggestion 1 (seam independence):** the share-token caller now runs before `publicGrant`. A new test pins that an
  invalid token on a non-public dashboard gets the single `404`, and M6 records a red-then-green mutation. I re-ran the
  spec green.

### Phase 3: UI Review — PASS

- 70 / 70 on the second full run, as above.
- The run-2 measurements are identical to cycle 1.
  - Wiring: meta 5.69:1 and `success` tone `#115333` 5.30:1 at 390 px (5.69 / 5.30 at 1280).
  - Pinned soft gradient: delta 3.08 / 3.71 (light, tolerance 6) and 3.25 / 4.21 (dark, tolerance 8).
  - Pinned strong gradient: delta 0.54-1.08 (tolerance 3).
  - Scrimmed flat: delta 0.54-0.71 (tolerance 3).
- The D5 deviation, which measures 3-4 levels on soft gradients, is still pending the owner's acknowledgement through the
  orchestrator's escalation. It is not a cycle failure.

### Overall: PASS

### Non-blocking Suggestions

- `DashboardProtocol.scala:302`: the whitespace fix moved the problem rather than fixing it. The line now reads
  `RootJsonFormat[PublicPanelListResponse]       =jsonFormat6(...)`, with no space after `=` and an alignment that does not
  match its neighbours. It is cosmetic.
- Stale mentions of the removed token, in historical-narrative sentences only:
  - `design.md:409` still says "`--canvas-pinned-backdrop` is `none`";
  - `mutations.md` (the "D5 fallback" paragraph) says the same.
  The token no longer exists, so "was removed" would be accurate.
- `spec.md` says the band is "half the gradient's own range", while the e2e tolerance is `ceil(band/2)+1`. Stating the
  tolerance formula in the spec would remove the small mismatch.
- Infra note for the orchestrator: an `ERR_NETWORK_CHANGED` blank page in the shared host can fail any `openBoard`-style
  first paint. If CI or another local run shows a 30 s first-card timeout, check the trace for this signature before
  treating it as a product defect.
