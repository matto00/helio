# bigquery-connector Specification

## Purpose
Lets a user read a Google BigQuery query result or table into helio as a live source, authenticated with a
service-account key that helio stores encrypted and never returns, with reads that are read-only and billing-capped.

## Requirements

### Requirement: Create a BigQuery source
`POST /api/sources` with `type: "bigquery"` SHALL accept a config with `projectId` (required), exactly one of
`query` (query mode) or `dataset` + `table` (table mode), optional `location`, optional `rowCap` (1..25000), and a
write-only `serviceAccountKey` (the service-account JSON key file content, required on create). The key SHALL be
validated before anything is stored: it SHALL parse as JSON with `type` equal to `service_account`, a non-empty
`client_email`, a `private_key` that parses as a PKCS#8 RSA key, a `token_uri` that is absent or exactly
`https://oauth2.googleapis.com/token`, and a `universe_domain` that is absent or `googleapis.com`. On success the source and its encrypted key SHALL be stored together,
and the response SHALL be `201` with the source and the create fetch-error envelope (`fetchError` set when the first
read failed, absent when it succeeded). `DataSourceKind.parseKind("bigquery")` SHALL round-trip.

#### Scenario: Valid query-mode create reads rows and a typed schema
- **WHEN** a user creates a `bigquery` source with a valid key and `query: "SELECT name, n FROM ds.t"`, and BigQuery
  answers with a schema `name STRING NULLABLE, n INT64 REQUIRED` and two rows
- **THEN** the response is `201` with no `fetchError`, the source's schema has `name` as `string` nullable and `n` as
  `integer` not nullable, and a preview returns the two rows

#### Scenario: Both or neither read modes are rejected
- **WHEN** a create sends both `query` and `table`, or neither
- **THEN** the response is `400` naming the rule, and nothing is stored

#### Scenario: A malformed key is rejected without echoing it
- **WHEN** a create sends a `serviceAccountKey` that is not a service-account JSON key
- **THEN** the response is `400` whose body does not contain any part of the submitted key, and nothing is stored

#### Scenario: A key naming a foreign token endpoint is rejected with no outbound request
- **WHEN** a create sends an otherwise valid key whose `token_uri` is `http://169.254.169.254/token`
- **THEN** the response is `400`, nothing is stored, and no request reaches that host or any token endpoint

#### Scenario: A sample over a BigQuery source returns its rows
- **WHEN** `GET /api/data-sources/:id/sample` is called for a `bigquery` source and BigQuery answers with rows
- **THEN** the sample returns those rows, not an "Unsupported source type" error

### Requirement: The service-account key is never returned
No API response, MCP tool result, error message or log line SHALL contain the service-account key or its
`private_key`. The source's config in every response SHALL carry `clientEmail` and `hasServiceAccountKey: true`
instead of the key. Deleting the source SHALL delete its stored key in the same transaction.

#### Scenario: Responses carry no key material
- **WHEN** a `bigquery` source is created, listed, fetched by id, previewed and refreshed
- **THEN** none of those response bodies contain the key's `private_key` value or the string `PRIVATE KEY`

#### Scenario: Deleting the source deletes its key
- **WHEN** a user deletes a `bigquery` source
- **THEN** its encrypted key row no longer exists afterwards

### Requirement: Reads are read-only
A query SHALL be refused before any request to BigQuery when the read-only SQL guard rejects it (DDL, DML, scripting,
multiple statements). Every query SHALL then be dry-run, and SHALL be refused unless the dry run reports the statement
type `SELECT`. The access token SHALL be requested with only the read-only scope
`https://www.googleapis.com/auth/cloud-platform.read-only`, from Google's fixed token endpoint
`https://oauth2.googleapis.com/token`, whatever token URL the key names.

#### Scenario: DML is refused before execution
- **WHEN** a create or read uses `query: "DELETE FROM ds.t WHERE true"`
- **THEN** it fails with a read-only message and no request reaches the BigQuery API

#### Scenario: A non-SELECT dry run is refused
- **WHEN** the guard passes a query but the dry run reports a statement type other than `SELECT`, or none
- **THEN** the read fails with a read-only message and the query is not run

#### Scenario: Only the read-only scope is requested
- **WHEN** the connector builds its credentials for a token request
- **THEN** the requested scope set is exactly `https://www.googleapis.com/auth/cloud-platform.read-only` and the
  token endpoint is `https://oauth2.googleapis.com/token`

#### Scenario: A query that masks code from the SQL guard is still refused
- **WHEN** a query passes the read-only SQL guard but the dry run reports a statement type other than `SELECT`
- **THEN** the read is refused and no real query is sent

### Requirement: Query billing is capped at 1 GiB
Every query-mode read SHALL be dry-run first and refused when the dry run's bytes-processed estimate exceeds 1 GiB
(1073741824 bytes), with an error stating the estimate and the 1 GiB limit. The real query SHALL set
`maximumBytesBilled` to `1073741824`. Table-mode reads SHALL use the table-data read API, which bills no query bytes.
The cap SHALL NOT be configurable per source.

#### Scenario: An over-cap query is refused with its estimate
- **WHEN** the dry run reports 5 GiB processed
- **THEN** the read fails with an error naming about 5 GiB and the 1 GiB limit, and no real query is sent

#### Scenario: The real query carries the billing cap
- **WHEN** a query within the cap runs
- **THEN** the request BigQuery receives has `maximumBytesBilled: "1073741824"`, `useLegacySql: false`

### Requirement: Rows are capped, paged and truncation is reported
A read SHALL return at most the source's row cap (the same default and limits as a `sql` source), fetching pages by
`pageToken` until the cap plus one row is seen or no token remains, and SHALL report `truncated` when more rows exist,
in the same places a truncated `sql` read is reported (pipeline run `truncatedReads`, source sample `truncated`). A
query SHALL be given 30 seconds in total; a query still running then SHALL fail with a timeout message.

#### Scenario: A result over the cap is truncated and reported
- **WHEN** the row cap is 100 and BigQuery has 250 rows across three pages
- **THEN** the read returns 100 rows and reports truncated

#### Scenario: A slow query times out
- **WHEN** BigQuery reports the job incomplete for longer than 30 seconds
- **THEN** the read fails with a timeout message, not a 500

### Requirement: BigQuery types map to helio types
Result values SHALL map by BigQuery column type: `INT64`/`INTEGER` to `integer`; `FLOAT64`/`FLOAT`/`NUMERIC`/
`BIGNUMERIC` to `float`; `BOOL`/`BOOLEAN` to `boolean`; `TIMESTAMP` to `timestamp` (an ISO-8601 UTC string);
`DATE`, `DATETIME`, `TIME`, `STRING`, `BYTES` (base64), `GEOGRAPHY`, `JSON`, `RECORD`/`STRUCT` and `REPEATED`
columns to `string` (records and arrays as JSON text). A column is nullable when its mode is `NULLABLE`; a null
value SHALL be JSON `null`.

#### Scenario: Every scalar type maps as specified
- **WHEN** a result holds one column of each listed type, including a null in a `NULLABLE` column
- **THEN** the inferred schema and row values match the mapping above

### Requirement: Failures are envelopes, not server errors
An authentication failure (token exchange refused), a BigQuery API error, a guard or cap refusal, or a timeout SHALL
produce the fetch-error envelope on create and a read error on refresh, preview and pipeline runs, never a `500`.
Error text SHALL NOT include the key or an access token.

#### Scenario: Auth failure on create yields the envelope
- **WHEN** the token endpoint answers `400 invalid_grant` during a create
- **THEN** the response is `201` with a `fetchError` describing an authentication failure and no key material

### Requirement: A BigQuery source runs in a pipeline
A pipeline whose root is a `bigquery` source SHALL read it on run through the same rows-pool claim and row-cap path
as `sql` and `rest_api` roots, and the run's result SHALL contain the rows.

#### Scenario: Pipeline run over a BigQuery root returns rows
- **WHEN** a pipeline with a `bigquery` root is run and BigQuery answers with three rows
- **THEN** the run succeeds with those three rows

### Requirement: Create from the UI and from MCP
The Add source picker's "Google BigQuery" tile SHALL show a form with project id, a query/table mode choice, the
matching fields, an optional location, and the key (pasted or chosen as a `.json` file); saving SHALL create the
source. The MCP server SHALL expose `create_bigquery_data_source` with the same fields, returning the created source
and any `fetchError`, never the key.

#### Scenario: Form creates a source
- **WHEN** a user fills the BigQuery form in query mode, chooses a key file and saves
- **THEN** one `POST /api/sources` with `type: "bigquery"` is sent and the new source appears in the list

#### Scenario: MCP tool creates a source
- **WHEN** an agent calls `create_bigquery_data_source` with a project, a query and a key
- **THEN** the tool returns the created source with `hasServiceAccountKey: true` and no key text
