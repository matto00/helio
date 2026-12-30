# mcp-edit-in-place-tools Specification

## Purpose
Let an agent edit an existing data source, DataType, pipeline, or pipeline step in place via MCP,
instead of a lossy delete-and-recreate that breaks bindings, run history, and ids.

## Requirements

### Requirement: update_data_source MCP tool
The MCP server SHALL expose an `update_data_source` tool that accepts a `dataSourceId`, an optional `name` and an
optional `config`, PATCHes `PATCH /api/data-sources/:id` with only the provided fields, and returns the backend's
response. At least one of `name` or `config` SHALL be required. `config` SHALL accept exactly the keys the backend lets
an owner edit (REST `pagination`, `rateLimit`, `rowCap`, `maxResponseBytes`, `endpoint`, `method`, `queryParams`,
`headers`, `body`, `bodyContentType`, `rootSelector`, `parameters`; SQL `rowCap`, `query`, `tlsMode`; Google Cloud Storage
and Amazon S3 `rowCap`, `objectKey`, `objectMatch`, `refreshMode`, `format`; BigQuery `rowCap` and `query` or `table`; Snowflake
`rowCap`, `query`, `database`, `schema`) with the same bounds as create, and SHALL
accept `null` on an optional key to reset it. The tool SHALL NOT accept a connector id, a SQL connection field other than
`tlsMode` and `database` (which only a Snowflake source accepts; the backend refuses it on a SQL source), a bucket, a region, a project,
an account, a role, a warehouse or a credential. Its description SHALL say that every edit of a Cloud Storage or S3 source
re-reads it, and that its bucket, region, endpoint and key are fixed. It SHALL say that
an edit of a BigQuery source runs no billed query, and that a Snowflake source keeps its old columns after an edit until it is
refreshed, which can start the warehouse and which this server has no tool for: the user can do it in the app, with
"Re-read columns" in the source's settings.

#### Scenario: Agent renames a data source
- **WHEN** an agent calls `update_data_source` with `dataSourceId` and a new `name`
- **THEN** the tool PATCHes the backend and returns the updated data source with the new name

#### Scenario: Agent adds pagination to a REST source
- **WHEN** an agent calls `update_data_source` with `config: {pagination: {style: "link"}}`
- **THEN** the PATCH body is `{config: {pagination: {style: "link"}}}` and the tool returns the backend response

#### Scenario: Agent points an S3 source at another file
- **WHEN** an agent calls `update_data_source` with `config: {objectKey: "exports/b.csv", rowCap: 5000}`
- **THEN** the PATCH body carries exactly those two keys and the tool returns the backend response

#### Scenario: A bucket is refused before the request
- **WHEN** an agent calls `update_data_source` with `config: {bucket: "other"}`
- **THEN** the tool refuses with a message naming `bucket`, and no request is sent

#### Scenario: Out-of-bounds value is refused before the request
- **WHEN** an agent calls `update_data_source` with `config: {rowCap: 0}`
- **THEN** the tool refuses with a message naming `rowCap`, and no request is sent

#### Scenario: Neither name nor config
- **WHEN** an agent calls `update_data_source` with only `dataSourceId`
- **THEN** the tool refuses, and no request is sent

#### Scenario: Agent edits a Snowflake query
- **WHEN** an agent calls `update_data_source` with `config: {query: "SELECT 1", schema: "PUBLIC"}`
- **THEN** the PATCH body carries exactly those two keys and the tool returns the backend response

#### Scenario: A warehouse is refused before the request
- **WHEN** an agent calls `update_data_source` with `config: {warehouse: "BIG"}` or `config: {projectId: "other"}`
- **THEN** the tool refuses with a message naming the field, and no request is sent

### Requirement: update_pipeline MCP tool
The MCP server SHALL expose an `update_pipeline` tool that accepts a `pipelineId` and a required
`name`, PATCHes `PATCH /api/pipelines/:id`, and returns the updated pipeline summary. The backend's
update surface for a pipeline is rename-only; the tool SHALL NOT accept any other field.

#### Scenario: Agent renames a pipeline
- **WHEN** an agent calls `update_pipeline` with `pipelineId` and a new `name`
- **THEN** the tool PATCHes the backend and returns the updated pipeline summary with the new name

### Requirement: update_pipeline_step MCP tool
The MCP server SHALL expose an `update_pipeline_step` tool that accepts a `stepId` and optional
`config`/`position`, PATCHes `PATCH /api/pipeline-steps/:id` with only the provided fields, and
returns the updated step. The tool SHALL NOT accept a `type` field — a pipeline step's type is
immutable at the backend, so no MCP-layer use of it can succeed.

#### Scenario: Agent edits a step's config in place
- **WHEN** an agent calls `update_pipeline_step` with `stepId` and a new `config`
- **THEN** the tool PATCHes the backend, the step's ordering and id are unchanged, and
  `analyze_pipeline` reflects the new config on that step

#### Scenario: Agent reorders a step
- **WHEN** an agent calls `update_pipeline_step` with `stepId` and a new `position`
- **THEN** the step moves to that position without needing to be deleted and re-added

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

### Requirement: update_panel MCP tool (placement fields only)
The MCP server SHALL expose an `update_panel` tool that accepts a `panelId` and optional
`title`/`type`/`config`/`appearance`, PATCHes `PATCH /api/panels/:id` with only the provided
fields, and returns the updated panel — a **placement-fields-only** tool (HEL-904): `config` is
decoded server-side against the panel's stored `type`, and for an `output`-kind panel the only
`config` field is `outputId` itself (reassigning which Output the placement points at). Editing an
Output's own display config (`fieldMapping`, `chartOptions`, `unit`, `columnWidths`, etc.) is
`update_output`'s job, not `update_panel`'s. `type`, when provided, SHALL only ever match the
panel's stored kind (a no-op) or be rejected by the backend (a panel's kind is immutable); the
tool SHALL NOT silently drop or ignore a rejected value.

#### Scenario: Agent renames a panel without touching its config
- **WHEN** an agent calls `update_panel` with only `panelId` and a new `title`
- **THEN** the tool PATCHes only `title`, and the panel's existing `config`/`appearance` are
  unchanged

#### Scenario: Agent reassigns an output-kind panel to a different Output
- **WHEN** an agent calls `update_panel` with `panelId` and `config: { outputId: "<other-output>" }`
  for an existing `output`-kind panel
- **THEN** the panel's `outputId` becomes the new value, and its id and dashboard layout position
  are preserved (no delete-and-recreate)

#### Scenario: Agent edits a markdown panel's content in place
- **WHEN** an agent calls `update_panel` with `panelId` and `config: { content: "# Updated" }` for
  an existing markdown panel
- **THEN** the panel's `content` becomes `"# Updated"`, its id and layout position are preserved,
  and no delete-and-recreate occurs

#### Scenario: Mismatched type is rejected, not silently applied
- **WHEN** an agent calls `update_panel` with a `type` that differs from the panel's stored kind
- **THEN** the tool surfaces the backend's 400 (panel type is immutable) verbatim, and the panel is
  unchanged
