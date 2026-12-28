# connector-registry Specification

## Purpose
A `ConnectorRegistry` enumerating every source kind's `ConnectorMetadata` (capabilities plus
required config fields), exposed via `GET /api/connector-types` and an MCP `list_connector_types`
tool, so an agent or the frontend "Add source" toggle can discover what connectors exist and what
each needs.

## Requirements

### Requirement: ConnectorRegistry enumerates every source kind
The backend SHALL define `ConnectorRegistry` in `com.helio.domain` exposing `all: Vector[ConnectorMetadata]`
containing exactly one entry per source kind (`csv`, `rest_api`, `sql`, `dataset`, `text`, `pdf`,
`image`, `bigquery`, `gcs`, `s3`, `webhook`, `twitch`, `snowflake`). Every entry SHALL be reachable from a dependency-free static context — no `ActorSystem`,
no constructor arguments, no instance state — since `DataSourceKind.All` (a static value read from
contexts with no `ActorSystem` in scope, e.g. `DataSourceProtocol.scala`'s JSON discriminators,
`DataSourceRepository.scala`) derives from this registry. Entries for kinds with a `ConnectorDriver[Config]`
SPI implementation (`sql`, `rest_api`, `bigquery`, `gcs`, `s3`, `twitch`, `snowflake`) SHALL be sourced from that implementation's dependency-free
static `metadata` value (`SqlConnectorDriver.metadata`, an `object` member; `RestApiConnectorDriver.metadata`,
`BigQueryConnectorDriver.metadata`, `GcsConnectorDriver.metadata`, `S3ConnectorDriver.metadata`, `TwitchConnectorDriver.metadata` and
`SnowflakeConnectorDriver.metadata`, companion-object `val`s — never an instance
member, since constructing a driver requires an `ActorSystem`); entries for kinds without a live SPI implementation
(`csv`, `dataset`, `text`, `pdf`, `image`, `webhook`) SHALL be static `ConnectorMetadata` values registered directly in
`ConnectorRegistry`. The `gcs` entry SHALL declare the `object_storage` transport and the `service_account` auth kind;
the `s3` entry SHALL declare the `object_storage` transport and the `access_key` auth kind; the `webhook` entry SHALL
declare the `push` transport and the `none` auth kind (the user supplies no credential); the `twitch` entry SHALL
declare the `http` transport and the `oauth2` auth kind; the `snowflake` entry SHALL declare the `http` transport and the
`key_pair` auth kind. All five SHALL be listed by
`GET /api/connector-types` whatever the caller's flags (that route lists kinds, not tiles).

#### Scenario: Registry contains all seven kinds
- **WHEN** `ConnectorRegistry.all` is read
- **THEN** it contains exactly one `ConnectorMetadata` entry for each of `csv`, `rest_api`, `sql`,
  `dataset`, `text`, `pdf`, `image`, `bigquery`, `gcs`, `s3`, `webhook`, `twitch`, `snowflake`, and no others

#### Scenario: SQL and REST entries are sourced from dependency-free static metadata
- **WHEN** `ConnectorRegistry.all` is read
- **THEN** the `sql` entry equals `SqlConnectorDriver.metadata`, the `rest_api` entry equals
  `RestApiConnectorDriver.metadata`, the `bigquery` entry equals `BigQueryConnectorDriver.metadata`, the `gcs` entry
  equals `GcsConnectorDriver.metadata`, the `s3` entry equals `S3ConnectorDriver.metadata`, the `twitch` entry
  equals `TwitchConnectorDriver.metadata` and the `snowflake` entry equals `SnowflakeConnectorDriver.metadata` (companion object
  `val`s) — constructing none of them requires an `ActorSystem` or any other dependency

#### Scenario: DataSourceKind's static call sites never need to construct a connector
- **WHEN** `DataSourceKind.All` is read from a context with no `ActorSystem` in scope (e.g.
  `DataSourceProtocol.scala`'s JSON discriminators or `DataSourceRepository.scala`)
- **THEN** the read succeeds without constructing a `RestApiConnectorDriver` instance or any other
  connector requiring runtime dependencies

### Requirement: DataSourceKind derives from the registry
`DataSourceKind.All` SHALL be computed as `ConnectorRegistry.all.map(_.kind).toSet` rather than a
literal `Set[String]`. `DataSourceKind.parseKind` SHALL accept every kind string present in `All`,
plus the literal `"static"` as a temporary wire alias resolving to `"dataset"` (removed no earlier
than one minor release after this change ships), and reject any other string with the same error
message shape as before.

#### Scenario: parseKind behavior is unchanged for existing kinds
- **WHEN** `DataSourceKind.parseKind` is called with any of `csv`, `rest_api`, `sql`, `dataset`,
  `text`, `pdf`, `image`
- **THEN** it returns `Right` with that same kind string, identical to pre-change behavior

#### Scenario: parseKind resolves the static alias to dataset
- **WHEN** `DataSourceKind.parseKind` is called with `"static"`
- **THEN** it returns `Right("dataset")`

#### Scenario: parseKind still rejects unknown kinds
- **WHEN** `DataSourceKind.parseKind` is called with a string not present in the registry and not
  the `"static"` alias
- **THEN** it returns `Left` with an "Unknown source type" message listing the valid values

### Requirement: Registry/DataSourceKind enumeration cannot silently drift
A test SHALL fail if a source kind is added to `DataSourceKind` (a new `DataSource` subtype and its
`kind` string) without a corresponding `ConnectorRegistry` registration, or vice versa — this SHALL
NOT rely on prose documentation alone. The `"static"` wire alias SHALL NOT be treated as a distinct
registry kind for this drift check — only `"dataset"` is a registered kind.

#### Scenario: Registry and DataSourceKind.All sets match a kind set fixed independently in the test
- **WHEN** the backend test suite runs `ConnectorRegistrySpec`
- **THEN** it asserts `ConnectorRegistry.all.map(_.kind).toSet == DataSourceKind.All` AND that both
  sets equal a literal kind-name set (containing `dataset`, not `static`) written independently in
  the test file (not derived from either production value), so an un-registered new kind or an
  un-declared registry entry fails the assertion

### Requirement: SourceTypeToggle renders from the registry
The Add Source modal's source-type picker SHALL render one tile per connector brand from a
`GET /api/connector-brands`-backed list rather than a hardcoded set, and SHALL NOT request `GET /api/connector-types`.
For the kinds no feature flag can hide it SHALL render 7 tiles: the 7 pre-change tiles in the same order, with the same
labels, as the pre-change button row. For a user the `bigquerySource` flag is on for, "Google BigQuery" SHALL follow
them. Any other flagged brand's tile SHALL come after those, in brand-list order, only while its flag is on for the user.
The selection SHALL be a brand id; the source kind (and so the form shown) SHALL be the selected brand's kind, so
choosing a tile shows the same form the matching button showed. The picker SHALL be mounted once for the configure
step, above the name field and the kind-specific form, so changing the selection never remounts it or loses focus.
Until the list loads, or if the fetch fails, the picker SHALL render a fallback list identical to the brand registry's
entries that no feature flag can hide, so it never renders empty and never shows a tile the user's flags would remove.

#### Scenario: Toggle renders the same options as before for existing kinds
- **WHEN** `AddSourceModal` opens, the brand list has loaded and every flag is off for the user
- **THEN** the picker renders exactly 7 tiles, in the order REST API, CSV File, Manual, SQL Database, Text/Markdown,
  PDF, Image, with those labels

#### Scenario: BigQuery follows them while its flag is on
- **WHEN** `AddSourceModal` opens, the brand list has loaded and only `bigquerySource` is on for the user
- **THEN** the picker renders exactly 8 tiles: those 7, then "Google BigQuery"

#### Scenario: Choosing a tile selects the same source kind as before
- **WHEN** the user chooses the "SQL Database" tile
- **THEN** the modal shows the SQL source form, exactly as choosing the "SQL Database" button did before this change

#### Scenario: Choosing the BigQuery tile shows the BigQuery form
- **WHEN** a user the `bigquerySource` flag is on for chooses the "Google BigQuery" tile
- **THEN** the modal shows the BigQuery source form, not the CSV or SQL form

#### Scenario: Arrowing across form layouts keeps focus
- **WHEN** focus is on the checked "CSV File" tile and the user presses ArrowRight, then ArrowRight again
- **THEN** "Manual" and then "SQL Database" become checked in turn, the matching form shows each time, and focus stays
  on the newly checked tile

#### Scenario: Fetch failure keeps the fallback tiles
- **WHEN** `GET /api/connector-brands` fails
- **THEN** the picker still renders the 7 fallback tiles and stays usable

### Requirement: GET /api/connector-types returns the registry
The backend SHALL expose `GET /api/connector-types` in the authenticated route tree, returning a JSON
array where each element carries `kind`, `displayName`, `supportsIncremental`, `authKind`, `transport`, and
`requiredFields` (an array of `{ name, label, secret }` objects) — one element per
`ConnectorRegistry.all` entry, in registry order. `transport` SHALL be one of `http`, `sql`, `file`, `manual`,
`object_storage`, `push` (`rest_api`, `bigquery`, `twitch` and `snowflake` are `http`; `sql` is `sql`; `csv`, `text`, `pdf` and `image` are `file`;
`dataset` is `manual`; `gcs` and `s3` are `object_storage`; `webhook` is `push`). The response SHALL NOT include any credential or secret field
value, only field descriptors. Every other field keeps its pre-change value. The route previously served at
`GET /api/connectors`; that path is freed for a future entity endpoint and no longer serves this response.

#### Scenario: Authenticated client fetches the registry
- **WHEN** an authenticated client sends `GET /api/connector-types`
- **THEN** the response is `200 OK` with a JSON array of 13 entries, each including `requiredFields`
  descriptors and a `transport`, with no secret values present anywhere in the payload

#### Scenario: Existing fields are unchanged
- **WHEN** the 12 pre-existing entries are compared with the pre-change response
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

### Requirement: Connector metadata states whether a read is billed

`ConnectorMetadata` SHALL have a required `billedPerRead` boolean, and `GET /api/connector-types` (and so the MCP
`list_connector_types` tool) SHALL carry it for every kind. It SHALL be true for a kind whose provider bills the
account holder for each query or read.

#### Scenario: Agent reads the registry
- **WHEN** an agent calls `list_connector_types`
- **THEN** the `bigquery` and `snowflake` entries have `billedPerRead: true`, and the `sql` and `twitch` entries have `billedPerRead: false`
