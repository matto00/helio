## MODIFIED Requirements

### Requirement: Token from the owner's Google grant

Every request issued for a source on a Sheets Connector SHALL carry `Authorization: Bearer <token>`, where the token is
the Connector owner's Google Sheets access token from the HEL-492 grant, refreshed first when it expires within 60
seconds. No other credential store SHALL be read for it. A missing grant, a revoked grant and an unavailable token
service MUST each become a curated, token-free read error on every read surface (create `fetchError`, config-edit
`fetchError`, preview, refresh, infer, connection test, pipeline run), never a `500`. A read or connection test that Google
answers with `401` MUST end in the same message as a revoked grant.

#### Scenario: Missing grant on create

- **WHEN** a user with no Google Sheets grant creates a source on their Sheets connector
- **THEN** the answer is the create envelope with the source saved, `inferredSchema` null and `fetchError` saying
  Google Sheets is not connected

#### Scenario: Revoked grant

- **WHEN** the refresh answers `invalid_grant`
- **THEN** the grant is removed and the read fails with a message saying the source's owner can reconnect Google Sheets

#### Scenario: Access revoked while the stored token still looks valid

- **WHEN** the stored access token has not expired and Google answers the read with `401`
- **THEN** the read fails with the same reconnect message, with nothing of Google's reply in it

#### Scenario: Run reads with the owner's token

- **WHEN** a pipeline whose root is a Sheets source runs
- **THEN** the request carries the connector owner's access token and the run's rows come from the sheet

### Requirement: Token redaction

The Google access or refresh token MUST NOT appear in any API response (connector, source, create envelope, preview,
connection test, run record) or in any log line written while reading a Sheets source, including when Google answers
an error: for a Sheets Connector, the access token in an upstream error text is replaced by `[redacted]`. Error text of
every other connector is unchanged.

#### Scenario: Error body echoes the header

- **WHEN** the Sheets API answers `401` or `403` with a body that contains the request's bearer token
- **THEN** neither the response nor the logs contain the token

## ADDED Requirements

### Requirement: Fixed Sheets messages reach every read

Every fixed text a Sheets read can end with SHALL be held in one place and SHALL be shown as written, never replaced by a
generic failure, by a pipeline run (manual or scheduled, its stored run error included), a dry run and a step preview.
These texts are: not connected, revoked or expired, unavailable, turned off, not configured, the refusals of the
read-only pin, and a header row or row list of the wrong shape. Each MUST hold no part of Google's reply, no token, no
sheet or column name and no address. The not-connected and revoked texts MUST say that the source's owner can connect or
reconnect, and where. A direct read (preview, refresh, sample, infer, dry run, step preview) SHALL answer `503` with
`Retry-After` when Google Sheets is unavailable, and `422` for every other one of these texts. An error text that quotes
Google's reply or the sheet SHALL stay out of a run's error. The texts about a header row or row list of the wrong shape SHALL read and
answer the same for a plain REST source with `rowShape` `header_row`.

#### Scenario: A run on a revoked connection

- **WHEN** access was revoked and the pipeline runs, by hand or on its schedule
- **THEN** the run fails, and its answer and its stored error name the source and say the source's owner can reconnect
  Google Sheets in Add source, never "Pipeline execution failed"

#### Scenario: Dry run and step preview

- **WHEN** access was revoked and a user asks for a dry run or a step preview
- **THEN** each answers `422` with the reconnect message

#### Scenario: The run after the one that found the revocation

- **WHEN** a second run starts after the first one removed the revoked grant
- **THEN** it says Google Sheets is not connected and that the source's owner can connect it

#### Scenario: An editor of a shared pipeline

- **WHEN** an editor who does not own the source runs the pipeline over a revoked connection
- **THEN** they read the same message, which says nothing about the owner's Google account

#### Scenario: Google Sheets is unavailable

- **WHEN** Google's token service fails
- **THEN** a direct read answers `503` with `Retry-After` and "Google Sheets is unavailable right now; try again shortly",
  and a run stores that text

#### Scenario: A refusal that quotes Google stays hidden in a run

- **WHEN** Google answers a run's read with `403` and a body
- **THEN** the run's error is the generic failure and holds nothing of that body
