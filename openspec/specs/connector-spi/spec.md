# connector-spi Specification

## Purpose
Shared `ConnectorDriver[Config]` trait (test/inferSchema/fetch, plus capability metadata) that every
v1.9 data connector implements, giving `SqlConnectorDriver`, `RestApiConnectorDriver`, and future
connectors one lifecycle contract to build on.

## Requirements

### Requirement: testConnection is a cheap reachability check
`testConnection` SHALL NOT perform a full data fetch. For SQL, it SHALL open and close a JDBC
connection without executing the configured query. For REST, it SHALL issue the configured
request/auth/headers and inspect only the response status, without parsing the response body as
JSON.

#### Scenario: SQL testConnection does not execute the query
- **WHEN** `SqlConnectorDriver.testConnection` is called with a config whose `query` would fail to
  parse as valid SQL for the target dialect
- **THEN** the call succeeds as long as the connection itself can be opened (the query is never sent)

#### Scenario: REST testConnection succeeds on a non-JSON response
- **WHEN** `RestApiConnectorDriver.testConnection` is called against an endpoint that returns a 200
  with a non-JSON body
- **THEN** the result is `Right(())` (no JSON parse attempted)

### Requirement: fetch returns normalized JsObject rows
`fetch(config, maxRows, resolveContext)` SHALL return a `FetchOutcome` carrying a `Vector[JsValue]`
where each element is the JsObject shape already consumed by `SchemaInferenceEngine` and
`SourceService` (one JsObject per row), bounded by `maxRows`, together with whether the read was
truncated (by `maxRows`, or by the object bounds of a multi-object read, in which case the outcome also
carries how many objects were read) and, when the implementation actually observed it, the number of rows
available before truncation.

`FetchOutcome.truncated` and `FetchOutcome.availableRowCount` SHALL be independent: an
implementation that can prove truncation without observing a total SHALL report
`truncated = true` with `availableRowCount = None`. An implementation SHALL NOT derive
`availableRowCount` from a saturation heuristic.

An implementation SHALL report `truncated = false` when the number of available rows equals
`maxRows` exactly and nothing else was left out — reaching the bound is not evidence that rows were discarded.

#### Scenario: SQL fetch row shape matches SourceService's existing row shape
- **WHEN** `SqlConnectorDriver.fetch(config, maxRows, resolveContext)` succeeds
- **THEN** the returned `FetchOutcome.rows` elements are `JsObject`s equivalent to
  `SqlConnectorDriver.toRows(SqlConnectorDriver.execute(config, maxRows))`

#### Scenario: REST fetch row shape matches SourceService's existing row shape
- **WHEN** `RestApiConnectorDriver.fetch(config, maxRows, resolveContext)` succeeds
- **THEN** the returned `FetchOutcome.rows` elements are equivalent to
  `RestApiConnectorDriver.toRows(RestApiConnectorDriver.fetch(config))`, truncated to `maxRows`

#### Scenario: REST fetch reports an exact available-row count
- **WHEN** `RestApiConnectorDriver.fetch` parses a body into more rows than `maxRows`
- **THEN** `FetchOutcome.availableRowCount` is the parsed row count and `FetchOutcome.truncated` is `true`

#### Scenario: SQL fetch reports truncation without a total
- **WHEN** `SqlConnectorDriver.fetch` finds more than `maxRows` rows available
- **THEN** `FetchOutcome.truncated` is `true`, `FetchOutcome.availableRowCount` is `None`, and
  `FetchOutcome.rows` has exactly `maxRows` elements

#### Scenario: A multi-object fetch that left objects out
- **WHEN** an `s3` or `gcs` source with `objectMatch`, not `refreshMode: newest`, matches 201 objects holding fewer than `maxRows` rows
- **THEN** `FetchOutcome.truncated` is `true`, `availableRowCount` is `None` and the outcome says 200 objects were read

### Requirement: refresh has no distinct SPI method
The `ConnectorDriver` trait SHALL document (not implement as a separate method) that the default
refresh semantics is a full re-fetch via `fetch`; incremental/streaming refresh is out of scope for
this trait and is deferred to a future extension.

#### Scenario: No refresh method on the trait
- **WHEN** the `ConnectorDriver[Config]` trait's member list is inspected
- **THEN** it contains no `refresh` method — only `testConnection`, `inferSchema`, `fetch`, and
  `metadata`

### Requirement: Shared ConnectorDriver lifecycle trait
The backend SHALL define a trait `ConnectorDriver[Config]` in `com.helio.domain` exposing a
`testConnection(config: Config)(implicit ec: ExecutionContext): Future[Either[String, Unit]]`, an
`inferSchema(config: Config)(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]]`,
and a `fetch(config: Config, maxRows: Int)(implicit ec: ExecutionContext): Future[Either[String,
Vector[JsValue]]]` method. The trait SHALL be generic over the connector-specific config type rather
than requiring a common config supertype.

#### Scenario: Trait compiles and is generic over config type
- **WHEN** the backend is compiled
- **THEN** `ConnectorDriver[Config]` is defined with `testConnection`, `inferSchema`, and `fetch`
  members parameterized by `Config`

#### Scenario: Trait methods accept a caller-supplied ExecutionContext
- **WHEN** `testConnection`, `inferSchema`, or `fetch` is called on any `ConnectorDriver[Config]`
  implementation
- **THEN** the call requires an `implicit ExecutionContext` in scope at the call site — no
  implementation sources one internally (e.g. via `ExecutionContext.global`)

### Requirement: SqlConnectorDriver and RestApiConnectorDriver implement ConnectorDriver
`SqlConnectorDriver` SHALL implement `ConnectorDriver[SqlSourceConfig]` and `RestApiConnectorDriver`
SHALL implement `ConnectorDriver[RestApiConfig]`, both reachable as `ConnectorDriver[_]` instances,
without modifying the existing public methods (`execute`, `inferSchema(rows)`, `toRows`, `checkQuery`,
`fetch`, `doFetch`) or their behavior.

#### Scenario: SqlConnector is reachable as a Connector
- **WHEN** `SqlConnectorDriver` is referenced as `ConnectorDriver[SqlSourceConfig]`
- **THEN** its `testConnection`, `inferSchema`, and `fetch` methods are callable through the trait
  interface

#### Scenario: RestApiConnector is reachable as a Connector
- **WHEN** a `RestApiConnectorDriver` instance is referenced as `ConnectorDriver[RestApiConfig]`
- **THEN** its `testConnection`, `inferSchema`, and `fetch` methods are callable through the trait
  interface

#### Scenario: Existing SqlConnector/RestApiConnector behavior unchanged
- **WHEN** `SourceService` calls `SqlConnectorDriver.execute`, `SqlConnectorDriver.inferSchema(rows)`,
  `RestApiConnectorDriver.fetch(config)`, or `RestApiConnectorDriver.toRows(json)` as it did before
  this change (under their pre-change names)
- **THEN** the return values, error strings, and side effects are identical to pre-change behavior

### Requirement: ConnectorDriver capability metadata
Every `ConnectorDriver[Config]` implementation SHALL expose a `metadata: ConnectorMetadata` value with
fields `kind: String`, `displayName: String`, `supportsIncremental: Boolean`, `authKind: String`,
`transport` (one of `http`, `sql`, `file`, `manual`, `object_storage`), and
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

#### Scenario: GcsConnector exposes metadata
- **WHEN** `GcsConnectorDriver.metadata` is read
- **THEN** it returns a `ConnectorMetadata` with `kind == "gcs"`, `supportsIncremental == false`, transport
  `object_storage`, `authKind == "service_account"`, and `requiredFields` containing `serviceAccountKey` with
  `secret == true`

### Requirement: Auth-type vocabulary with a reserved OAuth slot
The connector layer SHALL declare one auth-type vocabulary: `none`, `bearer`, `api_key`, `basic`, `oauth2`,
`service_account`, `access_key`, `oauth2_client_credentials`, `key_pair` and `oauth2_authorization_code`. Each value
SHALL state whether it is implemented, and every one of them is: `basic` means a SQL source's user and password today,
and `oauth2` is implemented for a Connector with the `google_sheets` provider, and for the `twitch` kind, which holds
its own grant and has no Connector. Declaring the vocabulary SHALL NOT change which auth types `POST /api/connectors`,
`PATCH /api/connectors/:id`, source creation or the REST/SQL drivers accept, nor how a stored connector row's
`config.authType` is read.

#### Scenario: OAuth is declared but not implemented
- **WHEN** the vocabulary is enumerated
- **THEN** it contains `oauth2`, `oauth2_client_credentials` and `oauth2_authorization_code` as separate values, every
  value marked implemented

#### Scenario: Stored connector rows still load unchanged
- **WHEN** a stored `rest_api` connector row written before this change (any of `none`, `bearer`, `api_key`, with or
  without `apiKeyName`, `apiKeyPlacement`, `defaultHeaders`, `implicit`) is read
- **THEN** it reads to the same auth shape it read to before this change

### Requirement: Sync-marker seam on the read path
Every source read SHALL accept an optional sync marker, either a since-instant or an opaque cursor, defaulting to none:
the SPI `fetch`, and the run-path reads the engine actually calls (the REST in-unit fetch and the SQL pooled fetch).
The engine's source load SHALL pass none in this change. No current driver uses a marker: REST and SQL SHALL send the
same request or query and return the same rows whether a marker is passed or not. The marker exists only so
incremental pulls of SQL and REST sources (the changes that follow HEL-606) can pass one from the source through the load without
changing these signatures again. A webhook source in `incremental` mode passes none: a push source resumes from nothing.

#### Scenario: A marker is ignored on the REST run path
- **WHEN** a REST source is read through the run path once with no marker and once with a since-instant marker
- **THEN** both reads send the identical request (method, URL, query, headers, body) and return the same rows

#### Scenario: A marker is ignored on the SQL run path
- **WHEN** a SQL source is read through the pooled run path once with no marker and once with a cursor marker
- **THEN** both reads run the identical query and return the same rows

#### Scenario: Runs pass no marker
- **WHEN** a pipeline run loads its REST and SQL roots
- **THEN** each read is called with no marker
