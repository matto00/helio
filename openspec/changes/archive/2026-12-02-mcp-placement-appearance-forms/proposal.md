## Why

Agents building dashboards over MCP need a follow-up `update_panel_appearance` call per placed chart, cannot create a
form panel one at a time, and cannot set a dashboard's appearance at all, although the backend serves all three
(HEL-1312, with HEL 883 folded in). Each gap is the same class: a backend capability the agent surface never exposed.

## What Changes

- `place_outputs` items accept an optional `appearance` (same shape as `update_panel_appearance`), forwarded per item
  to `POST /api/panels/batch`, which already accepts it; the panels are created carrying it in the one call.
- `create_content_panel` accepts `type: "form"`, posting to `POST /api/panels`; an invalid form config surfaces as a typed
  tool error carrying the backend's status: 400 for an invalid config, 404 for an unknown or unowned source. Description documents the form config keys.
- `update_dashboard` accepts an optional `appearance` (`background`, `gridBackground`) alongside `name` (now
  optional; at least one required), mapping to the existing `PATCH /api/dashboards/:id` field. `get_dashboard` reads
  it back. Description drift-guarded against its schema.
- A recorded enumeration of backend route fields vs MCP-exposed fields, each unexposed field addressed or deferred.
- No backend change.

## Non-goals

- Alert tools (HEL-481). Panel default placement/size (HEL-1767).
- Fixing every unexposed field the enumeration finds: only dashboard appearance and the two HEL-1312 gaps are
  addressed here; the rest are deferred via follow-up triage.
- Deploying helio-mcp (owner).

## Capabilities

### New Capabilities

### Modified Capabilities
- `mcp-output-tools`: `place_outputs` accepts per-item `appearance`; `create_content_panel` creates `form` panels.
- `mcp-edit-in-place-tools`: `update_dashboard` accepts dashboard `appearance`.

## Impact

`helio-mcp/src/tools/placements.ts`, `placementsHandlers.ts`, `writeEdits.ts`, `scheduleTools.ts` (description
constant), `helio-mcp/src/helioApi/panels.ts`, `helioApi/dashboards.ts`, and their tests. No backend, schema or
frontend change. Requires an owner MCP redeploy to reach the hosted connector.
