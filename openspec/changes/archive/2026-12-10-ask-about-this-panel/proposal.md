## Why

The dashboard toolbar offers three agent entry points, which is too many, and the board-wide ask is less useful than
asking about the one panel a user is looking at. The owner wants the ask to live in each panel's ⋮ menu and be scoped to
that panel's Output.

## What Changes

- New route `POST /api/dashboards/:id/panels/:panelId/ask`: a panel-scoped ask. Access is exactly the dashboard ask's
  (owner or a named editor/viewer grant row on the dashboard; a public grant or share token never admits), plus the panel
  must be on that dashboard and bind a live Output; else the same `404`. The tool loop's in-scope set is that ONE Output
  (through that ONE panel), re-resolved on every tool call; any other id gets an error result.
- Same body, response, error bodies, tier gate, single beta charge and pin rule as the existing ask routes.
- The existing `POST /api/dashboards/:id/ask` (used by helio-mcp `ask_dashboard`) and `POST /api/outputs/:id/ask` (used
  by the Output sheet) are kept unchanged.
- Web: every Output panel's ⋮ menu (bound to a live Output) gains "Ask about this panel" for owners, editors and viewers;
  it opens the existing ask drawer titled "Ask about this panel", posting to the panel route. Non-Output panels and
  panels whose Output was removed get no item.
- Web: the dashboard meta row's "Ask about this dashboard" control/kebab item and the command bar's kebab item are
  removed. Nothing else in the toolbar changes (HEL-2032 owns the rest).
- Seam fixtures, `AskSeamSpec`, and the `e2e/hel1746-ask-ui-*` specs are updated to the panel entry point.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `ask-your-data`: adds the panel-scoped route, its access rule and its one-Output tool scope.
- `ask-ui`: the dashboard-level ask surface becomes a per-panel ask surface in the panel ⋮ menu (and the detail
  modal, for phone); the toolbar entries go; pin placement wording moves to the panel surface.
- `dashboard-grantee-access`: grantees are offered "Ask about this panel" instead of "Ask about this dashboard".

## Impact

- Backend: `services/ask/AskScope.scala`, `AskAccess.scala`, `AskToolExecutor.scala` (row read path), `AskPrompts.scala`,
  `api/routes/ask/AskRoutes.scala`; tests `AskRoutesSpec`, `AskDataServiceSpec`, `AskSeamSpec`, `ExistenceNotLeakedRows`.
- Frontend: `features/ask` (scope type, service, drawer), `features/panels/ui/PanelCardHeader.tsx` and its menu wiring,
  `app/dashboardMeta/DashboardMetaRow.tsx`, `app/CommandBar.tsx`, `app/App.tsx`, and their tests.
- Contract: `shared-test-fixtures/ask/` (panel-route fixture), `schemas/ask/*` unchanged in shape.
- e2e: `e2e/hel1746-ask-ui-*.spec.ts`.
- Docs: CLAUDE.md "Key endpoints" ask entry; `DESIGN.md` (the meta-row Ask button/overflow item text at ~1140-1148
  replaced by the panel ⋮ / detail-modal placement and focus-return rule).
