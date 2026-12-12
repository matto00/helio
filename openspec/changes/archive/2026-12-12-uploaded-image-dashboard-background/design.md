# Design: uploaded-image dashboard background (HEL-2083)

## Context

See proposal.md for the motivation. HEL-2029 slice A is the base. Its design is
`openspec/changes/archive/2026-12-11-custom-dashboard-backgrounds/design.md` (D1-D8), and this design only states
what changes. Facts below were verified on main a2eb694ea; premise evidence is in
`.concertino/runs/HEL-2083/evidence/premise-validation.md`.

- `DashboardCanvas` (`backend/src/main/scala/com/helio/domain/model/DashboardCanvas.scala`, 87 lines) is a sealed trait
  with `Gradient` and `Texture`. `decode` is strict and names the field; `decodeLenient` reads a stored value that no
  longer parses as absent. Appearance is a JSON text column, so a new kind needs **no migration**.
- Every canvas-decoding caller: `DashboardServiceValidation` (`normalizeAppearance`, `decodeCanvas`,
  `validateSnapshotPayload`), `DashboardSnapshotImport`, `DashboardSnapshotRepository` (duplicate `:113` encode,
  import `:160` lenient), `PatchSetPreviewDashboardProjection`, `PatchSetPreviewProjection`, `PanelServiceHelpers`,
  `PatchSetUndoInverse:98`, `PatchSetApplyRollback:357`. The executor re-greps; the list is a starting point.
- `DashboardService.update` admits the owner and editor grantees (viewers `403`), and calls `writes.applyUpdate`.
  `duplicate` is owner-only and the copy has the same owner. Import makes the caller the owner.
- Uploads: `POST /api/uploads/image` (`UploadRoutes`, 10 MiB default, png/jpeg/gif/webp) creates an `image_uploads` row
  (`id` UUID string, `owner_id`). `image_uploads` is FORCE RLS. `GET /api/uploads/image/:id` (`PublicUploadRoutes`) is
  **unauthenticated**: the UUID is the access capability (HEL-246 design D2), and `ImageUploadService.find` reads the
  metadata on the privileged pool. Image panels already expose upload ids to everyone who can see the panel.
- Share view: `PublicDashboardBackground(color, gridColor, canvas)` is built in `DashboardProtocol` with
  `canvas = appearance.canvas.map(DashboardCanvas.encode)`. That passes through EVERY field of every kind, so a new
  field would leak automatically. This change replaces it with an allow-list encoder.
- Frontend: `theme/dashboardCanvas.ts` (265 lines) is the pure resolver; `App.dashboardCanvas.css` holds every
  dashboard-canvas rule; `useDashboardCanvasStyle` feeds `App.tsx`, `PanelList.tsx` and the share viewer. The editor is
  `DashboardAppearanceEditor.tsx` (327 lines) with `DashboardBackgroundKindPicker.tsx` and `DashboardGradientEditor.tsx`.
  The share viewer parses `dashboardBackground` in `features/dashboards/services/` (`publicDashboardBackground`,
  contract test reads the seam fixtures).
- HEL-2024 (unused-image deletion) is unbuilt. Owner ruling 2026-12-12: store a bare `uploadId`; no deletion test here;
  HEL-2024 has a comment naming `appearance -> canvas -> uploadId` (posted).

## Goals / Non-Goals

**Goals:** the image kind end to end (validation, ownership on every write, painting in app and share view, scrim,
editor, schema, seam fixture).

**Non-Goals:**

- No deletion pass and no reference-check code (HEL-2024).
- No MCP tool or proposal support for backgrounds (HEL-2084). Those paths must still not be able to write an image
  canvas without the ownership check (D2's choke point covers them if they reach a dashboard write).
- No change to how uploads are served or authorised (the UUID capability model stays).
- No image editing (crop, position, blur, tint controls). Position is fixed at centre.
- The phone editor entry point stays unreachable, as in HEL-2029 D7.

## Decisions

### D1. Wire and domain shape

`{"kind": "image", "uploadId": "<canonical lowercase UUID>", "fit": "cover" | "contain"}`.

- `DashboardCanvas.Image(uploadId: String, fit: String)`, strict decode like the other kinds: unknown key, a missing
  or non-string field, a non-UUID `uploadId` (parsed with `java.util.UUID` and compared to its canonical lowercase
  form, so `/api/uploads/image/<id>` or a URL is `400 canvas.uploadId ...`), an unknown `fit` -> `400` naming the field.
  Stored lowercase.
- Bare id, never a URL (owner ruling): one JSON path, `appearance -> canvas -> uploadId`, for HEL-2024 to match.
- Schema: a third `oneOf` branch in `dashboard-appearance.schema.json#/$defs/canvas` with `uploadId`
  `format: uuid` plus a lowercase UUID `pattern`, `fit` enum. The public panel list schema's `dashboardBackground`
  description is updated to name the image fields.
- Rejected: storing `imageUrl` like the Image panel. A URL can point anywhere (an external tracker pixel would then be
  loaded by every share viewer), and it is harder for HEL-2024 to match.

### D2. Ownership check: one guard at the persistence choke points

The rule: an image canvas may be persisted on dashboard D only when `image_uploads.id = uploadId AND
image_uploads.owner_id = D.owner_id`. It is the DASHBOARD OWNER, not the caller, so an editor cannot attach their own
upload (that would put an editor-controlled object on the owner's dashboard and couple it to the editor's account
lifetime) and cannot probe the owner's uploads either.

- **Where.** A single `DashboardCanvasUploadGuard` (service layer) with
  `check(canvas: Option[DashboardCanvas], dashboardOwner: UserId): Future[Either[String, Unit]]`. Non-image canvases
  pass without a query. It reads `image_uploads` in the DASHBOARD OWNER's user context with an explicit `owner_id`
  predicate (the caller's RLS context cannot see the owner's uploads when the caller is an editor; see "Lookup
  context" below). Add `ImageUploadRepository.existsOwnedBy(id, ownerId)`.
- **Call sites.** The guard runs immediately before every persistence of an appearance, with the dashboard's STORED
  owner (or, for a new dashboard, the user it is created for). Skeptic round 1 traced the writers: every appearance
  write goes through `DashboardService.update` -> `DashboardWrites.applyUpdate` -> `DashboardRepository.writeFields`
  (PATCH, patch-set forward apply, rollback, undo, the proposal layout follow-up), plus
  `DashboardSnapshotRepository.duplicate` and `.importSnapshot`. `create` takes no appearance. So the choke points are:
  - `DashboardService.update`, in both branches, strictly AFTER the access decision: a stranger gets `404` and a
    viewer gets `403` before the guard is ever consulted, so a viewer cannot learn whether a known upload id is the
    owner's (a `400`-vs-success oracle). In the owner branch it runs after `existing` is loaded; in the editor branch
    after `accessChecker.requireAccess` returned a non-viewer role, immediately before `writes.applyUpdate`. A test
    pins that a viewer PATCH with an image canvas is `403` for an owner's, a foreign and a missing upload id;
  - import (`importSnapshot`: the importer);
  - duplicate (the source owner; always passes today since the copy keeps the owner, but it is checked so a future
    cross-owner copy cannot skip it);
  - patch-set apply, rollback and undo, and any other path the executor's enumeration finds (dashboard create with an
    appearance, proposal create). A path that cannot reach the guard must reject `kind: "image"` outright with the same
    `400`.
  The executor re-greps and records the full enumeration (site, how it is guarded, the test that proves it) in
  `round-trips.md` as HEL-2029 D2 did. A test per row; a mutation that removes the guard call at a row turns that
  row's test red. For duplicate, rollback and undo the API cannot produce a stored foreign-upload canvas, so those
  rows' tests seed one directly in the DB (stated in `round-trips.md`), otherwise their mutation tests are vacuous.
- **Lookup context.** `existsOwnedBy(id, ownerId)` reads with the explicit `owner_id` predicate. It runs in the
  dashboard owner's user context (`withUserContext(owner)`, which `ImageUploadRepository` already uses; the HEL-1784
  form-append precedent), so RLS and the predicate both scope it. RLS does not run in dev or CI, so the predicate is
  what tests prove. `round-trips.md` also states: a rollback or undo restoring a seeded foreign canvas is refused with
  the fixed `400`, and patch-set PREVIEW projections persist nothing and are deliberately unguarded (a foreign image
  previews and then fails on apply).
- **Message.** One fixed string for every failure (`canvas.uploadId does not name an image you can use as this
  dashboard's background`), the same for "no such upload" and "someone else's upload", so the route is not an
  existence oracle for upload ids. `400`, nothing written.
- **Race.** `image_uploads` rows never change owner and are deleted only by the owner's account cascade (which also
  deletes the owner's dashboards), so a check-then-write gap cannot attach a foreign upload. No transaction coupling
  is needed. If HEL-2024 ships later, its own `NOT EXISTS` reference check protects a background from deletion.
- **Import/duplicate of a foreign upload: reject, not drop.** HEL-2029's rule is "reject, never coerce", and a silent
  drop would lose data without telling the user. A same-account export/import round-trips. A cross-account import of an
  image-background dashboard is refused with the fixed `400`; the user can remove the canvas from the file. This is
  cheap to reverse (no stored data depends on it), so it is decided here, not escalated.
- **Stored reads are not re-checked.** A read decodes leniently as today. There is no state in which a stored image
  canvas names a foreign upload, because every write is guarded.
- Rejected: a database trigger on `dashboards`. It would cover every path mechanically but needs a migration, a
  SECURITY DEFINER function to see across RLS, and error mapping from SQLSTATE to a field-named `400` on every route.
  The guard plus the enumeration table plus per-row mutation tests is the smaller change with the same proof.

### D3. Who sees what

| Caller | Route | Image canvas fields |
| --- | --- | --- |
| Owner, editor, viewer grantee | dashboard list / PATCH response (`DashboardAppearanceResponse`) | `kind`, `uploadId`, `fit` |
| Owner, grantee, share-token viewer, anonymous on a public dashboard | `GET /api/dashboards/:id/panels` `dashboardBackground.canvas` | `kind`, `uploadId`, `fit` |
| Anyone with the id | `GET /api/uploads/image/:id` | the bytes of that one upload |

`DashboardProtocol` gets a `publicCanvas(canvas): JsObject` allow-list encoder that writes each kind's fields by name
(gradient: `kind`, `stops`, `direction`; texture: `kind`, `texture`; image: `kind`, `uploadId`, `fit`), used for
`PublicDashboardBackground`. It never calls `DashboardCanvas.encode`. The public test asserts the exact key set per
kind. Its proof is a recorded mutation (a sealed case cannot be extended from a test): make
`PublicDashboardBackground` delegate to `DashboardCanvas.encode` and add an extra key to `Image`'s `encode`; the
exact-key-set public test must turn red. Recorded in `mutations.md`.

**How a share viewer loads the image:** through the existing unauthenticated `GET /api/uploads/image/:id`. Knowing one
upload id gives access to that upload only; ids are random UUIDs, so it confers nothing about any other upload. This is
the same exposure an Image panel on a shared dashboard already has. No new serving route, no signed URL.

**Seam.** `shared-test-fixtures/dashboard-background/image.json` is written by the existing seam spec from the real
route (owner, share-token and anonymous public callers), with the exact key set asserted. The frontend contract test
parses it through the viewer's own parser; the fixture validates against the schema.

### D4. Painting

- **URL construction (skeptic round 1).** In prod the SPA is on Firebase Hosting with no `/api` rewrite and the
  backend is a cross-site origin reached only through `API_BASE_URL` (`frontend/src/config/env.ts`). A root-relative
  URL would resolve to Firebase and paint nothing, while dev and e2e (Vite proxy) pass. So the one URL builder is
  `` `${API_BASE_URL}/api/uploads/image/${uploadId}` ``, used by the resolver (both hosts) and the editor preview. A
  resolver unit test with a non-empty mocked `API_BASE_URL` (the jest `config/env` -> `envMock.ts` mapper) asserts the
  emitted `--dashboard-canvas-image` value. (`PublicUploadRoutes` sends no CORP header and the HTML has no CSP, so a
  cross-origin CSS background image loads.) The existing Image panel and markdown rewrite also emit root-relative
  upload URLs; that is outside this ticket and is raised as follow-up triage.
- **UUID guard choke point.** The resolver `theme/dashboardCanvasImage.ts` is the single enforcing point for BOTH
  hosts: the authenticated app passes the Redux appearance unparsed into `useDashboardCanvasStyle` ->
  `resolveDashboardCanvas`, so the guard must live there. It checks `uploadId` against the lowercase UUID pattern and
  `fit` against the enum before building `url("...")`; anything else resolves as no canvas (fail closed), so a server
  bug can never inject CSS. The share parser (`parseDashboardCanvas`, `publicDashboardService.ts`) checks the same
  pattern as an additional layer. A unit test feeds the resolver a hostile id (`x") ; background: red; ("`) and
  asserts no image is emitted.
- **Resolver.** The image case moves into a new `theme/dashboardCanvasImage.ts` so `dashboardCanvas.ts` stays under
  ~400 lines. It returns `data-dashboard-canvas="image"`, `--dashboard-canvas-image: url(...)`,
  `--dashboard-canvas-size: cover | contain`, `background-position: center`, `no-repeat`, and the theme `--app-bg`
  underneath (the `contain` letterbox).
- **Hosts.** App: `.app-content` as HEL-2029 D3 (default attachment). Share view: the fixed `::before` of
  `.public-dashboard-canvas` (D6 of HEL-2029). Both rules in `App.dashboardCanvas.css`.
- **Loading and failure.** Until the image loads (and if it 404s), the theme background shows. The scrim is already
  on, so text is readable throughout.

### D5. Always-on scrim and adapted colours

- An image is **strong in both themes, always**, so `data-dashboard-scrim` is always set (the HEL-2029 82% scrim on
  `.panel-grid-card`, same selectors).
- **Worst-case samples.** The scrim composite over a pixel p is `0.82 * app-bg + 0.18 * p` per sRGB channel. Relative
  luminance is increasing in each channel, so the composite's luminance over any image lies between the composite over
  `#000000` and over `#ffffff`. Contrast against a fixed text colour is monotonic in backdrop luminance on each side of
  the text's own luminance, so its minimum over any image is at one of those two samples. The resolver therefore uses
  exactly those two samples (composited) as the D4 backdrop list for adaptation (`pickReadableColor` over the sample
  list, tones also under their washes, as HEL-2029). This proof goes in a code comment and a unit test that checks it
  numerically on a sweep of grey and saturated pixels.
- If 82% does not meet body 4.5:1 at one extreme in some theme, the scrim alpha for images is raised (never a floor
  lowered) and recorded here.
- **Pinned and sticky cells.** The mean colour of the image is unknown to CSS. Pinned body cells and the header on an
  image canvas use the scrim composite over the theme background (`--canvas-pinned-bg: var(--app-bg)`-derived opaque
  fill), i.e. the image's contribution is dropped. The band between a pinned cell and the scrimmed card beside it is
  then at most 18% of the image's local range (the scrim's transparency). It is measured over a light and a dark image
  and recorded. **Measured (cycle 2, `hel2083-image-plates.spec.ts`, a pinned body cell at the bottom of a scrolled
  table vs the cell beside it, solid black `#040404` and white `#fbfbfb` images, 1280 and 390 px identical to 0.1):**
  light theme, black image: pinned `[244,242,237]` (the theme base) beside `[200,198,194]`, delta 43.96 (the scrim's 18%
  of the base-to-pixel distance is 43.2); light, white image: delta 3.29 (2.52); dark, black image: delta 2.71 (1.98);
  dark, white image: delta 43.67 (42.84). The test asserts the pinned cell is the theme base (within 3) and the delta is
  within 4 of that 18% figure. The worst band is therefore about 44 levels of 255 (17%), the scrim's own transparency,
  as predicted; JSON evidence in `e2e-evidence/HEL-2083/pinned-*.json`. Rejected: sampling the image's mean on a `<canvas>` in the browser (extra decode work, a
  reflow-dependent async value in the paint path, for a band that is already bounded by the scrim).
  The proof comment states the same-side condition: both samples pass 4.5:1 for the colour, and the samples'
  luminance span ratio (skeptic-measured 1.55 light, 1.71 dark) is below 20.25, so no text luminance can sit between
  two passing samples while failing in between.
- **Text outside panels (skeptic round 1).** The dashboard meta row, empty state and chips in the app, and the share
  view's `EmptyState` and viewer chrome (`PublicDashboardViewerPage.tsx`, over `.public-dashboard-canvas`), sit directly
  on the canvas and keep the theme `--app-text-muted` (the adapted rebinding is scoped to cards). A translucent scrim
  backing is NOT enough: light `#645e56` over the 82% composite over black is 3.77:1. On an image canvas only, each
  such element gets an **opaque `--app-bg` backing** (inside its own padding, the panel radius), where the theme text
  tokens already pass by construction. The executor enumerates the elements over both hosts (`.app-content` and
  `.public-dashboard-canvas`) in `round-trips.md`, and e2e measures their text at 1280 and 390 px over a black and a
  white image in both themes.
- **`contain` letterbox specificity.** The image rule must win over the per-user `:root[data-canvas]` canvas styles,
  so the letterbox is `--app-bg`, not the user's tonal canvas; a CSS test or e2e sample asserts the letterbox pixel.
- **DESIGN.md.** The scrim carve-out (HEL-2029 D8) is amended to say an image background is always strong, and the
  out-of-panel backing is listed as part of the same carve-out.

### D6. Editor

- `DashboardBackgroundKindPicker` gains **Image**. A new `DashboardImageBackgroundEditor.tsx` holds: an upload
  control reusing the client upload call the Image panel editor uses (`POST /api/uploads/image`), a preview thumbnail,
  and a Cover / Contain `SegmentedRadioGroup`. Shared components and tokens only.
- Owner only: for an editor grantee the Image option is shown only when the dashboard already has an image (to keep it)
  and the upload control is replaced by the line "Only the dashboard owner can change the background image." The
  server rule (D2) is the enforcement; the UI only avoids a guaranteed `400`.
- Upload errors (size, type) show the existing upload error copy. A failed save shows the `400` message.
- Preview and cancel keep `canvas` exactly (HEL-2029 D2 frontend table gets the image rows).

## Risks / Trade-offs

- [A cross-account import of an image-background dashboard now fails] -> fixed message names `uploadId`; the export
  still works; recorded as a decision (D2).
- [An editor cannot set an image background] -> stated in the UI; the owner can.
- [Pinned-cell band over a high-contrast image] -> bounded by the scrim (at most 18% of the local range), measured and
  recorded.
- [Large uploads slow the dashboard's first paint] -> the 10 MiB upload cap applies; the theme background shows until
  load. No resizing in this ticket.
- [An upload chosen in the editor and then cancelled leaves an unreferenced `image_uploads` row] -> HEL-2024's
  cleanup covers it once built; until then it is the same as an Image panel upload that is cancelled.
- [`GET /api/uploads/image/:id` sends no `Cache-Control`, so a large background is re-fetched per share view load] ->
  not changed here; raised as follow-up triage.
- [HEL-2024 ships without reading the comment] -> the comment on HEL-2024 names the JSON path and the integration case.

## Migration Plan

No migration. Rollback: an older build reads an image canvas leniently as absent (its `decode` rejects the kind), so a
rollback shows the flat colour or default; nothing breaks.

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` file or script the pre-commit hook invokes is expected to change. If Execution touches
one, this section must be filled in with the five questions before Delivery.
