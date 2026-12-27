## MODIFIED Requirements

### Requirement: ConnectorRegistry enumerates every source kind
The backend SHALL define `ConnectorRegistry` in `com.helio.domain` exposing `all: Vector[ConnectorMetadata]`
containing exactly one entry per source kind (`csv`, `rest_api`, `sql`, `dataset`, `text`, `pdf`,
`image`, `bigquery`, `gcs`, `s3`, `webhook`, `snowflake`). Every entry SHALL be reachable from a dependency-free static context — no `ActorSystem`,
no constructor arguments, no instance state — since `DataSourceKind.All` (a static value read from
contexts with no `ActorSystem` in scope, e.g. `DataSourceProtocol.scala`'s JSON discriminators,
`DataSourceRepository.scala`) derives from this registry. Entries for kinds with a `ConnectorDriver[Config]`
SPI implementation (`sql`, `rest_api`, `bigquery`, `gcs`, `s3`, `snowflake`) SHALL be sourced from that implementation's dependency-free
static `metadata` value (`SqlConnectorDriver.metadata`, an `object` member; `RestApiConnectorDriver.metadata`,
`BigQueryConnectorDriver.metadata`, `GcsConnectorDriver.metadata`, `S3ConnectorDriver.metadata` and `SnowflakeConnectorDriver.metadata`, companion-object `val`s — never an instance
member, since constructing a driver requires an `ActorSystem`); entries for kinds without a live SPI implementation
(`csv`, `dataset`, `text`, `pdf`, `image`, `webhook`) SHALL be static `ConnectorMetadata` values registered directly in
`ConnectorRegistry`. The `gcs` entry SHALL declare the `object_storage` transport and the `service_account` auth kind;
the `s3` entry SHALL declare the `object_storage` transport and the `access_key` auth kind; the `webhook` entry SHALL
declare the `push` transport and the `none` auth kind (the user supplies no credential); the `snowflake` entry SHALL
declare the `http` transport and the `key_pair` auth kind. All four SHALL be listed by
`GET /api/connector-types` whatever the caller's flags (that route lists kinds, not tiles).

#### Scenario: Registry contains all seven kinds
- **WHEN** `ConnectorRegistry.all` is read
- **THEN** it contains exactly one `ConnectorMetadata` entry for each of `csv`, `rest_api`, `sql`,
  `dataset`, `text`, `pdf`, `image`, `bigquery`, `gcs`, `s3`, `webhook`, `snowflake`, and no others

#### Scenario: SQL and REST entries are sourced from dependency-free static metadata
- **WHEN** `ConnectorRegistry.all` is read
- **THEN** the `sql` entry equals `SqlConnectorDriver.metadata`, the `rest_api` entry equals
  `RestApiConnectorDriver.metadata`, the `bigquery` entry equals `BigQueryConnectorDriver.metadata`, the `gcs` entry
  equals `GcsConnectorDriver.metadata`, the `s3` entry equals `S3ConnectorDriver.metadata` and the `snowflake` entry
  equals `SnowflakeConnectorDriver.metadata` (companion object
  `val`s) — constructing none of them requires an `ActorSystem` or any other dependency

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
`object_storage`, `push` (`rest_api`, `bigquery` and `snowflake` are `http`; `sql` is `sql`; `csv`, `text`, `pdf` and `image` are `file`;
`dataset` is `manual`; `gcs` and `s3` are `object_storage`; `webhook` is `push`). The response SHALL NOT include any credential or secret field
value, only field descriptors. Every other field keeps its pre-change value. The route previously served at
`GET /api/connectors`; that path is freed for a future entity endpoint and no longer serves this response.

#### Scenario: Authenticated client fetches the registry
- **WHEN** an authenticated client sends `GET /api/connector-types`
- **THEN** the response is `200 OK` with a JSON array of 12 entries, each including `requiredFields`
  descriptors and a `transport`, with no secret values present anywhere in the payload

#### Scenario: Existing fields are unchanged
- **WHEN** the 11 pre-existing entries are compared with the pre-change response
- **THEN** `kind`, `displayName`, `supportsIncremental`, `authKind`, `transport` and `requiredFields` are identical for
  every entry

#### Scenario: Unauthenticated request is rejected
- **WHEN** a client sends `GET /api/connector-types` without a valid session/token
- **THEN** the response is `401 Unauthorized`, matching the existing authenticated-route-tree
  behavior for sibling endpoints
