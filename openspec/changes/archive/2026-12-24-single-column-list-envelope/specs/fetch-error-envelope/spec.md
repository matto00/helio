## ADDED Requirements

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
