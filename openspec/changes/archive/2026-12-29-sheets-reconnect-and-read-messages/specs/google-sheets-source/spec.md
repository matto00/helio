## MODIFIED Requirements

### Requirement: Fixed Sheets messages reach every read

Every fixed text a Sheets read can end with SHALL be held in one place and SHALL be shown as written, never replaced by a
generic failure, by a pipeline run (manual or scheduled, its stored run error included), a dry run and a step preview.
These texts are: not connected, revoked or expired, no access to the sheet, sheet not found, tab or range that can't be
read, two header cells with the same name, unavailable, turned off, not configured, the refusals of the
read-only pin, and a header row or row list of the wrong shape. Each MUST hold no part of Google's reply, no token, no
sheet or column name and no address. The not-connected and revoked texts MUST say that the source's owner can connect or
reconnect on the source's page; the no-access, not-found and tab-or-range texts MUST say what
the source's owner can do, never telling the reader to do it.
Google's `403`, `404` and `400` to a read or connection test MUST end in the no-access, not-found and tab-or-range text, decided
from the status alone. The server log MUST hold, for each such refusal and for a repeated header, a line that tells the cases
apart and holds nothing a text may not hold. A direct read (preview, refresh, sample, infer, dry run, step preview) SHALL answer `503` with
`Retry-After` when Google Sheets is unavailable, and `422` for every other one of these texts. An error text that quotes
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

- **WHEN** Google's token service fails
- **THEN** a direct read answers `503` with `Retry-After` and "Google Sheets is unavailable right now; try again shortly",
  and a run stores that text

#### Scenario: No access, deleted, wrong tab or range

- **WHEN** Google answers a read with `403`, `404` or `400` and a body
- **THEN** a run, a dry run, a step preview, a preview and a refresh each show that case's own fixed text with `422`, and
  nothing of the body, the token, the spreadsheet id or the tab

#### Scenario: A refusal that quotes Google stays hidden in a run

- **WHEN** Google answers a run's read with `500` and a body
- **THEN** the run's error is the generic failure and holds nothing of that body

### Requirement: Token from the owner's Google grant

Every request issued for a source on a Sheets Connector SHALL carry `Authorization: Bearer <token>`, where the token is
the Connector owner's Google Sheets access token from the HEL-492 grant, refreshed first when it expires within 60
seconds. No other credential store SHALL be read for it. A missing grant, a revoked grant and an unavailable token
service MUST each become a curated, token-free read error on every read surface (create `fetchError`, config-edit
`fetchError`, preview, refresh, infer, connection test, pipeline run), never a `500`. A read or connection test that Google
answers with `401` MUST end in the same message as a revoked grant, after one request to the sheet. The grant SHALL then be
checked by refreshing it, when it still holds the refused token, so that a revoked grant soon no longer reads as connected.
The read SHALL NOT wait for that check, and its outcome MUST NOT change the read's answer. A server SHALL run at most one
such check per user at a time.

#### Scenario: Missing grant on create

- **WHEN** a user with no Google Sheets grant creates a source on their Sheets connector
- **THEN** the answer is the create envelope with the source saved, `inferredSchema` null and `fetchError` saying
  Google Sheets is not connected

#### Scenario: Revoked grant

- **WHEN** the refresh answers `invalid_grant`
- **THEN** the grant is removed and the read fails with a message saying the source's owner can reconnect Google Sheets

#### Scenario: Access revoked while the stored token still looks valid

- **WHEN** the stored access token has not expired, Google answers the read with `401`, and the refresh answers `invalid_grant`
- **THEN** the read fails with the same reconnect message, with nothing of Google's reply in it, and once Google has
  answered the refresh the grant status answers `connected: false`

#### Scenario: Many reads refused at the same moment

- **WHEN** several reads of one user's sheets are refused with `401` together and Google is slow to answer the check
- **THEN** each read is answered at once with the reconnect message, one refresh is sent, and other sources' reads are not
  held up

#### Scenario: A refused token that was already replaced

- **WHEN** Google answers `401` to a token that a reconnect has replaced in the meantime
- **THEN** the new grant is kept and not refreshed

#### Scenario: Run reads with the owner's token

- **WHEN** a pipeline whose root is a Sheets source runs
- **THEN** the request carries the connector owner's access token and the run's rows come from the sheet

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
