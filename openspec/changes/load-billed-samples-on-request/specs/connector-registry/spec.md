## ADDED Requirements

### Requirement: Connector metadata states whether a read is billed

`ConnectorMetadata` SHALL have a required `billedPerRead` boolean, and `GET /api/connector-types` (and so the MCP
`list_connector_types` tool) SHALL carry it for every kind. It SHALL be true for a kind whose provider bills the
account holder for each query or read.

#### Scenario: Agent reads the registry
- **WHEN** an agent calls `list_connector_types`
- **THEN** the `bigquery` and `snowflake` entries have `billedPerRead: true`, and the `sql` and `twitch` entries have `billedPerRead: false`
