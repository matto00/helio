## Why

HEL-2029 and HEL-2083 gave dashboards a background `canvas` (gradient, texture, uploaded image), but only the
web UI can set it. Agents (helio-mcp, dashboard proposals) cannot, and helio-mcp's `update_dashboard` silently
CLEARS an existing canvas today: it sends `{background, gridBackground}` and the PATCH replaces the appearance.

## What Changes

- helio-mcp `update_dashboard`: `appearance` accepts an optional `canvas` (all three kinds, the exact
  `dashboard-appearance.schema.json#/$defs/canvas` shape) or `canvas: null` to clear it. An `appearance` with
  NO `canvas` key keeps the dashboard's current canvas (the tool reads it and re-sends it), and the tool
  description says so.
- Dashboard proposals (`POST /api/dashboards/validate-proposal`, `apply-proposal`, and the dashboard half of
  combined proposals) accept an optional `appearance` `{background, gridBackground, canvas?}`. Validate and
  apply run the SAME decode and the SAME upload-ownership guard the PATCH route runs; a refused proposal
  creates nothing. helio-mcp's proposal tools accept the same field.
- Refinement patch-sets (the undo-able agent path) already carry `canvas` through `UpdateDashboardRequest`;
  this change proves preview, apply, undo and the ownership refusal for all three kinds through it.
- A seam test pins helio-mcp's canvas wire to `shared-test-fixtures/dashboard-background/`.

## Capabilities

### New Capabilities

- `agent-dashboard-backgrounds`: agents set, keep and clear a dashboard background through helio-mcp and
  dashboard proposals, under the PATCH route's validation and ownership rule.

### Modified Capabilities

(none)

## Non-goals

- No change to PATCH replace semantics, the web UI, the NL authoring prompt, or the share view.
- No helio-mcp dist rebuild or MCP deploy (the dist is gitignored; a merge does not rebuild it).
- No new upload route for agents: an agent can only reference an image its user already uploaded.

## Impact

- Backend: `DashboardProposal` protocol, `DashboardProposalService`, `CombinedProposalService`,
  `schemas/dashboards/dashboard-proposal.schema.json`.
- helio-mcp: `update_dashboard` tool + handler, proposal / combined-proposal tool schemas, seam test.
