# google-sheets-source Specification

## Purpose
Read a range of a Google Sheets spreadsheet as a data source, authenticated by the owner's read-only Google grant, on the
same REST transport and run path every REST source uses.

## Requirements

### Requirement: Google Sheets connector shape

A `rest_api` Connector SHALL accept `config.authType: "oauth2"` with `config.oauthProvider: "google_sheets"` on
`POST /api/connectors` and `PATCH /api/connectors/:id`. Such a Connector MUST take no credential, MUST have the Sheets
API base URL (`https://sheets.googleapis.com/v4`) as its `baseUrl`, and is never pending. `oauth2` with any other or no
`oauthProvider`, a credential sent with it, or another base URL MUST be refused with `400` and nothing written. The
stored `oauthProvider` MUST survive every later read and update of the Connector. An update is checked on the merged
result (a `PATCH` that changes only `baseUrl` is checked too), a credential rotation on a Sheets Connector is refused
with `400`, the pending-connector create route MUST refuse `oauth2`, and `oauth2` on a Connector of any kind other than
`rest_api` MUST be a `400`.

#### Scenario: Create a Sheets connector

- **WHEN** the owner posts a `rest_api` connector with `authType: "oauth2"`, `oauthProvider: "google_sheets"`, the
  Sheets base URL and no credential
- **THEN** the connector is created, is not pending, and `GET /api/connectors` returns its `oauthProvider`

#### Scenario: Refused shapes

- **WHEN** the request has `authType: "oauth2"` with no `oauthProvider`, another provider, a credential, or a base URL
  other than the Sheets API
- **THEN** the answer is `400` naming the problem and no connector or credential row exists

#### Scenario: Provider survives an update

- **WHEN** the owner renames a Sheets connector through `PATCH /api/connectors/:id`
- **THEN** a later read still returns `authType: "oauth2"` and `oauthProvider: "google_sheets"`

### Requirement: Token from the owner's Google grant

Every request issued for a source on a Sheets Connector SHALL carry `Authorization: Bearer <token>`, where the token is
the Connector owner's Google Sheets access token from the HEL-492 grant, refreshed first when it expires within 60
seconds. No other credential store SHALL be read for it. A missing grant, a revoked grant and an unavailable token
service MUST each become a curated, token-free read error on every read surface (create `fetchError`, config-edit
`fetchError`, preview, refresh, infer, connection test, pipeline run), never a `500`. A read or connection test that Google
answers with `401` MUST end in the same message as a revoked grant, after one request to the sheet. The grant SHALL then be
checked by refreshing it, when it still holds the refused token and was neither stored, refreshed nor checked in the last
10 minutes, so that a revoked grant later no longer reads as connected.
The read SHALL NOT wait for that check, and its outcome MUST NOT change the read's answer. Refused reads MUST NOT start more
than one such check per user in 10 minutes, whatever the outcome of the check and however many backend instances run.

#### Scenario: Missing grant on create

- **WHEN** a user with no Google Sheets grant creates a source on their Sheets connector
- **THEN** the answer is the create envelope with the source saved, `inferredSchema` null and `fetchError` saying
  Google Sheets is not connected

#### Scenario: Revoked grant

- **WHEN** the refresh answers `invalid_grant`
- **THEN** the grant is removed and the read fails with a message saying the source's owner can reconnect Google Sheets

#### Scenario: Access revoked while the stored token still looks valid

- **WHEN** the stored access token is more than 10 minutes old and has not expired, Google answers the read with `401`, and
  the refresh answers `invalid_grant`
- **THEN** the read fails with the same reconnect message, with nothing of Google's reply in it, and once Google has
  answered the refresh the grant status answers `connected: false`

#### Scenario: Many reads refused at the same moment

- **WHEN** several reads of one user's sheets are refused with `401` together and Google is slow to answer the check
- **THEN** each read is answered at once with the reconnect message, one refresh is sent, and other sources' reads are not
  held up

#### Scenario: Google keeps refusing refreshed tokens

- **WHEN** Google refuses read after read with `401`, also with the token a check has just refreshed or after a check that
  failed
- **THEN** one refresh is sent in 10 minutes, each read ends in the reconnect message, and a read refused after those 10
  minutes starts the next check

#### Scenario: Two backend instances

- **WHEN** two instances see Google refuse the same stored token
- **THEN** one refresh is sent

#### Scenario: A refused token that was already replaced

- **WHEN** Google answers `401` to a token that a reconnect has replaced in the meantime
- **THEN** the new grant is kept and not refreshed

#### Scenario: Run reads with the owner's token

- **WHEN** a pipeline whose root is a Sheets source runs
- **THEN** the request carries the connector owner's access token and the run's rows come from the sheet

### Requirement: Sheets source creation from a range

`POST /api/sources` for a `rest_api` source whose Connector is a Sheets Connector SHALL take
`config.parameters` `spreadsheetId`, `tab` and `range`, all non-empty, `spreadsheetId` only letters, digits, `-` and `_`.
The server MUST derive the request from them: path `/spreadsheets/{spreadsheetId}/values/{A1}` with the A1 range
`'<tab>'!<range>` (a quote in the tab doubled), each path segment percent-encoded, query `majorDimension=ROWS`,
`valueRenderOption=UNFORMATTED_VALUE` and `dateTimeRenderOption=FORMATTED_STRING`, `GET`, no body, `rootSelector`
`values`, row shape `header_row`, no pagination, no rate limit. Client values for those derived fields are replaced on
create. A missing or invalid parameter MUST be a `400` naming it. The same derivation, by the same function, SHALL run on
every other path that writes a Sheets source's config or reads with a client-supplied Sheets config: an inline pipeline
root's create and dry run, an agent proposal's analysis and apply, `POST /api/sources/infer` and `POST /api/sources/test`,
and a config edit through `PATCH /api/data-sources/:id`. On a config edit of a Sheets source, a patch naming `parameters`
or a derived field SHALL be derived from the merged parameters and stored; a derived field named with a value other than
the derived one MUST be a `400` naming the field, and a missing or invalid merged parameter a `400` naming it, with nothing
written. A config edit naming neither (only `rowCap`, `maxResponseBytes` or `headers`) SHALL keep the stored request
unchanged. A stored source whose request disagrees with its parameters SHALL be repaired by its next edit that names
`parameters`; otherwise it keeps its stored request. `headers` are not derived.

#### Scenario: Create reads the range and stores the inferred schema

- **WHEN** the owner (with a grant) creates a source with `spreadsheetId`, `tab: "Q1 Sales"` and `range: "A1:C10"`
- **THEN** the request path is `/v4/spreadsheets/<id>/values/'Q1%20Sales'!A1:C10`, the envelope's `inferredSchema`
  fields are the header row's names with inferred types, and the source's stored `inferred_schema` holds the same fields

#### Scenario: Empty range

- **WHEN** Google answers a range with no cells, a body with no `values` key
- **THEN** the source is created with zero rows and an empty schema, and no read error

#### Scenario: Bad parameters

- **WHEN** `spreadsheetId` holds a `/` or `tab` is empty
- **THEN** the answer is `400` naming the parameter and no source is saved

#### Scenario: A config edit of the range rebuilds the request

- **WHEN** the owner patches a Sheets source's `parameters` with `range: "A1:D20"`
- **THEN** the stored endpoint is `/spreadsheets/<id>/values/'<tab>'!A1:D20`, the next read requests that range, and the
  schema is re-inferred from it

#### Scenario: A config edit cannot aim the source elsewhere

- **WHEN** the owner patches a Sheets source's `endpoint` to another path (or its `method`, `queryParams` or `rootSelector`
  to a value other than the derived one)
- **THEN** the answer is `400` naming the field and the stored config is unchanged

#### Scenario: A tuning-only edit leaves the request unchanged

- **WHEN** the owner patches only `rowCap` on a Sheets source
- **THEN** the stored endpoint, method, query, root selector and row shape are byte-identical to before and nothing is
  fetched

#### Scenario: A preview reads what the source would store

- **WHEN** a client infers a schema, tests a connection, or analyzes a pipeline proposal with an inline Sheets root, sending
  an `endpoint` that disagrees with its `parameters`
- **THEN** the request issued is the one the parameters derive; a missing or invalid parameter is a `400` naming it

### Requirement: Header-row row shape

A REST source config SHALL accept an optional `rowShape` of `"header_row"`; any other value MUST be a `400`. With
`header_row`, the value at the root selector MUST be an array of arrays: the first array names the columns and
each later array becomes one row object keyed by those names. A header cell that is a string is used trimmed; a number
or boolean is used as its plain text (`2024` → `"2024"`, `true` → `"true"`); `null`, an object or an array is invalid;
every name MUST be non-empty and unique. In a row, a missing trailing cell becomes `null`, a cell that is exactly the
empty string `""` (Google's blank cell inside a row) becomes `null`, and a cell past the last column is ignored; every
other cell, a whitespace-only string included, keeps its JSON value. A column whose only blanks are such cells is
therefore inferred nullable with the type of its non-blank cells. An empty array, a header row with no cells, or
a root selector whose last segment is absent from an object (Google omits `values` for an empty range), yields zero
rows. A body of another shape or an invalid header row MUST be a curated read error naming the problem. Column count,
name length and total cells are bounded, and only the rows the row cap allows are built (see `source-read-limits`); an
error about the header MUST name a column by its position, never by its name. `rowShape`
together with `pagination` MUST be a `400` (each page would start with a header). A source without `rowShape` MUST
read exactly as before, a `""` value included.

#### Scenario: Short rows

- **WHEN** the values are `[["name","qty"],["a",1],["b"]]`
- **THEN** the rows are `{"name":"a","qty":1}` and `{"name":"b","qty":null}`

#### Scenario: Blank cell inside a row

- **WHEN** the values are `[["name","qty","note"],["a","",1],["b",2,"x"]]`
- **THEN** the rows are `{"name":"a","qty":null,"note":1}` and `{"name":"b","qty":2,"note":"x"}`, and the inferred
  `qty` field is an integer and nullable

#### Scenario: Mixed-type column matches the REST path

- **WHEN** a header-row column holds `1`, `"two"` and `3`
- **THEN** its inferred type and nullability equal those inferred for the same values read as row objects by a REST
  source without `rowShape`

#### Scenario: Numeric header cells

- **WHEN** the values are `[[2023,2024],[1,2]]`
- **THEN** the row is `{"2023":1,"2024":2}`

#### Scenario: Row shape survives an unrelated edit

- **WHEN** the owner changes only `rowCap` on a source with `rowShape: "header_row"`
- **THEN** the stored config still has `rowShape: "header_row"` and reads still return row objects

#### Scenario: Duplicate header

- **WHEN** the header row is `["id","qty","id"]`
- **THEN** the read fails with a message saying header cells 1 and 3 have the same name, without the name

### Requirement: Read-only and pinned

A request for a source on a Sheets Connector MUST be a `GET` with no body, to the Sheets API base URL over HTTPS,
whatever the stored source config says; anything else MUST fail before any token is read or any request is sent. A
stored `oauth2` Connector without the `google_sheets` provider MUST fail every read with a curated error, with no
token read and no request sent. The
Google grant SHALL only ever hold the `spreadsheets.readonly` scope, and no code path SHALL issue a write to the Sheets
API.

#### Scenario: Edited method is refused

- **WHEN** a Sheets source's stored config has `method: "POST"` or a body
- **THEN** every read fails with a curated message and no request reaches the network

### Requirement: Token redaction

The Google access or refresh token MUST NOT appear in any API response (connector, source, create envelope, preview,
connection test, run record) or in any log line written while reading a Sheets source, including when Google answers
an error: for a Sheets Connector, the access token in an upstream error text is replaced by `[redacted]`. Error text of
every other connector is unchanged.

#### Scenario: Error body echoes the header

- **WHEN** the Sheets API answers `401` or `403` with a body that contains the request's bearer token
- **THEN** neither the response nor the logs contain the token

### Requirement: Sheets source refresh

Refreshing a Sheets source SHALL re-read its stored tab and range in full and replace the source's stored
`inferred_schema` in place: the source stays one row, with no second source or schema record. A refresh whose read
fails MUST answer a curated error and MUST leave the stored `inferred_schema` exactly as it was. A refresh of a range
Google now answers with no `values` MUST store an empty schema and answer no error. An omitted or blank `tab` stays a
`400` naming `tab` on create; no tab is ever defaulted.

#### Scenario: Refresh replaces the schema

- **WHEN** a Sheets source was created from a sheet whose columns were `name, qty` and the sheet now has `name, qty, region`
- **THEN** refresh answers the source with the three fields, the stored `inferred_schema` holds them, and the owner
  still has exactly one source

#### Scenario: Failed refresh keeps the prior schema

- **WHEN** Google answers the refresh read with an error
- **THEN** refresh answers a curated error and the stored `inferred_schema` is unchanged

#### Scenario: Refresh of an emptied range

- **WHEN** Google answers the refresh read with no `values` key
- **THEN** refresh answers no error and the stored `inferred_schema` is empty

#### Scenario: Omitted tab

- **WHEN** a Sheets source is created with no `tab` or a blank one
- **THEN** the answer is `400` naming `tab` and no source is saved

### Requirement: Fixed Sheets messages reach every read

Every fixed text a Sheets read can end with SHALL be held in one place and SHALL be shown as written, never replaced by a
generic failure, by a pipeline run (manual or scheduled, its stored run error included), a dry run and a step preview.
These texts are: not connected, revoked or expired, no access to the sheet, sheet not found, tab or range that can't be
read, two header cells with the same name, too many requests, unavailable, turned off, not configured, the refusals of the
read-only pin, and a header row or row list of the wrong shape. Each MUST hold no part of Google's reply, no token, no
sheet or column name and no address. The not-connected and revoked texts MUST say that the source's owner can connect or
reconnect on the source's page; the no-access, not-found and tab-or-range texts MUST say what
the source's owner can do, never telling the reader to do it; the too-many-requests and unavailable texts MUST say to try
again later.
Google's `403`, `404` and `400` to a read or connection test MUST end in the no-access, not-found and tab-or-range text, its
`429` in the too-many-requests text and any `5xx` in the unavailable text, decided
from the status alone. The server log MUST hold, for each such refusal and for a repeated header, a line that tells the cases
apart and holds nothing a text may not hold. A direct read (preview, refresh, sample, infer, dry run, step preview) SHALL answer `503` with
`Retry-After` for the too-many-requests and unavailable texts, and `422` for every other one of these texts. An error text that quotes
Google's reply or the sheet SHALL stay out of a run's error. The texts about a header row or row list SHALL read and
answer the same for a plain REST source with `rowShape` `header_row`.

#### Scenario: A run on a revoked connection

- **WHEN** access was revoked and the pipeline runs, by hand or on its schedule
- **THEN** the run fails, and its answer and its stored error name the source and say the source's owner can reconnect
  Google Sheets on the source's page, never "Pipeline execution failed"

#### Scenario: Dry run and step preview

- **WHEN** access was revoked and a user asks for a dry run or a step preview
- **THEN** each answers `422` with the reconnect message

#### Scenario: The run after the one that found the revocation

- **WHEN** a second run starts after the first one removed the revoked grant
- **THEN** it says Google Sheets is not connected and that the source's owner can connect it

#### Scenario: An editor of a shared pipeline

- **WHEN** an editor who does not own the source runs the pipeline over a revoked connection or a sheet Google refuses
- **THEN** they read the same message as the owner, which names no Google account and puts every step to the source's owner

#### Scenario: Google Sheets is unavailable

- **WHEN** Google's token service fails, or Google answers a read with a `5xx` and a body
- **THEN** a direct read answers `503` with `Retry-After` and "Google Sheets is unavailable right now; try again shortly",
  and a run stores that text and nothing of the body

#### Scenario: Google limits the requests

- **WHEN** Google answers a read with `429` and a body
- **THEN** a direct read answers `503` with `Retry-After` and "Google Sheets is getting too many requests right now; try again
  in a few minutes", and a run stores that text and nothing of the body
- **AND** a run, dry run, sample or step preview shows it once the retries of its rate-limit settings are used up, or at once when
  Google asks for a longer wait than they allow

#### Scenario: No access, deleted, wrong tab or range

- **WHEN** Google answers a read with `403`, `404` or `400` and a body
- **THEN** a run, a dry run, a step preview, a preview and a refresh each show that case's own fixed text with `422`, and
  nothing of the body, the token, the spreadsheet id or the tab

#### Scenario: A refusal that quotes Google stays hidden in a run

- **WHEN** Google answers a run's read with a status that has no fixed text, and a body
- **THEN** the run's error is the generic failure and holds nothing of that body
