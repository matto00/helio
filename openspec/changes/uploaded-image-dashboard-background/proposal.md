## Why

HEL-2029 slice A gave dashboards gradient and texture backgrounds. Users also want their own picture behind a
dashboard. An uploaded image is the first background kind that names a stored object, so it is also the first one with
an access-control question: a client must never be able to point its dashboard at someone else's upload.

## What Changes

- A fourth `canvas` kind, `{"kind": "image", "uploadId", "fit": "cover" | "contain"}`, stored in the existing
  `appearance` JSON column (no migration). The upload is referenced by bare id, never by URL.
- Every server path that persists a dashboard appearance checks that an image canvas's upload belongs to the dashboard
  owner; a failure is a `400` with one fixed, existence-neutral message.
- The app and the share view paint the image (cover or contain). An image background always gets the HEL-2029 panel
  scrim, and the subordinate text colours are adapted against the worst case of any image.
- The share panel list's `dashboardBackground.canvas` carries an image canvas field by field; the share view loads it
  through the existing unauthenticated `GET /api/uploads/image/:id`.
- The appearance editor gains an Image kind: upload through `POST /api/uploads/image`, a fit control, owner only.
- Schema, seam fixture (`image.json`) and client in the same change.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `dashboard-backgrounds`: a new image kind, its ownership check on every write, the always-on scrim for images, and
  what the share view carries for it.

## Impact

- Backend: `DashboardCanvas` (new case), `DashboardServiceValidation`, the dashboard write paths (update, import,
  duplicate, patch-set apply/rollback/undo), `DashboardProtocol` (public background), a new owner-scoped upload lookup.
- Frontend: `theme/dashboardCanvas.ts` (+ a split-out image module), `App.dashboardCanvas.css`, the appearance editor,
  the share viewer's background parser.
- Contracts: `schemas/dashboards/dashboard-appearance.schema.json`, the public panel list schema description,
  `shared-test-fixtures/dashboard-background/image.json`.
- HEL-2024 (unbuilt) must count `appearance -> canvas -> uploadId` as a use; recorded on that ticket.
- HEL-2084 (MCP/proposals backgrounds) builds on the schema changed here.
