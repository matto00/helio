# fetch-error-envelope Specification

## Purpose
Shared `CreateSourceEnvelope.build` helper, keyed off `ConnectorDriver[Config].inferSchema`, that
gives any connector a diagnosable, retryable create-time `CreateSourceResponse` envelope by
construction.

## Requirements

### Requirement: Shared create-time envelope helper
The backend SHALL define a helper (`CreateSourceEnvelope.build`) in `com.helio.services`, generic
over any `ConnectorDriver[Config]` implementation, that given a connector instance, its config, an inserted
`DataSource`, and a `OutputRepository/PipelineStepRepository` produces a `Future[CreateSourceResponse]`: calling
`connector.inferSchema(config)` and, on `Left(err)`, returning `CreateSourceResponse(source, dataType
= None, fetchError = Some(err))`; on `Right(schema)`, projecting fields via
`SchemaInferenceFacade.toDataFields`, persisting a new `Output`, and returning
`CreateSourceResponse(source, dataType = Some(...), fetchError = None)`.

#### Scenario: Helper compiles against any Connector[Config] implementation
- **WHEN** the backend is compiled
- **THEN** `CreateSourceEnvelope.build` accepts any `ConnectorDriver[Config]` instance (not just
  `SqlConnectorDriver`/`RestApiConnectorDriver`) without a connector-specific overload

#### Scenario: Failure produces a diagnosable envelope, not an HTTP error
- **WHEN** `connector.inferSchema(config)` resolves to `Left(err)`
- **THEN** the helper returns a `CreateSourceResponse` with `dataType = None` and `fetchError =
  Some(err)`, and does not fail the enclosing `Future`

#### Scenario: Success produces a persisted DataType with no fetchError
- **WHEN** `connector.inferSchema(config)` resolves to `Right(schema)`
- **THEN** the helper persists a `Output` via `SchemaInferenceFacade.toDataFields(schema,
  overrides)` and returns a `CreateSourceResponse` with `dataType = Some(...)` and `fetchError = None`

### Requirement: No raw exception text in fetchError
The helper SHALL forward the `err` string produced by `ConnectorDriver[Config].inferSchema` unmodified —
it SHALL NOT re-wrap, re-prefix, or otherwise transform it. Curation of raw driver/parser/exception
text into a generic category message (HEL-311) happens inside each connector's `inferSchema`
implementation, which also logs the raw cause server-side; the helper trusts that boundary and never
re-derives or duplicates it.

#### Scenario: Curated message passes through unchanged
- **WHEN** a connector's `inferSchema` returns `Left("Request failed")` (a curated HEL-311 category
  message)
- **THEN** the resulting `CreateSourceResponse.fetchError` is exactly `Some("Request failed")` — no
  additional prefix, suffix, or wrapping text

### Requirement: createSql and createRest use the shared helper
`SourceService.createSql` and `SourceService.createRest` SHALL construct their `CreateSourceResponse`
via `CreateSourceEnvelope.build` rather than open-coding the `Left`/`Right` branch logic inline.

#### Scenario: createSql delegates to the helper
- **WHEN** `SourceService.createSql` is called and the SQL source is successfully inserted
- **THEN** the resulting `CreateSourceResponse` is produced by `CreateSourceEnvelope.build`, and is
  identical (field-for-field) to the response `createSql` produced before this change, for both the
  query-succeeds and query-fails cases

#### Scenario: createRest delegates to the helper
- **WHEN** `SourceService.createRest` is called and the REST source is successfully inserted
- **THEN** the resulting `CreateSourceResponse` is produced by `CreateSourceEnvelope.build` (passing
  the request's field overrides), and is identical (field-for-field) to the response `createRest`
  produced before this change, for both the fetch-succeeds and fetch-fails cases

### Requirement: A new connector gets the envelope by construction
Any `ConnectorDriver[Config]` implementation, including one with no create-path-specific code, SHALL
produce a correct `CreateSourceResponse` (success and failure cases) when driven through
`CreateSourceEnvelope.build` — demonstrated by a test-connector fixture.

#### Scenario: Test connector's failure case produces a valid envelope
- **GIVEN** a test `ConnectorDriver[Config]` fixture whose `inferSchema` returns `Left("fixture
  unreachable")`
- **WHEN** `CreateSourceEnvelope.build` is called with that connector and config
- **THEN** the result is `CreateSourceResponse(source, dataType = None, fetchError = Some("fixture
  unreachable"))`

#### Scenario: Test connector's success case produces a valid envelope
- **GIVEN** a test `ConnectorDriver[Config]` fixture whose `inferSchema` returns `Right(schema)` for some
  `InferredSchema`
- **WHEN** `CreateSourceEnvelope.build` is called with that connector and config
- **THEN** the result is `CreateSourceResponse(source, dataType = Some(...), fetchError = None)` with
  the persisted `Output`'s fields matching `SchemaInferenceFacade.toDataFields(schema)`

### Requirement: Envelope contract documented on ConnectorDriver
`ConnectorDriver.scala`'s trait-level doc comment SHALL include a `'''Fetch-error envelope'''` block
documenting that any `ConnectorDriver[Config]` implementation gets a create-time diagnosable envelope
(`CreateSourceResponse` with `dataType = None, fetchError = Some(err)` on failure) for free via
`CreateSourceEnvelope.build`, so future connector tickets reference this contract rather than
re-deriving it.

#### Scenario: Doc comment describes the envelope contract
- **WHEN** a developer reads `ConnectorDriver.scala`'s trait-level doc comment
- **THEN** it includes a `'''Fetch-error envelope'''` block naming `CreateSourceEnvelope.build` and
  describing the failure/success shape, alongside the existing `'''ExecutionContext'''` and
  `'''Schema inference'''` blocks

### Requirement: REST remote error text is capped at the connector
When a REST connector fetch receives a non-2xx response, the error text the connector returns (`HTTP <code>: <body>`)
SHALL be at most 500 Unicode code points, never splitting a surrogate pair, followed by the marker ` … [truncated]`
when it was cut. This SHALL be the same cap and marker as the propose-time dry-run cap, implemented by one shared
function. Text at or under the cap SHALL pass through unchanged. Every consumer of a fetch error (the proposal-apply
blocked-run reason, source `fetchError`, the run `error_log`) SHALL receive only the capped text. A REST connection
test (`POST /api/sources/test`, the assistant `test_connection` tool) does not return `HTTP <code>: <body>`: its
`error` is the readable message defined by the `connection-test-endpoint` capability, which never carries body text
beyond one redacted, markup-free JSON message of at most 160 code points.

#### Scenario: Oversized body on a connection test
- **WHEN** the assistant calls `test_connection` for an inline REST config whose endpoint returns HTTP 500 with a
  100,000-character body
- **THEN** the tool result's error names HTTP 500 and contains none of the body's text (or, for a JSON body, at most
  its 160-code-point message)

#### Scenario: Oversized body on proposal apply
- **WHEN** a proposal is applied with an inline REST root whose endpoint returns HTTP 500 with a 100,000-character body
- **THEN** the blocked-run reason quotes only the capped error text, not the full body

#### Scenario: Surrogate pair at the cut
- **WHEN** the 500th and 501st UTF-16 units of the error text are one astral character's surrogate pair
- **THEN** the capped text ends with whole code points (no lone surrogate) followed by ` … [truncated]`

#### Scenario: Short error unchanged
- **WHEN** the error text is 500 code points or fewer
- **THEN** it is returned exactly, with no marker

### Requirement: REST remote error body is read with a byte bound
When a REST connector request (a fetch or a connection test) receives a non-2xx response, the connector SHALL read at
most a small fixed number of body bytes (4 KiB) and then stop reading and release the connection, rather than reading
the whole body before capping. For a fetch, the resulting error text SHALL equal what `HTTP <code>: <body>` capped at
500 code points would be for the full body, for every body the previous implementation returned capped text for; a
body that is larger than the previous whole-body read ceiling, or never ends, SHALL yield the capped text once the byte
bound is reached, instead of a generic request failure. A connection test builds its readable message from the same
bounded prefix. A 2xx response's handling and size ceiling SHALL be unchanged; a 2xx body over its body limit SHALL
fail with the curated body-limit message (naming the limit in force and how to raise it) on a fetch and on a
connection test. Any other 2xx body failure (a truncated entity, a timeout) SHALL keep `Request failed` on a fetch; on
a connection test it SHALL give the readable transport message of the `connection-test-endpoint` capability.

#### Scenario: Very large error body
- **WHEN** a REST endpoint answers HTTP 500 with a body far larger than 8 MiB
- **THEN** a fetch returns `HTTP 500: ` plus the head of the body capped at 500 code points with ` … [truncated]`,
  having held no more than the byte bound plus one received chunk of the body, and having stopped reading it

#### Scenario: Never-ending error body
- **WHEN** a REST endpoint answers HTTP 500 and streams body bytes slowly without ever completing
- **THEN** the connector returns its error once the byte bound is reached, without waiting for the request timeout

#### Scenario: Ordinary error body unchanged
- **WHEN** a REST endpoint answers non-2xx to a fetch with a body that is short, or long but under the old ceiling
- **THEN** the error text is identical to the text produced by capping `HTTP <code>: <full body>`

#### Scenario: Success path unchanged
- **WHEN** a REST endpoint answers 2xx with a body at or under its body limit
- **THEN** the fetch result is the parsed JSON, and a connection test's result is the same as before

#### Scenario: 2xx body over the limit
- **WHEN** a REST endpoint answers 2xx with a body over the body limit in force (8 MiB by default, or the source's
  `maxResponseBytes`), with a declared Content-Length or chunked
- **THEN** the fetch and the connection test fail with `The response body is larger than the <limit>-byte limit; raise
  the source's maxResponseBytes (at most 16777216) or narrow the response` (at the ceiling, the ceiling variant), not
  `Request failed`

#### Scenario: 2xx body that is not a size failure
- **WHEN** a REST endpoint answers 2xx and the connection closes before the declared Content-Length is received
- **THEN** the fetch fails with `Request failed` and the connection test fails with a readable transport message

### Requirement: The create envelope carries the column list once on the wire

The body of a `POST /api/sources` answer, and of a `PATCH /api/data-sources/:id` answer to a patch with `config`, SHALL
carry the source's column list at most once. When the body has `inferredSchema`, the list SHALL be in
`inferredSchema.fields` and `source.inferredSchema` SHALL be `[]`. When the body has no `inferredSchema`,
`source.inferredSchema` SHALL carry the list the source has. The body SHALL be streamed with a `Content-Length`, never
built whole in memory. Every other response that carries a source (the source list, a refresh, the proposal-apply
bodies, a patch without `config`) SHALL keep the list in the source's own `inferredSchema`.

#### Scenario: A create whose first read succeeds

- **WHEN** a source of any kind `POST /api/sources` reads on create (REST, SQL, BigQuery, Google Cloud Storage, Amazon S3)
  is created and its first read infers columns
- **THEN** `inferredSchema.fields` lists every column, `source.inferredSchema` is `[]`, and the body validates against
  `schemas/sources/create-source-response.schema.json`

#### Scenario: A create whose first read fails

- **WHEN** a source is created and its first read fails
- **THEN** the body has `fetchError`, no `inferredSchema`, and `source.inferredSchema` is `[]`

#### Scenario: An applied proposal keeps its lists

- **WHEN** a pipeline proposal with an inline REST source is applied
- **THEN** the created source in the answer's `sources[]` still carries its columns in `inferredSchema`

#### Scenario: The web client shows the columns

- **WHEN** the web client creates a source or edits its config and the answer has `inferredSchema`
- **THEN** the source its service returns carries those columns in `inferredSchema`

#### Scenario: helio-mcp still reports the columns

- **WHEN** a helio-mcp create tool or `update_data_source` receives such an answer
- **THEN** the tool result's `inferredSchema.fields` lists every column
