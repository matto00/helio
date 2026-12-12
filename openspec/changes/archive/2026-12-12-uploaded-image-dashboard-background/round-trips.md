# Round trips (HEL-2083)

Enumeration re-derived by grep on a2eb694ea. The guard is `DashboardCanvasUploadGuard.check(canvas, dashboardOwner)`;
`ImageUploadRepository.existsOwnedBy(id, ownerId)` runs in the DASHBOARD OWNER's user context
(`ctx.withUserContext(owner)`, the HEL-1784 precedent) with an explicit `owner_id` predicate. Decision: user context, not
the privileged pool (design D2 stated both; the skeptic's non-blocking note asked for one). The owner id is the stored
dashboard's `ownerId` (update, duplicate) or the importing user (import), never the caller of an editor PATCH and never
anything from the request (C19).

## Write sites (a persisted appearance)

| Site | Guard | Test |
| --- | --- | --- |
| `PATCH /api/dashboards/:id` and its `/update` alias, owner: `DashboardService.update` -> `DashboardWrites.applyUpdate` | `canvasGuard.check(appearance.canvas, existing.ownerId)` at the top of `applyUpdate`, after the 404 and (non-owner) 403 decisions | `ApiRoutesDashboardImageCanvasSpec`: own upload stored; foreign and missing upload the one fixed `400`, nothing written; invalid `fit` / URL `uploadId` `400` naming the field |
| `PATCH` by an editor grantee (same `applyUpdate`, after `requireAccess` returned a non-viewer) | same call; owner = `existing.ownerId`, so the editor's own upload is refused | same spec: editor's own upload `400`; editor re-sending the owner's stored canvas succeeds |
| `PATCH` by a viewer | not reached: `Forbidden` is returned before `applyUpdate` | same spec: `403` for an owner's, a foreign and a missing id, nothing written |
| Patch-set forward apply (`PatchSetApplyForward` -> `dashboardService.update`) | same `applyUpdate` | covered by the same call path (no separate test: it has no code of its own) |
| Patch-set rollback (`PatchSetApplyRollback.fullDashboardInverse` -> `dashboardService.update(..., RestorePriorStored)`) | same `applyUpdate` | `DashboardImageCanvasRestoreSpec`: a canvas seeded directly in the DB naming a foreign upload (the API cannot produce one) is refused with the fixed `400` and nothing is written; an owned canvas restores |
| Patch-set undo (`PatchSetUndoInverse.fullDashboardInverse` -> `PatchSetUndoRestorers` -> `dashboardService.update`) | same `applyUpdate` | same spec, undo inverse |
| Dashboard proposal layout follow-up, `AutoLayoutService` | none needed: `AutoLayoutService.writeFields` writes layout only (`appearance = None`) | n/a |
| `DashboardService.duplicate` (owner only; the copy keeps the source canvas) | `canvasGuard.check(source.appearance.canvas, source.ownerId)` before `dashboardRepo.duplicate` | `ApiRoutesDashboardImageCanvasSpec`: owned image copied identically; a seeded foreign canvas is `400` and no dashboard is created |
| `DashboardService.importSnapshot` -> `DashboardSnapshotImport.importSnapshot` | `canvasGuard.check(canvas, user.id)` before `validateImportPanels`; the importer becomes the owner | same spec: own upload round-trips; a foreign upload is the fixed `400` and creates no dashboard |
| `DashboardService.create` / `DashboardWrites.insertNew` | none needed: always `DashboardAppearance.Default` | n/a |
| `DashboardRepository.insert` | one caller, `insertNew` | n/a |

Every row that has a guard call has a per-row mutation in `mutations.md` (M1 update/editor/rollback/undo, M2 duplicate, M3
import).

## Deliberately unguarded

- Patch-set PREVIEW projections (`PatchSetPreviewDashboardProjection`, `PatchSetPreviewProjection`) persist nothing. A
  preview of an image canvas naming a foreign upload looks fine and then fails on apply with the fixed `400`.
- Reads (`decodeLenient`) never re-check ownership: no state exists in which a stored image canvas names a foreign upload,
  because every write above is guarded.

## Out-of-panel text on an image canvas (task 3.3)

Opaque `--app-bg` plate (`App.dashboardCanvas.css`, image canvases only: `[data-dashboard-canvas="image"] ...`):

| Host | Element | Why it sits on the canvas |
| --- | --- | --- |
| `.app-content` (app, desktop and phone) | `.ui-empty-state` (zero-dashboard, zero-panel, shared-only empty states) | text directly on the canvas |
| `.app-content` (phone shell) | `.dashboard-refresh-line` | the phone's refresh line sits above the stack |
| `.app-content` (phone shell) | `.dashboard-chip-row` | the phone's dashboard chips |
| `.public-dashboard-canvas` (share view) | `.ui-empty-state` (`EmptyState` for no panels) | text directly on the canvas |

Scope (cycle 2): the empty-state rule excludes in-panel empty states (`:not(.panel-grid-card .ui-empty-state)`: the
removed-panel state, `GroupRenderer`'s empty group), which sit in an already scrimmed card; the refresh line pads
sideways only (`padding: 0 var(--space-3)`) because it is a fixed-height slot and vertical padding would have grown it
and moved the cards. Measured in `hel2083-image-plates.spec.ts` (every plate: opaque `--app-bg`, text at least 4.5:1 on
it, the pixel under it the theme base): the 390 px refresh line and chip row, and the share view's `.ui-empty-state` at
1280 and 390 px, over a black and a white image in both themes; the in-panel empty state is asserted plate-free.

### Re-derived from the children (skeptic final 1)

The list above was built from the elements already known, and missed two. Re-derived from the rendered children of
`.app-content` (`App.tsx`), `.panel-list` (`PanelList.tsx` lines 199-290) and `.public-dashboard-canvas`
(`PublicDashboardViewerPage.tsx`), each classified by its own stylesheet. "Opaque" = paints its own opaque surface token
(`--app-surface`, `--app-surface-strong`, `--app-surface-soft`: all opaque hex in `theme.colors.css`).

| Parent | Child | Class | Reason / evidence |
| --- | --- | --- | --- |
| `.app-content` | `.app-content__sr-heading` | no ink | visually hidden |
| `.app-content` | `ErrorBoundary` card | opaque | `.error-boundary__card` is `--app-surface` |
| `.app-content` | `PageSuspenseFallback` / skeletons | no text | a spinner and skeleton shapes, no text to read |
| `.panel-list` | `DashboardRefreshLine` (phone) | plated | `--app-bg` plate, measured (plates spec) |
| `.panel-list` | `DashboardChipRow` (phone) | plated | `--app-bg` plate, measured |
| `.panel-list` | `PanelListZoomWidget` | opaque | `.panel-list__zoom-widget` is `--app-surface-strong` |
| `.panel-list` | `OutputPicker` | modal | `Modal` paints its own opaque surface |
| `.panel-list` | `StatusMessage` error row | plated (new) | translucent `--app-error-surface` over the canvas; plate keeps the tint over `--app-bg` (`.panel-list > .status-message--error`). The sidebar lists' `StatusMessage` is outside the canvas and not touched |
| `.panel-list` | `FirstRunDropZone` | opaque | `.first-run-drop` is `--app-surface`, its target `--app-surface-soft` |
| `.panel-list` | `OnboardingChecklist` | opaque | `.onboarding-checklist` is `--app-surface` |
| `.panel-list` | `CrossFilterIndicator` | plated (new) | translucent `--app-accent-dim` over the canvas; plate keeps the tint over `--app-bg` |
| `.panel-list` | zoom container: panel cards | scrim | the 82% scrim, measured in the readability spec |
| `.panel-list` | zoom container: `PanelListEmptyStates` | plated | `.ui-empty-state`, canvas level |
| `.panel-list` | zoom container: in-card empty states | no plate, by rule | inside an already scrimmed card (`:not(.panel-grid-card .ui-empty-state)`) |
| `.public-dashboard-canvas` | `EmptyState` (no panels) | plated | `.ui-empty-state`, measured |
| `.public-dashboard-canvas` | panel grid / stack, story items | scrim | cards, as in the app |

Measured (`hel2083-image-tinted-rows.spec.ts`, 16 tests): over a black and a white image, both themes, 1280 and 390 px, the
pixel inside each new row is the theme base plus its small tint (identical for both images: light `[245,232,220]`
cross-filter and `[237,222,217]` error; dark `[38,25,14]` and `[47,29,25]`), and every text the row paints (the
indicator's text, value and clear button; the error's message and Retry button) meets 4.5:1 against it. The cross-filter
row is the real component reached by a real pie-slice click, Inspect and "Filter dashboard"; the phone case sets it at
1280 and narrows the window. The error row is the real component under a mocked 500 for the panel list. With the rules
removed (M8, M9) the same pixel is the image (`[250,237,227]` over white in dark theme, `[23,12,5]` over black in light):
the skeptic's failure reproduced.

Not plated, with the reason: the dashboard meta row, the tab bar and `.app-command-bar` paint their own opaque
`--app-surface` outside `.app-content`; the zoom pill paints its own surface; the share viewer's denied state is not
rendered over a canvas (it is outside `.public-dashboard-canvas`). The `contain` letterbox is the `--app-bg` the body
paints beneath (no host paints a colour of its own); `hel2083-image-background.spec.ts` samples that pixel on the share view.
