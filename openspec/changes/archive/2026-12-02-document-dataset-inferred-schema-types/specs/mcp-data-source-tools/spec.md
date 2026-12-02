## ADDED Requirements

### Requirement: Agent-facing descriptions distinguish materialized from declared column types
The helio-mcp tool descriptions of `get_workspace_context`, `list_data_sources`, `create_data_source` and
`get_dataset_schema`, and the description of `schemas/sources/data-source.schema.json`, SHALL state that for a `dataset`
source `inferredSchema` reports each column's materialized (runtime) type, so a column declared `integer` lists as
`float` and one declared `timestamp` lists as `string` once it holds values, that for a JSON, REST or SQL source it is
the inferred type (an inferred `integer` materializes as a number, `timestamp` as a string; other source kinds are not
claimed), and that a dataset's declared types are read from `get_dataset_schema`
(`GET /api/data-sources/:id/schema`). The `get_dataset_schema` description SHALL NOT direct the agent to call itself. This SHALL NOT change any response shape or
value.

#### Scenario: Workspace context description names the declared-type source
- **WHEN** an agent lists the helio-mcp tools
- **THEN** the `get_workspace_context` and `list_data_sources` descriptions say that for a `dataset` source `inferredSchema` is the
  materialized type (and the inferred type for JSON, REST and SQL sources) and point to `get_dataset_schema` for declared types

#### Scenario: Dataset tool descriptions state the difference
- **WHEN** an agent reads the `create_data_source` or `get_dataset_schema` description
- **THEN** it says the listed `inferredSchema` may differ from the declared types (integer lists as float, timestamp as
  string) and that `get_dataset_schema` holds the declared types

#### Scenario: Contract description states the difference
- **WHEN** a reader opens `schemas/sources/data-source.schema.json`
- **THEN** its description states that `inferredSchema` is the materialized type and that declared dataset types are
  served by `GET /api/data-sources/:id/schema`
