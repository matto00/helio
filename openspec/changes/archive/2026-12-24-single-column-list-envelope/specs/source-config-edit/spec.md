## MODIFIED Requirements

### Requirement: A data-shaping edit re-infers the schema

When a patch changes the value of `endpoint`, `method`, `queryParams`, `headers`, `body`, `bodyContentType`,
`rootSelector` or `parameters` (REST) or `query` (SQL), the server SHALL save the edit and then re-infer the source's
schema with the new config. On success the stored inferred schema SHALL be replaced. On a fetch failure the edit SHALL
stay saved, the previous inferred schema SHALL be kept, and the response SHALL carry `fetchError`. An edit that changes
only `pagination`, `rateLimit`, `rowCap`, `maxResponseBytes` or `tlsMode` SHALL NOT fetch from the source. A response to
a PATCH with `config` SHALL have the create response shape `{source, inferredSchema?, fetchError?, rowCapNotice?}`, whose
column list is in `inferredSchema.fields` with `source.inferredSchema` `[]` when `inferredSchema` is present, and in
`source.inferredSchema` when it is not; a
PATCH without `config` SHALL return the data source as before. For a source on a Google Sheets connector the edit SHALL
also count as data-shaping (re-infer, and name the changed request fields in the audit) whenever the derived request it
stores differs from the stored request, even when the patch's own values equal the stored ones.

#### Scenario: Endpoint change re-infers

- **WHEN** the owner changes a REST source's `endpoint` and the new endpoint returns rows with a new column
- **THEN** the response carries `inferredSchema` with that column and `source.inferredSchema` `[]`, and the listed
  source's schema includes it

#### Scenario: Failed fetch keeps the edit and the old schema

- **WHEN** the owner changes a REST source's `endpoint` to one that returns `500`
- **THEN** the response is `200` with `fetchError`, the new endpoint is stored, and the previous schema is kept

#### Scenario: Re-inference re-detects column types

- **WHEN** a REST source was created with the numeric column `amount` overridden to type `string`, and the owner changes
  the endpoint to one that still returns numeric `amount`
- **THEN** the re-inferred schema types `amount` as detected from the new data (numeric), not `string`

#### Scenario: Tuning-only edit does not fetch

- **WHEN** the owner patches only `rowCap`
- **THEN** no request is made to the source, the response has neither `inferredSchema` nor `fetchError`, and
  `source.inferredSchema` carries the source's current columns

#### Scenario: A TLS mode edit does not fetch

- **WHEN** the owner patches only a SQL source's `tlsMode`
- **THEN** no connection is made to the database and the response has neither `inferredSchema` nor `fetchError`

#### Scenario: Repairing a Sheets source whose request disagrees

- **WHEN** a Sheets source's stored endpoint disagrees with its stored `parameters`, and the owner patches
  `parameters` with the same stored value
- **THEN** the stored endpoint becomes the derived one, the schema is re-inferred, and the audit names `endpoint`
