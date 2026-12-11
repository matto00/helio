# HEL-2048: Show each Output's kind as a glyph in Home dashboard previews

## Description

origin_kind: followup
origin_ticket: HEL-2030

The Home shelf draws a small icon preview of each dashboard from its panel layout. Output panels in that preview carry
no hint of what they show (chart, table, metric), because the panel list the shelf reads does not include the Output's
kind. Fetching each Output separately would break the Home request budget that `hel1578-home-changed-dot` pins.

## Acceptance criteria

- [ ] The panel list the shelf already reads carries each Output panel's kind (schema and seam fixture updated), with
  no extra request per panel.
- [ ] The Home icon preview draws a distinct glyph per kind, legible in light and dark at the preview's size.
- [ ] The hel1578 request-budget assertions still pass unchanged.

## Driver brief (2026-12-09, claims to verify)

- The kind must ride on the panel list the Home shelf already reads (`GET /api/dashboards/:id/panels`,
  `PublicDashboardRoutes`, optional-auth): no extra request per panel or per dashboard. Schema + seam fixture updated
  in the same change.
- Public/share-token viewers also read that route: design.md decides whether the kind is exposed to them and proves
  nothing else about the Output (id, pipeline, owner) leaks into the public response; re-prove the access rule.
- `e2e/hel1578-home-changed-dot.spec.ts` request-budget assertions pass UNCHANGED (a diff touching them is a finding).
- The added kind must not add a query per panel: show the statement count for a dashboard with many Output panels.
- UI: one distinct glyph per kind, legible at the preview's size in light and dark, DESIGN.md tokens; proven in the
  RUNNING app in both themes at 1280 and 390 px, red first.
- HEL-2035 (folders) and HEL-2029 (dashboard backgrounds) run in other lanes: avoid their files; merge from main
  before the final gate.

## Premise validation (orchestrator, Setup)

Verdict minor-staleness: the shelf already reads `GET /api/outputs/:id` (kind included) for up to 6 Output panels per
dashboard (`useShelfContent`), after the panel list and only for the first 6 in reading order; `IconThumbnail` does not
use it. Public/share viewers can already read an Output panel's kind through the public `output-meta` route.
