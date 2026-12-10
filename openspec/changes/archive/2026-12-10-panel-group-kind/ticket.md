# HEL-2028: Panel groups: a meta panel that holds panels and lays them out by role

## Description

Dashboards often repeat a story across several panels: an image panel and a text panel with the same title, a number and its chart, a chart and its table. Each one shows its own title and footer. The news overview dashboard shows this clearly: every story appears twice.

Panel groups let one panel hold other panels and lay them out together. Agents can build them, and panels with the same title on the same row are grouped automatically.

**A group is a panel of a new kind, `group`.** It takes one cell of the dashboard grid like any other panel, and holds 2 to 8 member panels:

```
{ kind: "group", title, config: { members: [{ panelId, role? }], arrangement: "auto" | <preset> } }
```

- Members stay ordinary panels, with their own Output, settings and refresh. They leave the dashboard's grid layout; the group places them.
- A panel belongs to at most one group. Groups do not nest in this version (owner ruling 2026-12-08).
- Any panel kind can be a member.

**Roles say what each member is for. Agents never give positions or sizes.**

| Role | Meaning | Default when no role is given |
| -- | -- | -- |
| `hero` | the main visual | image, or the first chart |
| `headline` | a key number | single-value metric |
| `body` | the story or explanation | markdown, insight |
| `detail` | the full data | table, list |
| `supporting` | secondary visuals | other charts and metrics |

**The layout is worked out every time the group is drawn,** from the roles, the member kinds and the group's width. Nothing about member geometry is stored.

- `auto`: headlines in a strip along the top, the hero in the main area, body text beside the hero when wide and under it when narrow (text width capped for reading), detail full width at the bottom, supporting members in an even row.
- Presets pin the arrangement for agents or users: at least `stack`, `media-left`, `media-right`, `overlay`.

**A group never scrolls.** It always grows to show all its content. A member may scroll inside its own slot, but the group itself may not (owner requirement). Because the dashboard grid uses fixed row heights, the group's height must come from its content at render time, and the panels below it must move down. Whether the stored grid height is just a minimum, and how this works in edit mode, is a design decision for this ticket.

**Automatic grouping by title stays.** Panels with the same title (ignoring case and spacing) that sit next to each other on the grid render as a group, with roles taken from the defaults above. Explicit groups take priority, and automatic grouping applies only to panels that are in no group.

**Agents can build groups** (helio-mcp `create_panel_group`; DashboardProposal/propose_dashboard/apply). The server rejects: a panel in two groups, a group inside a group, fewer than 2 or more than 8 members, an unknown role. More than one hero is allowed but warned about.

**Edit mode:** a group moves and resizes as one item. Members are changed through the group's settings: add, remove, reorder, set roles and arrangement. Dragging a panel into or out of a group can come later.

## Owner ruling 2026-12-09: two slices — THIS RUN IS SLICE 1

Slice 1 (this run): the `group` panel kind (stored config `{members:[{panelId, role?}], arrangement}`), roles and the render-time layout (`auto` + at least `stack` / `media-left` / `media-right` / `overlay`), the never-scroll content-driven height (panels below move down), automatic grouping by title for panels in no group (explicit groups win), edit mode (group moves/resizes as one item; members managed through the group's settings: add, remove, reorder, roles, arrangement), server-side validation (a panel in two groups, nesting, <2 or >8 members, unknown role rejected; >1 hero warned) and the schemas in `schemas/`.

Slice 2 (NOT this run): helio-mcp `create_panel_group`, DashboardProposal/propose_dashboard/apply support, export/import, duplicate, sharing (public and share-token views) and the phone layout. Slice 1 must not break those paths for dashboards that contain a group (each at least does not crash or lose panels; a group may degrade there until slice 2) and must state exactly what slice 2 inherits.

## Acceptance criteria (slice 1)

- The news overview pattern (image plus markdown with the same title) renders as one group with one title and one footer: image on top, text below, by default.
- A group never shows its own scrollbar at any desktop breakpoint; the panels below move down to make room.
- Members keep their own Output, settings and refresh.
- Server validation rejects a panel in two groups, a group inside a group, fewer than 2 or more than 8 members, an unknown role; more than one hero is accepted with a warning.
- Edit mode: a group moves and resizes as one item; the group's settings add, remove, reorder members and set roles and arrangement.
- Schemas in `schemas/` are updated in the same change as the code, with a seam test proving client and server agree on the group config shape.
- Export/import, duplicate, public/share-token views, the phone layout, MCP and proposal paths do not crash or lose panels on a dashboard containing a group (degradation allowed, documented as slice-2 inheritance).
- Proven in the running app in both themes on the flat canvas, red-first jest/e2e, a backend validation spec.
