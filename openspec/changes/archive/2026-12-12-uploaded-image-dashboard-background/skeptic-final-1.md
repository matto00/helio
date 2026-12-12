## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `4a5b64cc6ea3b556ad437569484c6b889872bba3`. The live review base, from `resolve-review-base.sh`, is `33f81cc92214a4693cca272d441a3f33f440f60b`. The diff is 49 files.

Evidence lives under `/home/matt/Development/helio/.concertino/runs/HEL-2083/evidence/.concertino/scratch/HEL-2083/`, abbreviated `EV/` below.

### What I verified (with evidence)

**Backend ownership (AC1, AC2): sound.**
- I enumerated every place a dashboard appearance is written:
  - `DashboardFieldWriteOps.writeFields` has two callers. `DashboardWrites.applyUpdate` is guarded. `AutoLayoutService` writes only the layout, with `appearance = None`.
  - `DashboardRepository.insert` has one caller, `insertNew`, which always writes `Default`.
  - `DashboardSnapshotRepository.duplicate` and `importSnapshot` are reached only through the guarded `DashboardService.duplicate` and `DashboardSnapshotImport`.
  - Patch-set forward apply, rollback and undo all go through `dashboardService.update`, then `applyUpdate`.
- Nothing bypasses the guard. `round-trips.md`'s table matches the code.
- The guard checks against the stored dashboard owner on update and duplicate, and against the importer on import. It never trusts the request.
- `existsOwnedBy` adds an explicit `owner_id` predicate under the owner's user context. A foreign upload and a missing upload get the same fixed message.
- The viewer gets `403` before the guard runs.
- Import decodes the canvas leniently before guarding, and the repository decodes it the same lenient way. A canvas that fails strict parsing is therefore stored as absent, never as an unguarded image.

**Share projection (AC4): sound.**
- `PublicDashboardBackground.publicCanvas` builds each kind field by field and never calls `DashboardCanvas.encode`.
- `DashboardBackgroundSeamSpec` checks three callers: owner, share token on a non-public dashboard, and anonymous public.
- For each caller it pins the exact key sets for each kind and validates against the schema. It then compares the response with `shared-test-fixtures/dashboard-background/image.json`, which the frontend contract test also reads.
- Editor and viewer grantees read the authenticated dashboard response. Its `canvas` comes from the same `encode`, with the same three keys.
- `GET /api/uploads/image/:id` is public (`PublicUploadRoutes`), as the AC assumes.

**Fresh gates, which I ran myself:**
- **Backend:** `nice -n 19 sbt -J-Xmx3g testOnly` over six specs: `ApiRoutesDashboardImageCanvasSpec`, `ApiRoutesDashboardCanvasSpec`, `DashboardCanvasImageSpec`, `DashboardImageCanvasRestoreSpec`, `DashboardCanvasPathsSpec` and `DashboardBackgroundSeamSpec`. Result: `Tests: succeeded 50, failed 0`.
- **Frontend checks:** `npm run lint`, `typecheck` and `format:check` all passed ("All matched files use Prettier code style!").
- **Frontend jest:** 3 workers, 7 suites (dashboardCanvas, publicDashboardBackground, the image editor, the appearance editor, thunks, the hook). Result: 131 passed. One deviation: I piped this run through `tail`, against the lane rule. The summary line is unambiguous.
- **e2e:** 2 workers on port 7515 with the lane DB, covering every `e2e/hel2083-*` and `e2e/hel2029-*` spec. Result: `111 passed (6.5m)`, 0 failed, at the merged HEAD.

**File size:** no file this PR creates or grows passes 400 lines. The largest are `DashboardAppearanceEditor.tsx` at 369 (was 327), `DashboardProtocol.scala` at 328 and `DashboardService.scala` at 325. `DESIGN.md` was already a long doc.

**Process deviations the evaluator was asked about: no defect remains.**
- The hook-bypassed red commit `bc9a8fdaa` leaves nothing behind. The merged tree is lint, format and typecheck clean.
- `red-run-1.txt` honestly records a compile-only red. Mutations M1 to M3 (`mutations.md`) supply the behavioural red, one failing test per guarded path.
- The `cat >>` append to `App.dashboardCanvas.css` (lines 106 to 125) is Prettier-clean and correctly scoped.

**Visual judgment against the running app.**
- I ran a separate Playwright context against port 7515 only. The shared MCP browser was not used, because a session cookie on `localhost` would collide with other lanes.
- Over a photo-like image, both themes, at 1280 and 390 px:
  - The panels and the scrim read well (`EV/shots/app-photo-light-1280.png`, `app-photo-light-390.png`).
  - The editor's Image tab, preview, Replace image control and Cover/Contain control match the sibling kinds (`EV/shots/editor-light-1280.png`).
  - The pinned header and filter band over a black image in light theme is a lighter inset that reads as deliberate table chrome (`EV/shots/app-black-light-1280.png`).
  - The 390 px chip-row band over a white image in dark theme is a heavy full-width black bar. It is acceptable as an extension of the header chrome (`EV/shots/app-white-dark-390.png`).
- **But two text surfaces that sit directly on the canvas were missed by the "text outside panels" enumeration (D5 / `round-trips.md`).** I measured both from rendered pixels, ran each twice with identical numbers, and they fail badly over an image:

| Surface | Image | Theme | Text contrast (1280 and 390 px, identical) | Same surface over the HEL-2029 gradient |
| --- | --- | --- | --- | --- |
| `.cross-filter-indicator` (HEL-588, rendered in `.panel-list` above the grid) | white `#fbfbfb` | dark | **1.00:1** | 5.18:1 |
| | black `#040404` | light | **1.15:1** | 9.31:1 |
| | yellow `#f4d35e` | dark | **1.37:1** | 5.18:1 |
| `.status-message--error` ("Failed to load panels." and its Retry button, `PanelList.tsx:220`) | yellow `#f4d35e` | dark | **1.68:1** | 2.12:1 |
| | white | dark | **2.28:1** | 2.12:1 |
| | black | light | **3.11:1** | 3.22:1 |

- `EV/measure-cross-filter.json`, `EV/measure-status-message.json`, the scripts `EV/probe2.mjs` and `EV/probe3.mjs`, and the screenshots `EV/shots/xf-white-dark-1280.png`, `EV/shots/err-yellow-dark-1280.png` and `EV/shots/err-white-dark-390.png` hold the evidence. In the screenshots the indicator's text cannot be seen, and the Retry label is nearly invisible.
- Disclosure: the cross-filter row used the real stylesheet and class names (`.cross-filter-indicator` and `__text`). I injected its markup into the live `.panel-list` rather than driving a chart click. The error banner is the real component, triggered by a mocked `500` on the panel-list request.
- **The cross-filter failure is new with the image kind.** It passes on the gradient because the gradient is bounded. Both surfaces paint a translucent tint (`--app-accent-dim` at 8 to 10%, `--app-error-surface` at 10 to 14%) with theme text over an unbounded image.
- **The error-banner shortfall partly predates this PR**: 2.12:1 and 3.22:1 on the gradient. The image makes it worse (1.68:1).
- This breaks the DESIGN.md carve-out the PR amended itself ("No other surface is exempt") and the D5 promise to plate text that sits directly on the canvas.

### Verdict: REFUTE

### Change Requests

1. **Plate the cross-filter indicator on image canvases** in `frontend/src/app/App.dashboardCanvas.css`, next to the selectors at lines 112 to 114. Add `[data-dashboard-canvas="image"] .cross-filter-indicator`. Its tint has to sit over an opaque `--app-bg` (for example `background: linear-gradient(var(--app-accent-dim), var(--app-accent-dim)), var(--app-bg)`) so the selection cue survives. Text must reach at least 4.5:1 over a black and a white image in both themes. Today it measures 1.00:1 (dark over white) and 1.15:1 (light over black); see `EV/measure-cross-filter.json`.
2. **Plate the panel-list error state on image canvases** the same way: `[data-dashboard-canvas="image"] .status-message`, with the `--app-error-surface` tint over an opaque `--app-bg`. The message text and the Retry button must reach 4.5:1. Today the worst case is 1.68:1 (dark over yellow); see `EV/measure-status-message.json`.
3. **Re-derive the "text outside panels" enumeration** in `round-trips.md` from the children of `.panel-list`, `.app-content` and `.public-dashboard-canvas`, not from the elements already known. The current list omits `CrossFilterIndicator` and `StatusMessage`, both rendered in `PanelList.tsx` between lines 199 and 290. Record each one as plated or as opaque, with the reason. Extend `e2e/hel2083-image-plates.spec.ts` with these two surfaces, over a black and a white image in both themes at 1280 and 390 px, checking plate opacity and text contrast as the existing plate cases do. Record a mutation that drops each new selector and goes red.
4. **File a follow-up** (Platform Readiness, under the CONTRIBUTING follow-up policy) for the error banner on the HEL-2029 gradient canvas: 2.12:1 in dark and 3.22:1 in light, measured. That part predates this PR and is not this PR's to fix. Do not widen this PR to gradients.

### Non-blocking notes

- In `contain` mode, the share view's empty-state plate is the same `--app-bg` as the letterbox. On a phone it reads as a white tab cut into the top of the image (`EV/shots/share-empty-light-390.png`). This is cosmetic and only happens for an empty shared dashboard.
- The evaluator's remaining note still stands: reuse one upload-error constant between `DashboardImageBackgroundEditor.tsx` and `ImageEditor.tsx`.
- Gate defect check: no report here relies on mtime ordering. All the evidence I cite is content (JSON measurements, scripts, screenshots).
