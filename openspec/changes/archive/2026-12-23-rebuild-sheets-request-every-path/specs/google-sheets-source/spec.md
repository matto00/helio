## MODIFIED Requirements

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
