## Context

See `ticket.md` and `proposal.md`. Read on 0ad269da6:

- A run keeps an error text only when `SourceReadLimits.isLimitError` knows it (`EngineSourceLoadOps`), else it says "Pipeline execution failed". The same check
  picks the status of a direct request (`SourceReadRefusal`): known is `422`, or `503` with `Retry-After: 10` when `isBusyError` says so; unknown is `502`.
- A run's error is stored in `pipeline_runs.error_log` and shown in the run's own answer, its SSE event, run history and Home (first 500 characters). Everyone who may see the
  pipeline sees it, viewers included. There is no separate failure notice for a scheduled run.
- After Google answers `invalid_grant` the grant row is removed. So the first read says "revoked" and every later one says "not connected". Both texts matter.
- If the user revokes access at Google while the stored access token has not expired, no refresh happens: Google answers `401` to the read, and today's text is
  `HTTP 401: <Google's reply>`, which a run also hides.

## Goals / Non-Goals

**Goals:** every fixed Sheets text reaches runs, dry runs and step previews; one list that cannot drift; a chosen status for each.

**Non-Goals:** the reconnect button on the source's page and Disconnect with the flag off (HEL-2293); fixed texts for Google's other refusals (`400`, `403`, `404`, `429`, `5xx`)
and for a duplicate column name, which quote upstream or sheet content and stay unregistered; any flag change.

## Decisions

### D1. One object with every text

`domain/connectors/GoogleSheetsMessages.scala`, in the shape of `TwitchMessages`. Every producer uses its constants; no Sheets text stays as a literal elsewhere.
`isMessage` matches whole texts only: a set of exact texts, and full-match patterns for the two texts with a number. No prefix or `contains` match, so an upstream text that
starts like one of ours is not taken for one (upstream texts start with `HTTP <code>:` anyway).

| Constant | Text | Produced by | What the user can do | Status |
| --- | --- | --- | --- | --- |
| `Reconnect` | Google Sheets access was revoked or expired. The source's owner can reconnect Google Sheets in Add source, under Google Sheets | token source, and D3 | reconnect | 422 |
| `NotConnected` | Google Sheets is not connected. The source's owner can connect Google Sheets in Add source, under Google Sheets | token source | connect | 422 |
| `Unavailable` | Google Sheets is unavailable right now; try again shortly | token source (Google, database or key store failed), flag lookup failed, resolver | try again | 503 |
| `Off` | unchanged, `FeatureFlags.GoogleSheetsOffMessage` | gated token source | nothing | 422 (as now) |
| `ProviderNotSupported` | This connector's OAuth provider is not supported | guard, token source | use another connector | 422 |
| `NotConfigured` | Google Sheets reads are not configured on this server | resolver | nothing; ask the operator | 422 |
| `WrongAddress` | A Google Sheets connector may only read from the Google Sheets API | guard | fix the connector | 422 |
| `OnlyGet` | Google Sheets sources are read-only: only GET requests are allowed | guard | edit the source | 422 |
| `NoBody` | Google Sheets sources are read-only: a request body is not allowed | guard | edit the source | 422 |
| `NoPagination` | Google Sheets sources do not support pagination | guard | edit the source | 422 |
| `HeaderNotNames` | The sheet's first row is not a list of column names | `RestRowShape` | fix the range | 422 |
| `ValuesNotRows` | The sheet's values are not a list of rows | `RestRowShape` | fix the source | 422 |
| `rowNotCells(n)` | The sheet's row n is not a list of cells | `RestRowShape` | fix the source | 422 |
| `headerCellNotText(n)` | The header cell n is not text, a number or a boolean | `RestRowShape` | fix that cell | 422 |
| `headerCellEmpty(n)` | The header cell n is empty | `RestRowShape` | fill that cell | 422 |

None can carry Google's reply, a token, a sheet name or an address; `n` is a position. The header-row limits (`SourceReadLimits`) are registered already.
`RestRowShape` also serves a plain REST source with `rowShape: header_row`; those sources get the same improvement, and the same move from `502` to `422`. The PR says so.

Left unregistered on purpose, each with a test that it is: `The header row has a duplicate column '<name>'` (quotes the sheet), `HTTP <code>: ...` (Google's reply), and
`GoogleSheetsConnectorRules` / `GoogleSheetsSourceConfig` texts, which are `400`s of a write and never end a read.

### D2. Why these statuses

- `422` for what a person has to change: connection, connector, source or sheet. It matches Twitch, OAuth client credentials and the "turned off" text.
  `NotConfigured` is `422` too: it is not an upstream failure and a retry cannot clear it, so neither `502` nor a `Retry-After` would be true. `Main` always wires a
  token source, so production does not reach it.
- `503` with `Retry-After: 10` for `Unavailable` only: it is passing, as Twitch's and the token URL's "unavailable" are. Its `isUpstream` is called by `isBusyError`.
- Clients checked: no frontend code picks a Sheets action by status, code or text. The Reconnect button after a create is shown for any `fetchError`, and the create stays `201`.
  The assistant's proposal apply reads `503` as "no answer", as it already does for every busy refusal. helio-mcp shows `<status>: <message>`, never parses the text, and
  retries `429` only.
- Log level: a registered refusal is one `WARN` line with no stack; an unregistered one is `ERROR` with a stack. Expected user states should be `WARN`.

### D3. `401` from Google is the reconnect text

Two edits. `RestRequestComposer.composeRequest` attaches the sign-in mark to an `oauth2` request too; today only the client-credentials branch attaches it, so `RestSignIn.mark`
has nothing to set on a Sheets request. Then in `RestSignInRepeat`, the one place every read and connection test passes, a `Left` of an `oauth2` Connector whose credential is marked refused
(status `401`) becomes `Reconnect`. The mark is used, not the error text. The read stays ONE request: no repeat and no token drop, because `issued` is `None` for `oauth2`; a test counts the requests. Google answers `401` only for a bad, expired or revoked token, and Helio sends one only when its clock says
it is valid, so "revoked or expired" is true. `403` (no access to that sheet) and `404` are untouched.

Rejected: refreshing the token and repeating the read. It would remove the dead grant at once, but it adds a second token path with its own locking. Until the stored token expires (at most an hour)
the grant status still answers `connected`; the owner can use Disconnect, then Connect in Add source. HEL-2293 is told this.

### D4. The two connect texts name who and where

"Connect your Google account again" is wrong advice to an editor of a shared pipeline: the read uses the owner's account. The new texts follow HEL-2283's Twitch texts. The place is
Add source, because that is where the button is today; it is one private constant, so HEL-2293 changes one line. They say nothing of the owner's account except that Sheets needs
reconnecting.

### D5. `SourceReadLimits` changes in two short places

`isLimitError`: `FeatureFlags.GoogleSheetsOffMessage` is replaced by `GoogleSheetsMessages.isMessage(e)`. `isBusyError`: `|| GoogleSheetsMessages.isUpstream(e)`. Plus the import. The file must
stay under 400 lines (398 now).

### D6. Tests

Backend only, no browser test: nothing here needs a browser.

- `GoogleSheetsMessagesSpec` (pure): the exact texts and statuses. The drift guard reads every `String` constant and every text builder of the object by reflection and fails when `isMessage` does not know
  one, so a text added and not registered is red. A private constant that is not a whole message (the place, D4) is skipped by its exact name, never by being private. A second check covers a text added
  outside the object: it reads `GoogleSheetsConnectorTokenSource.scala`, `GoogleSheetsTokenWiring.scala`, `GoogleSheetsRequestGuard.scala`, `RestConnectorResolver.scala` and `RestRowShape.scala`, removes
  comments, and fails on every string literal with two or more spaces in it (a sentence), plain or interpolated, inside a `Left` or not, that is not in a list of exact exempted texts: the resolver's
  generic Connector and client-credentials texts, the duplicate-column text and the log lines. An exemption no longer found in the files is red too, so the list cannot go stale.
  Unregistered texts stay unregistered (D1), also with one of our texts inside them.
- One route-level spec through the real `ApiRoutes` with the existing fakes: for each cause (revoked at refresh, second read after it, `401` with a fresh-looking token, never connected, Google's token endpoint
  down, an empty header cell) check preview, refresh, dry run, step preview, run and the stored `error_log` for text and status, `Retry-After` on `503`, and that no token, sheet
  name, address or word of Google's reply shows. The `401` cause also covers infer and the connection test (their request paths differ), and one request per read. An editor of a shared pipeline gets the same text. A scheduled run stores it.
- Redaction keeps its proof: the specs that echo the token in a `401` body move to `403`, which still quotes the reply, and the `401` case asserts the fixed text.

## Risks / Trade-offs

- A client that treated `502` as "try later" for a revoked grant now gets `422`. That is the point; no Helio client does this.
- A `401` from a proxy in front of Google would read as revoked. The base URL is pinned to Google over HTTPS.

## Notes for HEL-2293

Change the one place constant to the source's page. After a `401` the grant status can still read `connected` for up to an hour. After `invalid_grant` the row is gone, so "never connected" and "revoked"
look the same to the status route.
