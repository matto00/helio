## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD a2eb694eabe5aae34a005e36ad8c80ccac61ef34 (the change dir is untracked; artifacts read from the worktree).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/uploaded-image-dashboard-background/HEL-2083`.

### What I verified (with evidence)

- **Canvas domain and decode.** `backend/.../domain/model/DashboardCanvas.scala` (87 lines) is a sealed trait with
  `Gradient` and `Texture`, plus strict `decode` and `decodeLenient`. The stored appearance is read through
  `DashboardProtocol.scala:286` (`decodeLenient`), so the D1 "no migration, older build reads it as absent" claim holds.
  Upload ids are `UUID.randomUUID().toString`, which is lowercase canonical (`ImageUploadService.upload`), so D1's
  canonical-lowercase check matches every real id.
- **Write-path enumeration (D2), traced independently.** Every appearance write reaches `DashboardRepository.writeFields`
  through `DashboardWrites.applyUpdate`, called only from `DashboardService.update` (`:222` owner, `:228` editor).
  `update` is the single entry for PATCH `/:id` and `/:id/update` (`DashboardRoutes.scala:99,110`), patch-set forward apply
  (`PatchSetApplyForward.scala:44`), rollback (`PatchSetApplyRollback.scala:105`), undo (`PatchSetUndoRestorers.scala:65`)
  and the proposal layout follow-up (`DashboardProposalService.scala:216`). `AutoLayoutService` calls `writeFields` with
  appearance `None`. `DashboardContentsOps` / `replaceContents` does not write appearance. `create` takes no appearance
  (`CreateDashboardInput`: name, ifExists, tag). The other two writers are `DashboardSnapshotRepository.duplicate` and
  `.importSnapshot` (via `DashboardSnapshotImport.importSnapshot`). The design's list is complete: update, import and
  duplicate are the three choke points.
- **Privileged lookup.** `ImageUploadRepository.findById` already reads on `withSystemContext`, and V128 grants
  `SELECT ON image_uploads` to `helio_privileged`, so the planned `existsOwnedBy` works in prod. The explicit `owner_id`
  predicate is the real guard. One fixed message for missing and foreign uploads, each a single indexed lookup, so there
  is no meaningful oracle.
- **Race claim.** Nothing deletes `image_uploads` rows except the owner FK cascade (V119). No dashboard
  ownership-transfer feature exists (grep finds none). The "no transaction coupling" argument holds.
- **Share encoder.** `PublicDashboardBackground.fromDomain` (`DashboardProtocol.scala:182`) does pass
  `DashboardCanvas.encode` straight through, as the design says. The allow-list encoder is warranted.
- **Scrim math.** I computed the 82% composite over #000 and #fff with the real palette (`theme/appearance.ts`,
  `panelReadableTones.ts` mirror). Script: `/tmp/claude-1000/s/333180554186/scratchpad/c.js`.
  - Light: body 9.85 / 15.27, muted `#645e56` 3.77 / 5.85, luminance span ratio 1.55.
  - Dark: body 17.09 / 9.99, muted `#aaa49c` 7.94 / 4.64, span ratio 1.71.
  - Body passes at 82% in both themes. Inside cards, adapted muted text is needed, and `adaptReadableTones` gives it.
  - The two-sample bound is sound here. The span ratio is far below the 20.25 needed for a text luminance to sit
    between two samples that both pass 4.5:1.
- **Pinned cells.** On a non-gradient canvas, the existing rule `[data-dashboard-scrim]:not([data-dashboard-canvas="gradient"])`
  (`App.dashboardCanvas.css:181-191`) sets `--panel-surface` to `color-mix(app-bg 82%, --dashboard-panel-backdrop)`. The
  backdrop defaults to `var(--app-bg)`, so on an image the pinned fill is opaque `--app-bg`, as D5 says. `--app-bg` lies
  channel-wise between the two samples, so the adapted colours hold on it.
- **Edit mode.** Edit-mode cards paint opaque `--app-surface` (CSS header comment, lines 10-12), so it is fine that the
  scrim applies in view mode only.
- **Share list layout (< sm).** The rows are opaque `--app-surface` (`PublicDashboardViewerPage.css:19-29`), so panel text
  there is safe.
- **Prod topology.** `frontend/firebase.json` has no `/api` rewrite: `**` goes to `/app.html`. `httpClient` uses
  `baseURL: API_BASE_URL`, and `cd-frontend.yml` sets `VITE_API_BASE_URL`. CLAUDE.md and `docs/deployment.md` state the
  frontend and backend are cross-site with no reverse proxy. `PublicUploadRoutes` sets no CORP header, and the HTML has
  no CSP, so a cross-origin CSS background image is allowed.
- **Scope.** About 3 backend sites, a new domain case and guard, an encoder, a schema and fixture, a resolver module, CSS,
  the editor, the parser, e2e and DESIGN.md. That is comparable to HEL-2029 slice A and fits one PR; no split needed.

### Verdict: REFUTE

### Change Requests

1. **D4: the image URL must carry `API_BASE_URL`. A root-relative URL paints nothing in prod.**
   - D4 builds `/api/uploads/image/<uploadId>` root-relative, for the app host, the share view and (implicitly) the
     editor preview.
   - In prod the SPA is on Firebase Hosting, with no `/api` rewrite (`frontend/firebase.json`). The backend is a
     cross-site Cloud Run origin, which the client reaches only through `API_BASE_URL` (`frontend/src/config/env.ts`,
     `services/httpClient.ts`).
   - A root-relative `url("/api/uploads/image/…")` therefore resolves to Firebase, which serves `app.html`. The image never
     loads, and D4's own failure mode ("the theme background shows") hides the problem.
   - Dev and e2e pass because Vite proxies `/api`, so no planned test can catch this. AC3 and AC4 would ship green and be
     broken in prod.
   - Required: specify that the resolver, the editor preview and the share view build
     `` `${API_BASE_URL}/api/uploads/image/${uploadId}` ``. Add a resolver unit test with a non-empty mocked
     `API_BASE_URL` (the jest `config/env` → `envMock.ts` mapper exists) that asserts the emitted
     `--dashboard-canvas-image` value.
   - The existing Image panel and the markdown `helio://` rewrite also emit root-relative upload URLs. That is outside
     this ticket; the orchestrator should file or route it under the follow-up policy.
2. **D5: the out-of-panel backing as specified cannot meet 4.5:1, and it misses the share view.**
   - D5 gives out-of-panel text "a backing (the same scrim colour …) so it meets 4.5:1 over black and white".
   - That text is outside `.panel-grid-card`, so it keeps the theme `--app-text-muted` (the adapted rebinding in
     `App.dashboardCanvas.css:138-154` is scoped to cards).
   - Measured: light-theme `#645e56` over the 82% composite over black is **3.77:1**.
   - Required: D5 must pick a mechanism that provably passes, and state it. Either:
     - an opaque `--app-bg` (or `--app-surface`) backing, where the theme tokens already pass; or
     - the adapted colours re-bound on those elements as well.
   - Also widen the enumeration from `.app-content` to the share view's `.public-dashboard-canvas`. The `EmptyState`
     ("Nothing to show yet") and any viewer chrome sit directly over the image there (`PublicDashboardViewerPage.tsx:167-178`).
3. **D2: the guard must run after the role check in `update`.**
   - "After `existing` is loaded" is ambiguous in the editor branch. If the guard runs before
     `accessChecker.requireAccess`, a viewer gets `400` (foreign) vs a successful pass (owner's), where they should get
     `403`. That lets a viewer test whether a known upload id belongs to the owner.
   - Required: state that the guard runs after the Viewer→403 decision (and after the 404 for strangers). Add a test that
     a viewer PATCH with an image canvas is `403` whether the id is the owner's, foreign or missing.
4. **D4: the UUID guard's location is misdescribed.**
   - D4 says "the parsers for the app and the share view both enforce it". There is no app-side canvas parser:
     `parseDashboardCanvas` is called only from `publicDashboardService.ts:46`. The authenticated app passes the Redux
     appearance unparsed into `useDashboardCanvasStyle` → `resolveDashboardCanvas`.
   - Required: name the resolver (`theme/dashboardCanvasImage.ts`) as the single enforcing choke point for both hosts,
     with the share parser as an additional check. Without this, an implementer reading D4 could put it in the share
     parser only and leave the app path unguarded against CSS injection.
5. **D3 / task 1.3: the "test-only domain field" proof cannot be implemented as written.**
   - `DashboardCanvas` is sealed, so a test cannot add a field to a case.
   - Today `publicCanvas` and `encode` produce identical output, so an exact-key-set test cannot distinguish them.
   - Required: replace it with a concrete, recorded mutation. Make `PublicDashboardBackground` delegate to
     `DashboardCanvas.encode`, and add an extra key to `Image`'s `encode`. The exact-key-set public test must turn red;
     record it in `mutations.md`.

### Non-blocking notes

- Instead of the privileged pool, `existsOwnedBy` could run `withUserContext(dashboardOwner)` (precedent: HEL-1784 runs
  form appends in the form owner's context). RLS and the explicit predicate would then both scope it. Either way the
  predicate is the guard; note that RLS does not run in dev or CI.
- The two-sample proof comment should state the same-side condition explicitly: both samples pass 4.5:1, and the
  samples' luminance span ratio (≤1.71 here) is below 20.25, so text luminance cannot lie between them.
- For the duplicate, rollback and undo rows, the mutation tests can only go red if the test seeds a stored foreign-upload
  canvas directly in the DB, because the API cannot produce one. Say so in `round-trips.md` so those rows are not
  vacuous.
- Uploading in the editor and then cancelling leaves an orphan `image_uploads` row. HEL-2024 will handle cleanup; it is
  worth one line in Risks.
- `GET /api/uploads/image/:id` sends no `Cache-Control`. A 10 MiB background is re-fetched on every share view load. This
  is a possible follow-up, not a blocker.
- `contain` letterbox: confirm the image rule's specificity beats the per-user `:root[data-canvas]` canvas style, so the
  letterbox is `--app-bg` and not the user's tonal canvas.
