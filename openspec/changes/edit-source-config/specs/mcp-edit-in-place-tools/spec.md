## MODIFIED Requirements

### Requirement: update_data_source MCP tool
The MCP server SHALL expose an `update_data_source` tool that accepts a `dataSourceId`, an optional `name` and an
optional `config`, PATCHes `PATCH /api/data-sources/:id` with only the provided fields, and returns the backend's
response. At least one of `name` or `config` SHALL be required. `config` SHALL accept exactly the keys the backend lets
an owner edit (REST `pagination`, `rateLimit`, `rowCap`, `maxResponseBytes`, `endpoint`, `method`, `queryParams`,
`headers`, `body`, `bodyContentType`, `rootSelector`, `parameters`; SQL `rowCap`, `query`) with the same bounds as
`create_rest_data_source` and `create_sql_data_source`, and SHALL accept `null` on an optional key to reset it. The tool
SHALL NOT accept a connector id, a SQL connection field or a credential.

#### Scenario: Agent renames a data source
- **WHEN** an agent calls `update_data_source` with `dataSourceId` and a new `name`
- **THEN** the tool PATCHes the backend and returns the updated data source with the new name

#### Scenario: Agent adds pagination to a REST source
- **WHEN** an agent calls `update_data_source` with `config: {pagination: {style: "link"}}`
- **THEN** the PATCH body is `{config: {pagination: {style: "link"}}}` and the tool returns the backend response

#### Scenario: Out-of-bounds value is refused before the request
- **WHEN** an agent calls `update_data_source` with `config: {rowCap: 0}`
- **THEN** the tool refuses with a message naming `rowCap`, and no request is sent

#### Scenario: Neither name nor config
- **WHEN** an agent calls `update_data_source` with only `dataSourceId`
- **THEN** the tool refuses, and no request is sent
