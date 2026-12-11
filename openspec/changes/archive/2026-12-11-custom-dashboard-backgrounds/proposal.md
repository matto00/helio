## Why

Flat panels sit directly on the dashboard canvas, so the canvas is part of each dashboard's look. A dashboard can
only pick a flat colour today, and the public share view paints no dashboard appearance at all. This is slice A of
HEL-2029 (owner ruling 2026-12-11: approve-split).

## What Changes

- Dashboard appearance gains an optional `canvas` object: a soft gradient (2-3 stops, a direction or radial) or a
  subtle texture (grain, paper). Together with today's `background` colour this gives four kinds: app default, flat
  colour, gradient, texture. Validated on every write (`400`, never clamped); kept by PATCH, duplicate,
  export/import and patch-set undo/rollback.
- The appearance editor offers the four kinds with presets; a gradient also has custom stops and a direction.
- Readability guard (owner ruling): a scrim is ALWAYS painted behind panel content when the background is a strong
  gradient, with "strong" defined by stop contrast in design.md.
- Opaque sticky/pinned cell fills get one shared fill token that works over a gradient or a texture (HEL-2046 builds
  on it), documented in DESIGN.md.
- `GET /api/dashboards/:id/panels` gains an allow-listed `dashboardBackground` object so the share view paints the
  same background as the app.

## Capabilities

### New Capabilities

- `dashboard-backgrounds`: per-dashboard background kinds, their validation and persistence, the strong-gradient
  scrim, the shared pinned-cell fill, and the share view's background.

### Modified Capabilities

(none: existing requirements stay true; the new behaviour is additive)

## Impact

- Backend: `DashboardAppearance` model, protocols, `DashboardServiceValidation`, snapshot export/import, duplicate,
  patch-set rollback/undo/fingerprint, `PublicPanelListResponse`.
- Schemas: `schemas/dashboards/dashboard-appearance.schema.json`, `public-panel-list-response.schema.json`.
- Frontend: `theme/appearance.ts`, `App.tsx`, `App.canvas.css`, `PanelList`, `DashboardAppearanceEditor` (split),
  `PublicDashboardViewerPage`, table/data-grid pinned fills, DESIGN.md.
- No migration (appearance is a JSON text column).

## Non-goals

- Uploaded-image backgrounds (slice B follow-up) and helio-mcp `update_dashboard` / dashboard proposals carrying the
  background (slice C follow-up). Refinement patch-sets reuse `UpdateDashboardRequest`, so they accept `canvas` once
  the payload gains it; their prompt example (`RefinementEditShape.scala`) is not changed here.
- Animated or video backgrounds; per-panel-group backgrounds (HEL-2028).
- The tonal user-canvas sticky-fill gap (HEL-2046).
