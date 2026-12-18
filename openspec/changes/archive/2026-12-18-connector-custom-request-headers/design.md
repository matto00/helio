## Context

- `ConnectorAuthShape` (domain/connectors) already has `defaultHeaders: Map[String, String]` with a hand-rolled reader.
  `RestRequestComposer.composeRequest` merges `authShape.defaultHeaders ++ resolvedHeaders` (source wins) and then drops
  any merged header whose name equals an auth header's name, case-insensitively (credential wins).
- `ConnectorEntityService.create/update` take `config` as a free-form `JsObject` and store it after only stripping
  `implicit`. Nothing validates `defaultHeaders`. `PATCH` replaces the stored config wholesale (except `implicit`).
- `ConnectorAuthShape.read` calls `convertTo[Map[String,String]]` on `defaultHeaders`; a non-string value throws, the
  throw is caught in `parse`, and the shape collapses to `authType: "none"` - the credential is then silently not sent.
- `RestApiConfig.parseBodyContentType` defaults a body's content type to `application/json`, so a POST with a body
  already carries `Content-Type: application/json`. Pekko HTTP renders the entity's content type and suppresses a
  `RawHeader` named `Content-Type` (it logs a warning and does not send it). A `Content-Type` typed under Advanced would
  therefore be silently dropped today.
- Frontend: `CreateConnectorModal` (also opened by `ConnectorSelectField`), `EditConnectorModal`,
  `InlineConnectorSetup` and `ConnectorCompletionPage` are the connector create/edit surfaces. `KeyValueListField`
  (sources/ui/forms) is the existing name/value list editor; `disclosure-summary` + `tap-expand-44`
  (shared/ui/disclosureSummary.css, HEL-1502) is the one `<details>` summary recipe.
- helio-mcp `create_connector` refuses `defaultHeaders` on purpose (connectorSchema.ts Decision 4); agent projections
  (`ConnectorSummary`, workspace context) never carry config.

## Goals / Non-Goals

**Goals:** validated, non-secret per-connector headers; credential and driver-owned headers can never be replaced;
the owner's Linear done-when proved against a local stub; Add/Edit UI; existing connectors unchanged.

**Non-Goals:** secret headers, templated header values, an agent surface, a migration, POST support (exists).

## Decisions

**D1 - One validator, `ConnectorHeaders.validate` (new file in domain/connectors), called by create and update before
anything is written.** Rules exactly as the spec: object of string to string; name is an RFC 9110 token
(`!#$%&'*+-.^_`|~`, digits, letters), 1..64 chars; value has no CR/LF/NUL and is at most 2048 chars; at most 20
headers; no case-insensitive duplicates. Leading/trailing spaces of a value are trimmed before storing (HTTP strips
them anyway). Error messages name the header, never the value. Alternative (sanitize silently) rejected: silent
rewrite of user input hides mistakes. When `config` is present but has no `defaultHeaders`, nothing changes.

**D2 - Reserved names are refused with a 400, not silently dropped.** `Authorization`, `Proxy-Authorization`,
`Cookie` (credential-carrying: a value there would sit in plain config, against "the credential stays in its own
field"; the `Authorization` message points to the alternative: an `api_key` connector with key name `Authorization`
keeps it encrypted), `Host` (Pekko sends a raw `Host` as given, replacing the real one - verified by the design skeptic
in pekko-http-core 1.1.0), `Content-Length`, `Transfer-Encoding`, `Connection`, the hop-by-hop names `Upgrade`, `TE`,
`Keep-Alive`, `Proxy-Connection`, `Trailer`, `Expect`, and the connector's own `apiKeyName` when `authType = api_key`
and placement is `header`. The composer's existing credential-wins filter stays as defence in depth for rows written
before this change. A source-level header (`RestApiConfig.headers`) is not validated by this change.

**D2a - Merge connector and source headers case-insensitively.** Today `authShape.defaultHeaders ++ resolvedHeaders`
is a case-sensitive `Map` merge, so a connector `X-A` and a source `x-a` are both sent. Change: drop every connector
default whose lower-cased name equals a source header's lower-cased name, then add the source headers; the credential
filter applies after, unchanged. Requests with no name collision are byte-for-byte the same as before.

**D3 - `Content-Type` is accepted and applied as the entity content type.** In `composeRequest`, the body's content
type is, first match wins: the source's explicit `bodyContentType`; else the connector default header
`Content-Type` (case-insensitive name); else `application/json`. The connector default is consulted ONLY when the
request carries a body. A connector default `Content-Type` must parse via `ContentType.parse` (`400` at write time; a
legacy stored value that does not parse is ignored and falls through to `application/json`, never a `Left`). Source
headers are NOT part of this rule (design skeptic round 2): a source `Content-Type` header keeps today's behaviour
exactly (passed to Pekko as a raw header, which drops it), so every existing source composes the same request as
before. The connector default is read AFTER the D2a merge: a source `Content-Type` header removes it, so that request
falls back to `application/json` as today (design skeptic round 3 note 1; one 4.4 case). Only the connector default
`Content-Type` is removed from the raw-header list. PR discloses: a legacy row with a valid `Content-Type` default
(raw-API only) now changes its body content type to that value. A request with no body sends no
`Content-Type`. This is what makes the ticket's literal done-when honest: the header the user typed is the header that
goes out. Honest note for the PR: a POST with a JSON body already sent `application/json` before this change, and main already
stored and sent `defaultHeaders` unvalidated, so the whole done-when spec (the Content-Type POST leg, the
`apollo-require-preflight` GET leg and the stub control) is GREEN on main: a guard, not a red. The Content-Type POST leg
cannot tell the feature from its absence. The red tests of this change are the validation, the D2a merge, the D3
Content-Type precedence, the D4 lenient read and the UI.

**D4 - Lenient read of stored rows.** `ConnectorAuthShape.read` keeps only string-valued entries of `defaultHeaders`
and ignores anything else (non-object `defaultHeaders` reads as empty), so the auth shape is never collapsed by one bad
header. Read-back test of existing row shapes: no key, `{}`, numeric value, `null`.

**D5 - Logging.** No REST log line prints request headers today (`RestRequestIssuer` logs host, connector id, status,
content type, a redacted excerpt). `ConnectionTestFailure` already redacts every request header value of 4 or more
characters from an echoed error body (design skeptic round 1), custom headers included, so no code change: a test
labelled as a GUARD (not red) proves a pasted token in a custom header is `[redacted]`, and is failable by mutation
(removing header redaction turns it red). Values are returned in `GET /api/connectors` to the owner only (unchanged);
`ConnectorSummary`, workspace context and the completion lookup never carry them (unchanged, already guarded).

**D6 - UI: `ConnectorAdvancedSection` (new, features/connectors/ui).** A `<details>` closed by default with
`<summary className="disclosure-summary tap-expand-44">Advanced</summary>` (summary reads "Advanced — N request
headers" when N > 0), holding `KeyValueListField` labelled "Request headers" and a hint "Sent on every request to
this host. Not secret: put credentials in the credential field." Client-side checks mirror D1/D2 for an inline message
before submit (submit disabled while any row is invalid); the server `400` is still shown via `InlineError`. Used by
`CreateConnectorModal` and `EditConnectorModal`. Edit sends `config` ONLY when the header list changed, as
`{...connector.config without implicit, defaultHeaders}` so the auth shape is kept; a rename alone sends no `config`
(so a legacy row holding a now-reserved header can still be renamed). An emptied list sends `defaultHeaders: {}`.
Rows: a row with empty name AND empty value is ignored; a row with a value but no name is a row error. The headers
"changed" check compares the normalized `Record` (trimmed names and values, blank rows dropped, order-insensitive)
with the stored one. The form reads only string-valued stored entries (matching D4). `KeyValueListField` stays where it is (sources/ui/forms, imported cross-feature, no move) and gains one optional prop
`rowError?: (entry, index, entries) => string | null`; when given, it replaces the built-in "only the last value is
used" duplicate hint for that row (rendered in the same `role="alert"` slot, `aria-invalid` on the name input). The
connector section passes a `rowError` that reports case-insensitive duplicates as refused, plus the D1/D2 name/value
rules. Source forms pass nothing and are unchanged.

**D7 - Surfaces without the section.** `InlineConnectorSetup` and `ConnectorCompletionPage` capture a credential for
an agent-drafted connector; agents cannot set headers (helio-mcp unchanged), so headers are added afterwards in Edit.
`ConnectorSelectField` gets it through `CreateConnectorModal`.

**D8 - Proof.** The running app has no egress seam: `Main` builds the only production driver with the real block
list and connector create refuses a localhost base URL (design skeptic round 1), and no e2e spec reaches a stub (they
use `https://*.invalid`). No guard seam is added. So the done-when is proved by a backend ROUTE-LEVEL spec: the real
connector route (create a connector with `Content-Type: application/json` in `defaultHeaders`), then a POST `/graphql`
source with a JSON body read through `RestApiConnectorDriver.fetch`, NOT through a source route: every read path
(`fetch`, `fetchInUnit`, paged reads, dry run, connection test) composes its request in
`RestRequestComposer.composeRequest`, so the driver call proves the same request. The driver is built on the
test-only localhost seam (as `RestApiConnectorDriverBodySpec` does), against an in-process Linear-style stub that
answers `400` to a `/graphql` request lacking `Content-Type: application/json` or `apollo-require-preflight: true` and
data otherwise. Legs: Content-Type POST returns data; `apollo-require-preflight` GET returns data; a stub control: the same
GET through a connector without the header gets the stub's `400` (green on main, like the whole spec; see D3). Plus driver-level specs for merge/precedence and
service/route specs for every D1/D2 refusal and read-back. Playwright covers the UI and the stored config only,
against an `https://*.invalid` base URL. No real Linear key; the PR says the real-Linear check is left to the owner.

## Risks / Trade-offs

- A user who already stored a now-reserved name in `defaultHeaders` through the raw API keeps it working (the composer
  filter still lets the credential win) and can still rename (D6), but cannot re-save headers until it is removed;
  stated in the api-contract skill.
- Trimming values changes a value with deliberate outer spaces; HTTP semantics strip them anyway. Tested (4.1).
- The existing connection-test redaction hides every request header value of 4+ chars, so an error echoing a custom
  header value (e.g. `true` of `apollo-require-preflight`) shows `[redacted]`. Accepted: over-redaction is the safe
  side. The connector `Content-Type` is an entity content type, not a request header, so it is not redacted.

## Planner Notes

- Self-approved: no new dependency, no migration, no route added; only new `400`s on existing routes.
- D3 corrects the driver brief's implicit assumption that the header just needs a form field.
