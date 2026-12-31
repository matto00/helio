## MODIFIED Requirements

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
