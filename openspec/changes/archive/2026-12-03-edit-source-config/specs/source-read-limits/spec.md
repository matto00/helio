## MODIFIED Requirements

### Requirement: An out-of-range limit fails loudly at every write path

A `rowCap` or `maxResponseBytes` outside its allowed range, or of the wrong JSON type, SHALL be rejected with a `400`
whose message names the field and its allowed range. The value SHALL NOT be clamped, rounded, or silently dropped.
This SHALL hold at every path that writes or validates a REST or SQL source config: source create, the source config
edit (`PATCH /api/data-sources/:id` with `config`), REST infer and test, pipeline create with an inline root, pipeline
root writes and dry runs, agent pipeline proposals with inline sources, and the in-app assistant's proposal tool. The
limits of an existing source can be changed through the source config edit, which validates them with the same rules
as create.

#### Scenario: A row cap over the ceiling is refused
- **WHEN** a client creates a REST source with `rowCap: 25001`
- **THEN** the response is `400` naming `rowCap` and the 25,000 ceiling, and no source is written

#### Scenario: A zero or negative row cap is refused
- **WHEN** a client creates a SQL source with `rowCap: 0`
- **THEN** the response is `400` naming `rowCap` and its range

#### Scenario: An inline pipeline root over the ceiling is refused
- **WHEN** a client creates a pipeline whose inline REST root has `rowCap: 100000`
- **THEN** the response is `400` naming `rowCap`, and neither the pipeline nor the source is written

#### Scenario: An edit over the ceiling is refused
- **WHEN** the owner patches an existing REST source with `config: {maxResponseBytes: 16777217}`
- **THEN** the response is `400` naming `maxResponseBytes` and its range, and the stored config is unchanged

#### Scenario: A stored value above the ceiling fails the read loudly
- **WHEN** a stored source config carries a `rowCap` above the current ceiling (written before the ceiling was lowered)
- **THEN** the source is still listed, and a run over it fails with an error naming the source and the ceiling, and
  does not read at a clamped cap

### Requirement: Limits reach the server from every client

A `rowCap` or `maxResponseBytes` supplied to any helio-mcp tool that creates or edits a REST or SQL source (standalone,
inline pipeline root, proposal, or `update_data_source`) SHALL reach the backend request unchanged; no client SHALL
accept the field and drop it.

#### Scenario: An MCP-created source keeps its row cap
- **WHEN** an agent creates a SQL source through helio-mcp with `rowCap: 5000`
- **THEN** the backend request body carries `rowCap: 5000`

#### Scenario: An MCP edit carries the new row cap
- **WHEN** an agent calls `update_data_source` with `config: {rowCap: 5000}`
- **THEN** the backend PATCH body carries `config.rowCap: 5000`
