## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD a2eb694eabe5aae34a005e36ad8c80ccac61ef34. The change dir is untracked, so I read the artifacts from the
worktree. Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/uploaded-image-dashboard-background/HEL-2083`.

### What I verified (with evidence)

**Round-1 change requests, checked against the revised text:**

1. **URL carries `API_BASE_URL`: addressed.**
   - D4 "URL construction" names one builder, `${API_BASE_URL}/api/uploads/image/${uploadId}`, used by the resolver on
     both hosts and by the editor preview.
   - Task 1.4 adds a resolver test with a non-empty mocked `API_BASE_URL`.
   - In the tree, `frontend/src/config/env.ts` exports `API_BASE_URL = VITE_API_BASE_URL ?? ""`, so dev and e2e (empty
     base, Vite proxy) still work.
   - The root-relative Image panel URLs (`ImagePanel.tsx:13-26`, `panelService.ts:130`) are named as follow-up triage.
2. **Out-of-panel text: addressed.**
   - D5 now rejects a translucent backing, citing the measured 3.77:1, and specifies an opaque `--app-bg` backing on
     image canvases only.
   - It covers both `.app-content` and `.public-dashboard-canvas`, enumerated in `round-trips.md`.
   - Task 4.2 adds an e2e measurement at 1280 and 390 px, over a black and a white image, in both themes.
3. **Guard order: addressed.**
   - D2 places the guard strictly after the 404 (stranger) and 403 (viewer) decisions in both branches. In the editor
     branch it runs after `requireAccess` returns a non-viewer role, immediately before `writes.applyUpdate`.
   - Task 1.2 and the new spec scenario "Viewer learns nothing about an upload id" pin a `403` for an owner's, a foreign
     and a missing id.
   - Matches the tree: `DashboardService.scala:225-227`, Viewer → Forbidden.
4. **UUID guard location: addressed.**
   - D4 names `theme/dashboardCanvasImage.ts` as the single enforcing point for both hosts. The share parser is an
     additional layer.
   - It is fail-closed, with a hostile-id unit test.
5. **Public key-set proof: addressed.**
   - D3 and task 1.3 replace the impossible "test-only field" with a concrete recorded mutation: delegate to
     `DashboardCanvas.encode` and add an extra key to `Image`'s encode. The red run is recorded in `mutations.md`.

**Independent cold review:**

- **Write-path enumeration re-derived.**
  - `DashboardRepository.insert` (`:194`) has one caller, `DashboardWrites.create` (`:36`), which always uses
    `DashboardAppearance.Default`.
  - `writeFields` callers are `DashboardWrites.applyUpdate` (`:64`) and `AutoLayoutService` (`:103`, appearance `None`).
  - The only other inserts are `DashboardSnapshotRepository` `:66` (duplicate; the copy keeps `sourceDash.appearance`
    and the same owner) and `:202` (import).
  - `DashboardContentsOps:70` inserts panels only.
  - `snapshotRepo.duplicate` has one caller (`DashboardService.scala:188`, owner-only).
  - The D2 choke-point list (update, import, duplicate) is complete.
- **Lookup feasibility.** `ImageUploadRepository` (`infrastructure/persistence/sources/`) already uses both
  `withUserContext` (`:32`) and `withSystemContext` (`:39`). `existsOwnedBy` can be built either way.
- **Editor role gating (D6) is implementable.**
  - The appearance editor mounts for every `canEdit` user (`DashboardMetaRow.tsx:201`), editors included, so the
    owner-only copy is needed.
  - The client has the role: `Dashboard.accessRole` (`features/dashboards/types/dashboard.ts:75`) and
    `state/dashboardAccess.ts`.
- **Scrim mechanics on an image.**
  - The scrim rule (`App.dashboardCanvas.css:162-176`) is keyed only on `[data-dashboard-scrim]`, so it applies to an
    image canvas once the resolver sets the flag.
  - The flat-composite rule (`:181-191`, `:not(gradient)`) sets `--panel-surface` to opaque `--app-bg`, because the
    backdrop defaults to `var(--app-bg)` (`:20`).
  - The only consumers of `var(--panel-surface` outside the grid layout are the pinned and header cells in
    `DataGrid.frame.css:217` and `TableRenderer.css:145-211`. D5's "pinned and sticky cells" bound covers every place
    that opaque fill paints; nothing else bands.
- **Resolver size.** `theme/dashboardCanvas.ts` is 265 lines. The split into `dashboardCanvasImage.ts` keeps it under
  ~400 (C16). `DashboardAppearanceEditor.tsx` is 327 lines. The new editor is a separate file, as task 3.4 says.
- **AC coverage.**
  - AC1: D1 and tasks 1.1/2.1.
  - AC2: D2, 1.2, 2.2, and the per-row mutations.
  - AC3: D4/D5, 1.4, 3.1-3.3, 4.2.
  - AC4: D3, 1.3, 3.5, 4.1.
  - AC5: 2.4 and 3.5.
  - AC6: D6 and 3.4.
  - Owner ruling: bare `uploadId` (D1), no deletion test (Non-Goals), HEL-2024 comment recorded.
  - No AC is uncovered, and I found no scope beyond the ticket.
- **Placeholders.** None blocking. "The executor re-greps" is backed by a required `round-trips.md` table with a test
  and a mutation per row, which is a concrete acceptance signal.

### Verdict: CONFIRM

### Non-blocking notes

- **Lookup context is stated two ways.**
  - D2 "Where" says `existsOwnedBy` reads "on the privileged pool".
  - D2 "Lookup context" prefers `withUserContext(owner)` "where the repo supports it". The repo supports it
    (`ImageUploadRepository.scala:32`).
  - Task 2.2 says "privileged pool".
  - Both are safe, because the explicit `owner_id` predicate is the guard either way. The executor should pick one and
    record it in `round-trips.md`; the HEL-1784 precedent favours user context.
- **Undo or rollback over a seeded foreign canvas.** The design implies the restore is refused with the fixed `400`.
  `round-trips.md` should state that outcome explicitly, so the seeded test asserts the refusal and not just "something
  failed".
- **Patch-set preview.** Preview projections (`PatchSetPreviewDashboardProjection`) do not persist, so they are
  correctly unguarded. A preview of an image canvas naming a foreign upload will look fine and then fail on apply. That
  is acceptable; one line in `round-trips.md` would stop a later reader from treating it as a missed site.
- **Final-gate check for the out-of-panel plates.** An opaque `--app-bg` plate behind the meta row, chips and the empty
  state is a visible design element over a photo. The final gate should judge its radius, padding and consistency
  across both hosts in screenshots (task 4.3), not just its contrast.
