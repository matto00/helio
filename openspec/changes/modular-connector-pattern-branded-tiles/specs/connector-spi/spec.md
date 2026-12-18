## MODIFIED Requirements

### Requirement: ConnectorDriver capability metadata
Every `ConnectorDriver[Config]` implementation SHALL expose a `metadata: ConnectorMetadata` value with
fields `kind: String`, `displayName: String`, `supportsIncremental: Boolean`, `authKind: String`,
`transport` (one of `http`, `sql`, `file`, `manual`), and
`requiredFields: Vector[ConnectorFieldDescriptor]` (each descriptor carrying `name: String`,
`label: String`, `secret: Boolean`, describing a required config field with no value), describing
static capabilities of the connector (not a specific config instance).

#### Scenario: SqlConnector exposes metadata
- **WHEN** `SqlConnectorDriver.metadata` is read
- **THEN** it returns a `ConnectorMetadata` with `kind == "sql"`, `supportsIncremental == false`, transport `sql`, and
  `requiredFields` containing an entry named `password` with `secret == true`

#### Scenario: RestApiConnector exposes metadata
- **WHEN** `RestApiConnectorDriver.metadata` (the companion object's dependency-free `val`) or a
  `RestApiConnectorDriver` instance's `metadata` member (which delegates to it) is read
- **THEN** it returns a `ConnectorMetadata` with `kind == "rest_api"`, `supportsIncremental == false`, transport
  `http`, and `requiredFields` containing an entry named `url` with `secret == false`

## ADDED Requirements

### Requirement: Auth-type vocabulary with a reserved OAuth slot
The connector layer SHALL declare one auth-type vocabulary: `none`, `bearer`, `api_key`, `basic` and `oauth2`. Each
value SHALL state whether it is implemented. `none`, `bearer`, `api_key` and `basic` (today: SQL user and password) are
implemented; `oauth2` is declared and not implemented. Declaring the vocabulary SHALL NOT change which auth types
`POST /api/connectors`, `PATCH /api/connectors/:id`, source creation or the REST/SQL drivers accept, nor how a stored
connector row's `config.authType` is read.

#### Scenario: OAuth is declared but not implemented
- **WHEN** the vocabulary is enumerated
- **THEN** it contains `oauth2` marked not implemented, and every other value marked implemented

#### Scenario: Stored connector rows still load unchanged
- **WHEN** a stored `rest_api` connector row written before this change (any of `none`, `bearer`, `api_key`, with or
  without `apiKeyName`, `apiKeyPlacement`, `defaultHeaders`, `implicit`) is read
- **THEN** it reads to the same auth shape it read to before this change

### Requirement: Sync-marker seam on the read path
Every source read SHALL accept an optional sync marker, either a since-instant or an opaque cursor, defaulting to none:
the SPI `fetch`, and the run-path reads the engine actually calls (the REST in-unit fetch and the SQL pooled fetch).
The engine's source load SHALL pass none in this change. No current driver uses a marker: REST and SQL SHALL send the
same request or query and return the same rows whether a marker is passed or not. The marker exists only so
incremental sync (HEL-606) can pass one from the source through the load without changing these signatures again.

#### Scenario: A marker is ignored on the REST run path
- **WHEN** a REST source is read through the run path once with no marker and once with a since-instant marker
- **THEN** both reads send the identical request (method, URL, query, headers, body) and return the same rows

#### Scenario: A marker is ignored on the SQL run path
- **WHEN** a SQL source is read through the pooled run path once with no marker and once with a cursor marker
- **THEN** both reads run the identical query and return the same rows

#### Scenario: Runs pass no marker
- **WHEN** a pipeline run loads its REST and SQL roots
- **THEN** each read is called with no marker
