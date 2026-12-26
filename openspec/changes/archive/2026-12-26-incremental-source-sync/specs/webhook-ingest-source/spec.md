## MODIFIED Requirements

### Requirement: A webhook source is created empty
`POST /api/sources` with `type: "webhook"`, a name, an optional `rootSelector` and an optional `syncMode` SHALL create a source with no rows, no
columns and no ingest token. `rootSelector`, when given, SHALL be 1 to 200 characters of non-empty dot-separated
segments holding no U+0000, no U+FFFF and no unpaired surrogate; anything else SHALL be `400` before anything is stored. Preview and pipeline runs of a source that has received
nothing SHALL read zero rows, not fail. `syncMode` SHALL be `replace` or `incremental` (anything else is `400`); a source without it is in
`replace` mode. After create, `syncMode` SHALL be the only editable part of the config.

#### Scenario: Create, then read before any delivery
- **WHEN** a caller with `webhookSource` on creates a webhook source and previews it
- **THEN** create answers `201` with no token in the body, and preview answers `200` with zero rows

#### Scenario: Push sources refuse pull operations
- **WHEN** infer, test-connection or refresh is requested for the `webhook` kind
- **THEN** the answer is `400` with a fixed message saying the source is updated by the next delivery, and no request
  leaves the server

### Requirement: A delivery replaces the rows whole or changes nothing
An accepted body SHALL be JSON. With a `rootSelector`, the value at that path is used, else the whole body. An array of
objects SHALL become one row per object; a single object SHALL become one row; an empty array SHALL leave the source with
zero rows and its columns unchanged, unless it is in `incremental` mode. Any other value SHALL be `422`. Nested objects SHALL be flattened to columns exactly
as a REST source's are. In `replace` mode the rows and the inferred schema SHALL be replaced in one transaction, under the source owner's
row-level security, only while the token used is still the source's token. The answer SHALL be
`200 {rowCount, receivedAt}` and SHALL be sent only after the write has committed. A failed or refused delivery SHALL leave the earlier rows
and schema as they were. In `replace` mode, of two deliveries at once, the last to commit SHALL hold, never a mix; a pipeline run that
reads during a delivery SHALL see one delivery whole. A delivery with other columns SHALL be accepted, and pipelines that
read the source SHALL then show the same schema-drift signal as for other sources.

A delivery answered `200` SHALL always be readable back by preview and by a pipeline run. Before anything is written, the
exact text to be stored SHALL be parsed with the settings its readers use and compared with the rows it came from; if it
does not parse, or differs, the answer is `422` with a fixed message and nothing is stored.

#### Scenario: A number stored longer than it was sent
- **WHEN** a delivery holds a number of at most 100 characters whose stored form is longer than 100
- **THEN** it answers `200`, and a preview and a run read it

#### Scenario: Replace
- **WHEN** a delivery of three rows is followed by a delivery of one row
- **THEN** preview and a pipeline run read exactly the one row and its columns

#### Scenario: Two deliveries at once
- **WHEN** two deliveries with different rows and columns are sent together
- **THEN** both answer `200`, and the stored rows and columns are those of exactly one of them

#### Scenario: Token replaced while the body is being sent
- **WHEN** the token is rotated or revoked after the request was admitted and before its write
- **THEN** the answer is `401` and the earlier rows are kept

#### Scenario: Row-level security holds
- **WHEN** the same writes run on a database role that does not bypass row-level security
- **THEN** the owner's delivery is stored, and another user's context can neither read nor change it

### Requirement: The source page shows how to send data
The source detail SHALL show the full delivery URL with a copy action, the token's state, controls to create, replace and
revoke it (replace and revoke ask for confirmation and say what stops working), and the last delivery's time and row count. A new token SHALL be shown once
with a copy action and a warning that it cannot be shown again, and SHALL NOT be kept after the section is left. The wording SHALL set
the source apart from the pipeline-run hook and SHALL say whether a delivery replaces the rows or adds to them, as the mode is. An example request SHALL use a placeholder, never the token.
While no token is active the section SHALL say that deliveries are being refused and how to create a token, and that a password reset
removes it.

#### Scenario: No active token
- **WHEN** the owner opens a webhook source whose token was revoked, or removed by a password reset, and which has earlier deliveries
- **THEN** the section says there is no active token and deliveries are refused, offers to create one, and still shows the last delivery

#### Scenario: First set-up
- **WHEN** the owner opens a new webhook source and creates a token
- **THEN** the token appears once with its copy action, and after leaving and returning only its state is shown

#### Scenario: The flag is off for the owner
- **WHEN** the owner opens a webhook source while `webhookSource` is off for them
- **THEN** the section says deliveries are turned off for the account and the stored rows are kept, does not call a token
  active, offers no create or replace, and still revokes an existing token


### Requirement: The ingest token is shown once and stored as a hash
The source's owner SHALL create or replace its ingest token with `POST /api/data-sources/:id/ingest-token`, which answers
`201 {token, createdAt}` with `Cache-Control: no-store`. The token SHALL carry at least 256 bits of randomness and a
prefix distinct from every other Helio credential. Only its SHA-256 SHALL be stored. A source SHALL have at most one
token: creating one SHALL stop the previous one from working at once. `DELETE` on the same path SHALL revoke it (`204`,
also when there is none). `GET` SHALL answer `{active, createdAt?, lastUsedAt?, lastDelivery?: {receivedAt, rowCount}, stored: {rowCount, byteCount, droppedRows, lastDroppedAt?}}`.
No other response, error, audit row or log line at any level SHALL contain the token or part of it, and no
response, error, audit row or log line at INFO or above SHALL contain its hash. Creating and revoking SHALL
require a session (a personal access token gets `403`); a creation whose session has ended before the write SHALL be
`401` and leave no working token. A source that is not the caller's, or is not a webhook source, SHALL be `404`. Creating
and revoking SHALL each be audited.

#### Scenario: Rotation
- **WHEN** the owner creates a token, posts with it, creates another, and posts with both
- **THEN** the first post succeeds, the old token then gets `401`, and the new token succeeds

#### Scenario: Redaction everywhere else
- **WHEN** the source is read through list, create, rename, status, preview and audit responses
- **THEN** none contains the token or its hash

#### Scenario: Another user
- **WHEN** a different signed-in user calls any of the three operations for the source
- **THEN** the answer is `404` and the token still works

