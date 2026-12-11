## Why

The Home shelf's icon preview (HEL-2030) draws every Output panel with one chart glyph, because the panel list it reads
(`GET /api/dashboards/:id/panels`) does not say which kind of Output a panel shows. The shelf does read some Outputs
separately, but only up to six per dashboard and only after the list, so the preview cannot rely on that, and adding a
read per panel would break the Home request budget pinned by `hel1578-home-changed-dot`.

## What Changes

- The panel-list response carries `outputKind` (`table | metric | chart | collection | timeline | markdown | insight`)
  on each live `output` panel, for every caller the route already admits (owner, grantees, public, share token).
  Omitted on non-output panels, on `outputAccess: "removed"` panels and when the Output cannot be resolved. Read-time
  only, never persisted, ignored on writes. No new request, and no new database statement per panel.
- `schemas/panels/panel.schema.json` and the seam fixture `shared-test-fixtures/dashboards/viewer-panels-response.json`
  gain the field.
- The Home icon preview draws one distinct glyph per Output kind on its large Output blocks; an Output block with no
  known kind keeps today's chart glyph.

## Capabilities

### New Capabilities
- `panel-list-output-kind`: the panel list's read-time `outputKind` hint on Output panels, its audiences and its cost.

### Modified Capabilities
- `home-page`: the Dashboard shelf's icon preview draws the Output kind's glyph on Output blocks.

## Impact

- Backend: `PublicPanelListResolver`, `PanelResponse` (`PanelProtocol.scala`), panel-list specs.
- Contract: `schemas/panels/panel.schema.json`, `shared-test-fixtures/dashboards/viewer-panels-response.json`.
- Frontend: `Panel` type, `features/home/ui/IconThumbnail.tsx` (plus a small glyph module), Home tests.
- helio-mcp reads the seam fixture; its mapping copies only `id/title/type/appearance/config`, so it is unaffected.

## Non-goals

- No change to which Outputs `useShelfContent` reads, or to the key numbers / recently-changed features.
- No new icon for the `group` panel kind or any other panel type.
- No change to the dashboard view's own rendering of panels.
