## Why

Dashboards repeat one story across several panels (an image and a markdown panel with the same title), each with its
own title and footer. HEL-2030 shipped a flag-gated, display-only grouping POC. This change (slice 1 of HEL-2028, owner
ruling 2026-12-09) makes a group a stored panel kind that lays its members out by role and never scrolls.

## What Changes

- New panel kind `group` with stored config `{members: [{panelId, role?}], arrangement}` (2..8 members; roles `hero`,
  `headline`, `body`, `detail`, `supporting`; arrangements `auto`, `stack`, `media-left`, `media-right`, `overlay`).
  Migration V157 widens `panels_kind_check` and adds `group_config`.
- Server validation on every write path: a panel in two groups, a group as a member, a member on another dashboard, a
  missing member, fewer than 2 or more than 8 members, an unknown role or arrangement are `400`; more than one `hero`
  is accepted with a warning.
- Members leave the grid layout; the group places them. Layout resolve/repair (client and server) treat members as
  placed by their group, not missing. Deleting a group returns its members to the grid; a deleted member is skipped.
- Render-time layout from roles, member kinds and width; the group's height comes from its content and the panels
  below move down (no group scrollbar at any desktop breakpoint).
- Automatic grouping by title becomes on by default and applies only to panels in no group; explicit groups win.
- Edit mode: a group moves/resizes as one grid item; its settings add, remove, reorder members and set roles and
  arrangement. The add-panel menu can create a group from existing panels.
- Schemas in `schemas/` and the drift guards gain `group`; a seam test pins the config shape.
- Slice-2 surfaces (MCP, proposals, export/import, duplicate, public/share views, phone) do not crash or lose panels on
  a dashboard with a group; duplicate/import remap member ids so no group references another dashboard.

## Capabilities

### New Capabilities
- `panel-group-type`: the stored `group` kind, its config, validation and membership invariants.
- `panel-group-rendering`: role defaults, arrangements, content-driven height, auto-grouping precedence, edit mode and
  group settings.

### Modified Capabilities
- `stored-layout-repair`: group members are not "missing" from a breakpoint.
- `schema-drift-panel-kind-coverage`: `group` joins the canonical set; agent-facing surfaces exempt it until slice 2.

## Non-goals

Nested groups; agent-set sizes; dragging panels into or out of a group; helio-mcp `create_panel_group`; proposal
support; group-aware export/import, duplicate, public/share and phone rendering beyond "no crash, no lost panel".

## Impact

Backend panel domain, codec, persistence (V157), panel services, layout repair/policy, snapshot duplicate/import,
patch-set preview; `schemas/panels/*`; frontend panel types, grid, `ui/grid/story/`, add-panel menu, detail modal.
