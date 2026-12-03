## ADDED Requirements

### Requirement: move_panels moves or resizes only the named panels
helio-mcp SHALL provide a `move_panels` tool that takes a dashboard id and panel items carrying any of `x`, `y`, `w`,
`h`, for one breakpoint (default `lg`) or several. It SHALL read the live layout, change only the named fields of the
named panels in the named breakpoints, keep every other panel's stored placement and every unnamed breakpoint
unchanged, write with the read `layoutVersion` as the precondition, and return the updated dashboard with its new
`layoutVersion`. A panel absent from a named breakpoint SHALL require all four fields; otherwise the tool SHALL return
an error and write nothing. Every named panel id SHALL be one of the dashboard's live panels; otherwise the tool SHALL
return an error naming the id and write nothing. After a successful write, a named panel whose returned item does not
carry the requested fields SHALL be reported as an error, never as success.

#### Scenario: Move one panel of many
- **WHEN** a dashboard has panels A, B and C in every breakpoint and an agent calls `move_panels` naming only A's `x`
  and `y` in `lg`
- **THEN** exactly one PATCH is sent, carrying only the `lg` breakpoint, in which A has the new `x`/`y` and its stored
  `w`/`h`, B and C are unchanged, and the result carries the new `layoutVersion`

#### Scenario: Unknown or deleted panel id
- **WHEN** an agent names a panel id that is not a live panel of the dashboard (including one whose ghost item is still
  in the stored layout), with all four fields
- **THEN** the tool returns an error naming that id and sends no PATCH

#### Scenario: Partial item for a panel missing from the breakpoint
- **WHEN** an agent names a panel absent from the stored `xs` layout with only `w`
- **THEN** the tool returns an error naming the panel and breakpoint and sends no PATCH

### Requirement: move_panels never overwrites a concurrent layout edit
Without `expectedLayoutVersion`, on a 409 `move_panels` SHALL re-apply only its named changes to the conflict's current
layout and retry, sending at most 3 PATCHes in total, and SHALL return `layout_conflict` with the current dashboard when
the attempts are exhausted. It SHALL NOT retry, and SHALL return `layout_conflict`, when any panel it names has a
different stored item in a named breakpoint in the conflict's current layout than in the layout its previous attempt
used. With `expectedLayoutVersion`, it SHALL write nothing and return `layout_conflict` when the live version differs,
and SHALL surface a 409 without retrying.

#### Scenario: A concurrent move of another panel survives the retry
- **WHEN** `move_panels` names A and its first PATCH returns 409 because another writer moved B
- **THEN** the second PATCH carries A's requested placement and B's new placement from the conflict's layout

#### Scenario: A concurrent move of a named panel is surfaced
- **WHEN** `move_panels` names A and its first PATCH returns 409 whose current layout has A at a new position
- **THEN** the tool returns `layout_conflict` with reason `named_panel_changed` naming A, carrying that dashboard, and
  sends no further PATCH; its next step says to call `move_panels` again and does not say the write was not retried

#### Scenario: Attempts exhausted
- **WHEN** three consecutive PATCHes each return 409 caused by changes to unnamed panels only
- **THEN** the tool returns `layout_conflict` with reason `attempts_exhausted` and `attempts` 3, and sent no fourth PATCH

#### Scenario: Strict mode
- **WHEN** an agent passes `expectedLayoutVersion` N and the live version is N+1
- **THEN** the tool returns `layout_conflict` and sends no PATCH

### Requirement: create_content_panel accepts a size
`create_content_panel` SHALL accept optional positive integer `w`/`h` (12-column units; when only one is given the other
SHALL default to 4). When either is given it SHALL size the created panel through the dashboard auto-layout, keeping
every other panel's placement, and SHALL return the created panel with the `layoutVersion` that sizing produced. A
conflict on that sizing SHALL be surfaced as `layout_conflict` naming the created panel as created but not positioned.
Without `w`/`h` the call and its result SHALL be unchanged.

#### Scenario: Sized content panel
- **WHEN** an agent calls `create_content_panel` with `type: "markdown"`, `w: 12`, `h: 3`
- **THEN** the panel is created, then one auto-layout call requests exactly that panel at 12x3 (the backend may raise a size to the panel kind's readable minimum, so the stored size can differ), and the result carries the
  auto-layout's `layoutVersion`

#### Scenario: Sized content panel pack conflict
- **WHEN** `create_content_panel` with `w`/`h` creates the panel and its follow-up auto-layout returns 409
- **THEN** the error result names the created panel id, says it was not positioned, and carries the current dashboard

### Requirement: Panel-creating tools point at the layout tools
The `place_outputs` and `create_content_panel` descriptions SHALL name `auto_layout_dashboard` (arrange several panels
by size) and `move_panels` (move or resize individual panels), and `update_dashboard_layout`'s description SHALL name
`move_panels` for partial changes. The descriptions of `place_outputs`, `create_content_panel`, `update_dashboard_layout`, `auto_layout_dashboard` and `move_panels` SHALL each stay within 4096 characters.

#### Scenario: Description pointers
- **WHEN** the registered tools are listed
- **THEN** `place_outputs` and `create_content_panel` descriptions contain `auto_layout_dashboard` and `move_panels`,
  and none of those five layout tool descriptions exceeds 4096 characters

## MODIFIED Requirements

### Requirement: MCP layout tools surface a layout conflict without retrying
When `PATCH /api/dashboards/:id` or `POST /api/dashboards/:id/auto-layout` returns 409 with a `dashboard` in its body,
the calling MCP tool SHALL return an error result that names the conflict and carries that current dashboard, including
its `layoutVersion`, and SHALL tell the agent to recompute against it and call again with that version. The tool SHALL
NOT re-send the write, with or without a precondition. The one exception is `move_panels` without
`expectedLayoutVersion`, which MAY retry only by re-applying its own named changes to the conflict's current layout,
under the bounds of "move_panels never overwrites a concurrent layout edit", and whose conflict result SHALL tell the
agent to re-plan and call `move_panels` again with the version optional; no tool SHALL ever re-send a layout
resolved against a stale read. `place_outputs` SHALL surface a conflict from its internal pack the same way and SHALL
name the panels it created but did not position.

#### Scenario: Stale update_dashboard_layout
- **WHEN** an agent read layout version N, another writer then changes the layout, and the agent calls
  `update_dashboard_layout` with `expectedLayoutVersion` N
- **THEN** the tool returns an error result carrying the current dashboard with its newer `layoutVersion`, exactly one
  PATCH was sent, and the other writer's layout is what is stored

#### Scenario: place_outputs pack conflict
- **WHEN** `place_outputs` creates panels and its follow-up auto-layout returns 409
- **THEN** the error result names the created panel ids, says they were not positioned, and carries the current
  dashboard
