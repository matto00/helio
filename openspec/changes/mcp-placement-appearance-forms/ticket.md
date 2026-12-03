# HEL-1312: MCP: place_outputs accepts appearance; create_content_panel makes forms

## Description

Found while designing the CI Health dashboard in helio-news, built mostly through MCP. Each placed chart needed a
follow-up `update_panel_appearance` call, and form panels could not be created through the content-panel tool. Alert
tools are out of scope here (HEL-481 covers them).

Evidence (re-derived against the tree after HEL-1945's split): `helio-mcp/src/tools/placements.ts:58-66` the
`place_outputs` item schema has only outputId/title/w/h, no `appearance`; `placements.ts:94` `create_content_panel`
`type: z.enum(["text", "markdown", "image", "divider"])` (no `form`), although it already takes `appearance` (`:96`).

What: add an optional per-item `appearance` passthrough to `place_outputs` (same shape as `update_panel_appearance`,
passed to the batch endpoint if it supports it), and allow `form` panels via `create_content_panel` (or
document/point to the correct tool).

**Folded in by owner pairing (2026-12-02): HEL 883 — dashboard appearance is unexposed over MCP.**
`UpdateDashboardRequest` carries `name`, `appearance`, `layout` (served by `PATCH /api/dashboards/:id`). Over MCP,
`name` is exposed by `update_dashboard`, `layout` by `update_dashboard_layout`/`auto_layout_dashboard`, and
`appearance` not at all. Expose it, decide deliberately whether it extends `update_dashboard` or gets its own tool
(record why), and enumerate every backend-served field against what MCP exposes.

## Acceptance Criteria

HEL-1312:
- [ ] `place_outputs` with `appearance` creates panels carrying that appearance in one call (handler test).
- [ ] A form panel can be created through MCP; invalid form config returns a typed error.
- [ ] Tool descriptions updated.

HEL 883 (folded in):
- [ ] An agent can set a dashboard's appearance through the MCP surface and read the result back.
- [ ] Appearance set via MCP is visible in the UI, and appearance set in the UI is readable via MCP — no divergent
  second source of truth.
- [ ] No backend route change was required; if one turns out to be, that is called out explicitly.
- [ ] The enumeration of backend-served fields against MCP-exposed ones is recorded, with each unexposed field either
  addressed or explicitly deferred.
- [ ] The tool's description accurately states its accepted fields and return shape, guarded by a test in the manner
  of HEL-863's drift guard.

## Driver additions (2026-12-02)

- Tool descriptions stay within Claude Code's 4096-char MCP description cap; existing description tests stay green.
- The enumeration lives in `.concertino/runs/HEL-1312/evidence/` and is summarised in the PR; unexposed fields not
  addressed become a follow-up triage escalation, never silent omissions.
- Red first with mutations; any file grown past ~400 lines is split in this PR. MCP deploy is the owner's.
