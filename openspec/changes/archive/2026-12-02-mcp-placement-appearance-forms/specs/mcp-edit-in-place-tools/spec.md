## MODIFIED Requirements

### Requirement: update_dashboard MCP tool
The MCP server SHALL expose an `update_dashboard` tool that accepts a `dashboardId`, an optional non-empty `name` and
an optional `appearance` (`{background, gridBackground}`, both required when `appearance` is given, because the
backend replaces the whole appearance and resets an omitted key), at least one of `name`/`appearance` being required. It SHALL PATCH `PATCH /api/dashboards/:id` with only the provided
fields and return the updated dashboard. Renaming SHALL preserve the dashboard's id, so existing links to it keep
resolving; the tool exists specifically to replace the lossy delete-and-recreate that a name correction otherwise
requires. The tool SHALL NOT accept `layout`, which already has its own dedicated tools. Dashboard appearance SHALL be
the same stored field the web UI reads and writes, and `get_dashboard` SHALL return it. The tool's description SHALL
state exactly the fields it accepts and its return shape, guarded by a test that fails when the description and the
accepted fields diverge, and SHALL NOT claim that any field is covered elsewhere on the MCP surface unless it is.

#### Scenario: Agent corrects a dashboard name
- **WHEN** an agent calls `update_dashboard` with a `dashboardId` and a new `name`
- **THEN** the tool PATCHes the backend with only `name` and returns the dashboard with the new name

#### Scenario: Rename preserves the dashboard id
- **WHEN** an agent renames a dashboard via `update_dashboard`
- **THEN** the returned dashboard's id is the same id it had before the rename, and any link built from that id
  still resolves

#### Scenario: A name containing an ampersand is not entity-encoded
- **WHEN** an agent calls `update_dashboard` with a name containing `&`
- **THEN** the stored name contains a literal `&` and never acquires an HTML entity such as `&amp;` anywhere on the
  MCP request or response path

#### Scenario: Agent sets dashboard appearance and reads it back
- **WHEN** an agent calls `update_dashboard` with a `dashboardId` and an `appearance`
- **THEN** the tool PATCHes only `appearance`, and a following `get_dashboard` returns that appearance

#### Scenario: Appearance set in the UI is readable over MCP
- **WHEN** a dashboard's appearance was set through the web UI
- **THEN** `get_dashboard` returns that same appearance

#### Scenario: Appearance missing one key is rejected
- **WHEN** an agent calls `update_dashboard` with an `appearance` that omits `background` or `gridBackground`
- **THEN** the tool returns an error result and sends no request

#### Scenario: Neither field supplied
- **WHEN** an agent calls `update_dashboard` with neither `name` nor `appearance`
- **THEN** the tool returns an error result and sends no request
