## Why

The owner redesigned parts of the dashboard UI in a live session on 2026-12-08 (flat panels, settings, canvas styles, home
glance, a story groups prototype, pipeline and list-page polish). The code exists but has never been reviewed, several
OpenSpec requirements now describe the old UI, and the session left known gaps. This change audits it, closes the gaps,
and brings the specs in line so the redesign can ship.

## What Changes

- Adopt the redesign branch as-is (merged at ab97d9fc6) and audit every area against the running app (light/dark,
  desktop/phone).
- New `canvas` user preference (`dots | plain | tonal | grain`, `null` clears, unknown value `400`) with a client/server
  seam test.
- Story groups prototype ships behind (owner answer `ship-behind-flag`) `localStorage["helio.storyPanels"] === "on"`, off by default
  everywhere (including the dev server).
- Canvas default is `plain` for all users, existing ones included (owner ruling 2026-12-08).
- Flyway V156 softens stored dashboard background pairs that exactly equal an old preset; hand-picked colours untouched.
- Fix the session's own gaps: grain/tonal canvas holes, audit table sorting only the current page; verify home key
  numbers against seeded history.
- MODIFIED requirements for every OpenSpec scenario the redesign supersedes (panel chrome, page titles, "View all" link,
  Inspect labels, home headline, appearance presets, pipeline row menu, settings layout).
- Split `UserPreferencesRoutesSpec.scala` (grew past 400 lines on this branch).

## Non-goals

- Persisted panel groups (HEL-2028) and per-dashboard backgrounds (HEL-2029).
- The follow-on tickets HEL-2031..2035 (Ask about this panel, Refine popover, resizable panes, spacing, resource folders).
- Story edit-mode chart squashing, share-view story labels and flag-free story merging: prototype-only, tracked on
  HEL-2028.

## Capabilities

### New Capabilities

- `canvas-style-preference`: the per-user work-area canvas style, stored on preferences and applied before first paint.

### Modified Capabilities

Each gets a MODIFIED or ADDED delta at its exact `openspec/specs/` path (detail: reconciliation-research.md §1):

- `frontend-dashboard-polish`: flat view-mode panels; dot grid replaced by user canvas styles (default `plain`).
- `workspace-accent-color`: accent no longer tints dot grid or panel hover borders.
- `appearance-preferences`: Canvas row in Settings, Appearance.
- `audit-events-ui`: paged audit history replaces first-page truncation.
- `home-page`: icon previews, key numbers strip, "Recently changed" feed.
- `app-shell-rail`: "View all" only on detail routes.
- `page-shell-primitives`, `frontend-data-sources-page`: no in-page title on Sources, Pipelines, Connectors.
- `blank-category-label`, `panel-cross-filtering`: Inspect label "Filter by {field} = {value}".
- `collection-panel-rendering`, `timeline-panel-rendering`: unit under figure; human-readable timeline dates.

## Impact

- Backend: user preferences route/repository/assembler, V156 migration, `schemas/auth/*preferences*`.
- Frontend: panels, grid, story prototype, settings, home, theme presets, pipeline spine menu, list pages, shell rail.
- Tests: Jest suites for the above, `SoftenAppearancePresetsMigrationSpec`, e2e specs whose text changed.
- Data: one-time rewrite of exact-preset dashboard backgrounds in prod.
