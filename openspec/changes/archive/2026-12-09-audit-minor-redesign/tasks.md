## Standing Constraints

- [C1] Story groups exist only behind `localStorage["helio.storyPanels"] === "on"`, default off everywhere (dev server included). No group entity, membership or role is persisted or sent to the server. With the flag on, edit-mode story moves and Tidy may save ordinary integer panel positions (the same layout writes any drag makes); with the flag off, edit mode and Tidy behave exactly as on main.

## 1. Spec and doc reconciliation (owner ruling: redesign wins unless it exposes a gap)

- [x] 1.1 Add MODIFIED deltas under `specs/<exact existing path>/spec.md` for every stale row in reconciliation-research.md §1 (frontend-dashboard-polish, workspace-accent-color, appearance-preferences, audit-events-ui, home-page, app-shell-rail, page-shell-primitives, frontend-data-sources-page, blank-category-label, panel-cross-filtering, collection-panel-rendering, timeline-panel-rendering); the audit-events-ui delta describes task 3.4's sort-within-page caption; verify `openspec validate audit-minor-redesign --type change` passes
- [x] 1.2 Add ADDED requirements for the gaps: panel controls hover/focus reveal (always shown in edit mode, on `(hover: none)`, while refreshing, menu open or delete pending), home key numbers strip and "Recently changed" feed, inactive-tab hover; verify validate passes
- [x] 1.3 Update DESIGN.md for every statement in reconciliation-research.md §3; verify by grepping each quoted old phrase returns no stale hit

## 2. Backend

- [x] 2.1 Split `UserPreferencesRoutesSpec.scala` so no file exceeds ~400 lines (canvas cases in their own spec); verify `sbt "testOnly *UserPreferences*"` passes
- [x] 2.2 Add `shared-test-fixtures/user-preferences/` canvas seam fixtures (the `/api/auth/me` user body carrying `preferences.canvas`, set, clear with null, unknown value 400) and a backend spec asserting the real route reads/writes exactly those bodies; verify it fails when the route drops `canvas`

## 3. Frontend

- [x] 3.1 `storyPrefs.ts`: stories on only for explicit `"on"`, default off in every environment (C1); verify with a unit test for unset/"off"/"on", plus tests that with the flag off `tidyLayout` and the desktop edit-mode layout save produce exactly main's output for same-title adjacent panels
- [x] 3.2 Frontend seam test feeding the same canvas fixtures through the preferences service/slice; verify it fails if the client field name changes
- [x] 3.3 First grep and list every component painting an opaque `--app-bg`/`--panel-surface` over `.app-content`; then fix grain/tonal canvas holes (components painting opaque `--app-bg`/`--panel-surface` over the work area); verify by screenshot on grain and tonal in light and dark Code done (list and rationale in `opaque-painters.md`): Dots and Grain are covered everywhere including the tone-coloured pinned cells; Tonal is an owner-accepted known gap (ruling 2026-12-09, ticket.md): flat fills stay, pixel measurements in `opaque-painters.md`. Grain and dots were verified by screenshot in light and dark by the evaluator in cycle 2 (`ui-verification.md`).
- [x] 3.4 Audit history table (server-paged, newest first): column sort stays client-side over the page shown and the table states it (e.g. caption "Sorted within this page" while a sort is active and more than one page exists); verify with a unit test; file a follow-up for a server-side sort parameter
- [x] 3.6 Clear `helio.storyArrangement.*` keys on sign-out (they carry dashboard ids and panel titles; `sessionStorageAllowlist.ts`); verify with a unit test
- [x] 3.5 Home key numbers: unit test over a seeded multi-point history showing a real delta; fix only if it reads "No change" wrongly

## 4. Tests

- [x] 4.1 Update `e2e/support/hel1735-feature-hover.ts` (active tab no longer washes) and re-run `hel1735-*`; verify pass
- [x] 4.2 Run every e2e spec this branch edited plus `hel1749-*`, `hel1665-*`, the specs importing `e2e/support/hel1585-document-never-scrolls.ts` (list them by grep) and `hel1735-*` against this worktree's ports with `HELIO_PLAYWRIGHT_WORKERS=1`; fix spec numbers in home-page spec if line/width thresholds moved
- [x] 4.3 Full frontend Jest suite (`HELIO_JEST_MAX_WORKERS=2`), including `elevationTokenGuard.css.test.ts`; verify green
- [x] 4.4 Backend `sbt testFull` including `SoftenAppearancePresetsMigrationSpec`, `FlywayNonSuperuserMigrationSpec`; verify green; never apply V156 to the shared dev DB
- [x] 4.5 `check-schema-drift` passes for the canvas schemas
- [x] 4.6 Running-app check, recorded in `ui-verification.md` with screenshots: every "What changed" area in ticket.md, light and dark, 1280px and 390px, all four canvases, edit mode, and the two unverified items (pipeline step menu at 390px; Sources/Pipelines/Connectors titles with the side nav collapsed and open) Recorded in `ui-verification.md` (evaluator, cycles 1 and 2).
- [ ] 4.7 PR body quotes the owner's recorded story answer `ship-behind-flag` (C1), the canvas default ruling, and the DESIGN.md "Surfaces are opaque" principle change as an explicit call-out
- [x] 4.8 Re-check V156 is still the next free migration version on origin/main just before push
- [ ] 4.9 File follow-ups per CONTRIBUTING rule 3 for: home preview Output-kind glyph; story edit-mode squash, share-view story labels and flag-free merging (comment on HEL-2028)
