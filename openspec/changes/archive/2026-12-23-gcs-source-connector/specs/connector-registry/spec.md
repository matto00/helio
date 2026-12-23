## MODIFIED Requirements

<!-- Scenario names below keep "seven" / "SQL and REST" on purpose: openspec validate refuses a renamed scenario in a
MODIFIED block. Their bodies are authoritative (nine kinds, bigquery and gcs included). -->

### Requirement: ConnectorRegistry enumerates every source kind
The backend SHALL define `ConnectorRegistry` in `com.helio.domain` exposing `all: Vector[ConnectorMetadata]`
containing exactly one entry per source kind (`csv`, `rest_api`, `sql`, `dataset`, `text`, `pdf`,
`image`, `bigquery`, `gcs`). Every entry SHALL be reachable from a dependency-free static context — no `ActorSystem`,
no constructor arguments, no instance state — since `DataSourceKind.All` (a static value read from
contexts with no `ActorSystem` in scope, e.g. `DataSourceProtocol.scala`'s JSON discriminators,
`DataSourceRepository.scala`) derives from this registry. Entries for kinds with a `ConnectorDriver[Config]`
SPI implementation (`sql`, `rest_api`, `bigquery`, `gcs`) SHALL be sourced from that implementation's dependency-free
static `metadata` value (`SqlConnectorDriver.metadata`, an `object` member; `RestApiConnectorDriver.metadata`,
`BigQueryConnectorDriver.metadata` and `GcsConnectorDriver.metadata`, companion-object `val`s — never an instance
member, since constructing a driver requires an `ActorSystem`); entries for kinds without a live SPI implementation
(`csv`, `dataset`, `text`, `pdf`, `image`) SHALL be static `ConnectorMetadata` values registered directly in
`ConnectorRegistry`. The `gcs` entry SHALL declare the `object_storage` transport and the `service_account` auth kind,
and SHALL be listed by `GET /api/connector-types` whatever the caller's flags (that route lists kinds, not tiles).

#### Scenario: Registry contains all seven kinds
- **WHEN** `ConnectorRegistry.all` is read
- **THEN** it contains exactly one `ConnectorMetadata` entry for each of `csv`, `rest_api`, `sql`,
  `dataset`, `text`, `pdf`, `image`, `bigquery`, `gcs`, and no others

#### Scenario: SQL and REST entries are sourced from dependency-free static metadata
- **WHEN** `ConnectorRegistry.all` is read
- **THEN** the `sql` entry equals `SqlConnectorDriver.metadata`, the `rest_api` entry equals
  `RestApiConnectorDriver.metadata`, the `bigquery` entry equals `BigQueryConnectorDriver.metadata` and the `gcs` entry
  equals `GcsConnectorDriver.metadata` (companion object `val`s) — constructing none of them requires an
  `ActorSystem` or any other dependency

#### Scenario: DataSourceKind's static call sites never need to construct a connector
- **WHEN** `DataSourceKind.All` is read from a context with no `ActorSystem` in scope (e.g.
  `DataSourceProtocol.scala`'s JSON discriminators or `DataSourceRepository.scala`)
- **THEN** the read succeeds without constructing a `RestApiConnectorDriver` instance or any other
  connector requiring runtime dependencies

### Requirement: GET /api/connector-types returns the registry
The backend SHALL expose `GET /api/connector-types` in the authenticated route tree, returning a JSON
array where each element carries `kind`, `displayName`, `supportsIncremental`, `authKind`, `transport`, and
`requiredFields` (an array of `{ name, label, secret }` objects) — one element per
`ConnectorRegistry.all` entry, in registry order. `transport` SHALL be one of `http`, `sql`, `file`, `manual`,
`object_storage` (`rest_api` and `bigquery` are `http`; `sql` is `sql`; `csv`, `text`, `pdf` and `image` are `file`;
`dataset` is `manual`; `gcs` is `object_storage`). The response SHALL NOT include any credential or secret field
value, only field descriptors. Every other field keeps its pre-change value. The route previously served at
`GET /api/connectors`; that path is freed for a future entity endpoint and no longer serves this response.

#### Scenario: Authenticated client fetches the registry
- **WHEN** an authenticated client sends `GET /api/connector-types`
- **THEN** the response is `200 OK` with a JSON array of 9 entries, each including `requiredFields`
  descriptors and a `transport`, with no secret values present anywhere in the payload

#### Scenario: Existing fields are unchanged
- **WHEN** the 8 pre-existing entries are compared with the pre-change response
- **THEN** `kind`, `displayName`, `supportsIncremental`, `authKind`, `transport` and `requiredFields` are identical for
  every entry

#### Scenario: Unauthenticated request is rejected
- **WHEN** a client sends `GET /api/connector-types` without a valid session/token
- **THEN** the response is `401 Unauthorized`, matching the existing authenticated-route-tree
  behavior for sibling endpoints

### Requirement: list_connector_types MCP tool
The MCP server SHALL expose a `list_connector_types` read tool (`helio-mcp/src/tools/read.ts` +
`helioApi.ts`) that calls `GET /api/connector-types` and returns the response verbatim as the tool
result, following the existing `guarded(() => api.xxx())` pass-through pattern used by the other read
tools. Its description SHALL name the `transport` field. The tool was previously named `list_connectors`; that name
is retired.

#### Scenario: Agent enumerates connectors before creating a source
- **WHEN** an agent calls `list_connector_types`
- **THEN** the tool returns the same 9-entry registry payload the HTTP endpoint returns, including
  each kind's `requiredFields` and `transport`, so the agent can determine what a `create_*_data_source` call needs
  before calling it
