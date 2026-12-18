## Context

See proposal.md for why. Paths are under `backend/src/main/scala/com/helio/` unless stated.

- Every persisted-connector REST read gets its credential from `RestConnectorResolver.credentialFor` (callers
  `buildResolvedRequest`, `fetchPaged`, `inferSchemaForResolvedConnector`); `composeRequest` adds auth per
  `ConnectorAuthShape.authType`. The run path (`EngineSourceLoadOps` → `fetchInUnit(..., Internal, ...)`) reaches the
  same resolver, so a REST source with a working credential already runs in a pipeline.
- `RestRootSelector.rows` is the single row-shaping seam. `Connector.isPending = credentialId.isEmpty`; `authType
  none` stores an encrypted empty credential. `ConnectorAuthShape.encode` rewrites `config` from known keys only.
- HEL-492's `GoogleSheetsTokenProvider` is built inside `api/GoogleSheetsWiring`, after `Main` builds the driver.
  `RestApiConnectorDriver.scala` is 392 lines: new logic goes in new files.

## Goals / Non-Goals

**Goals:** a Sheets range becomes a source with a stored inferred schema and a pipeline input, through the existing
REST transport, with the HEL-492 token as the only credential, and no write or token leak possible.

**Non-Goals:** new source kind, brand entry, tile, logo, UI, MCP tool (HEL-514); empty-cell/mixed-type/multi-tab
semantics beyond D4's minimal rules (HEL-518); generic OAuth2 (HEL-595).

## Decisions

**D1. Brand on `rest_api`, not a new kind (README over ticket).** Alternative: the ticket's `google_sheets` kind with
its own sealed subtype, SPI driver, codec, engine branch and rows claim. Rejected: it duplicates retries, rate limits,
timeouts, the SSRF guard, row caps, the rows pool claim and the run path, which the HTTP transport already owns, and the
README (binding per the driver brief) puts Sheets on `rest_api`. Consequence: `DataSourceKind`, `ConnectorRegistry`,
`DataSourceConfigCodec` and the engine are unchanged, and `parseKind` round-trips trivially.

**D2. No `ConnectorBrandRegistry` entry.** Verified: `SourceBrandPicker` renders every brand the API returns, so a
backend entry ships a picker tile, which the brief assigns to HEL-514. Creating a source does not need a brand: the
Connector's auth shape identifies Sheets. (Corrects the brief's "add it without a logo".)

**D3. Connector auth shape `oauth2` + `oauthProvider: "google_sheets"`.** `ConnectorAuthShape` gains
`oauthProvider: Option[String]` (read, write, encode), so an update never drops it; a read-back test of an existing
stored row without it. `ConnectorEntityService.create`/`update` validate in one new helper
(`services/sources/GoogleSheetsConnectorRules` or similar): kind `rest_api`, provider `google_sheets`, `baseUrl` equal
to the configured Sheets base (`GoogleSheetsSettings.apiBaseUrl`, default `GoogleSheetsApi.BaseUrl`
`https://sheets.googleapis.com/v4`; the SAME value Main gives the driver's `sheetsBaseUrl`, so a spec can point both at
a local stub), no credential (400). Like `none`, it stores
an encrypted empty credential so `isPending` stays false and every pending guard is untouched. The pending-connector
create route refuses `oauth2` (400): a human completion would supply a credential this auth type never uses. `update`
validates the MERGED connector (stored values overlaid by the patch), so a baseUrl-only PATCH is checked; a
credential rotation on an `oauth2` connector is a `400` (it would be silently ignored otherwise).
Alternative: a brand-aware pending-guard bypass. Rejected: touches four guard sites instead of zero.

**D4. `header_row` row shape.** `RestApiConfig.rowShape: Option[RowShape]` (`HeaderRow`), wire `rowShape` as
`Option[String]` in `RestApiConfigPayload` (spray-json ignores defaults), validated at every write (`400` on another
value), type-only on stored decode (decode stays total). Threaded into `RestRootSelector.rows(json, rootSelector,
rowShape)` and `toRowsEither`; every caller already holds `config` (`inferFromPage`, `fetchInUnit`, the `fetchPaged`
closure, `previewRest`); the ephemeral path passes `None`. Also added to `PipelineProposalProtocol`, the `RestShaping`
and `SourceConfigEditService` allow-lists, and to every field-by-field copy of a REST config, or a `rowCap`-only edit
silently turns a Sheets source back into raw arrays: `RestApiConfigPayload.fromDomain` and `toDomain`
(`SourceConfigPayloads.scala` ~186-229, used by `SourceConfigEditService.plan`) and the bare-url create rebuild
(`SourceService.scala` ~160-175); the executor greps for every other `RestApiConfig(` construction and copies it there
too. Header cells: a string is trimmed, a number or boolean becomes its plain text (`2024` → `"2024"`), anything else
is invalid. Shaping lives in a new `RestRowShape.scala`. Rules: as the spec states;
cells keep their JSON type (UNFORMATTED_VALUE gives numbers and booleans), so `SchemaInferenceEngine` infers types.
Empty range (CR2): Google omits `values` entirely. With `rowShape = HeaderRow`, `RestRootSelector.rows` treats a
missing LAST selector segment on a `JsObject` as zero rows instead of the "rootSelector not found" `Left`; a missing
intermediate segment or a non-object still fails, and without `rowShape` nothing changes. `rowShape` + `pagination` is
a write-time `400` (every page would start with a header).

**D5. Token seam in the domain, adapter in services.** New `domain/connectors/ConnectorTokenSource` trait:
`accessTokenFor(owner: UserId, provider: String): Future[Either[String, String]]`. `RestConnectorResolver.credentialFor`
(new signature in D7) branches on the parsed auth shape: `oauth2` → the token source for `connector.ownerId` (owner, not caller: the same
tenant rule REST credentials already follow, so `Internal` runs work); otherwise unchanged. All three callers inherit
it. The driver takes `tokenSource: Option[ConnectorTokenSource] = None` (defaulted, so ~96 test constructions compile);
`None` → `Left("Google Sheets reads are not configured on this server")`. The adapter
(`services/googlesheets/GoogleSheetsConnectorTokenSource`) maps errors to curated text: NotConnected → "Google Sheets
is not connected: connect your Google account, then try again"; ReauthorizationRequired → "Google Sheets access was
revoked: connect your Google account again"; Unavailable → "Google Sheets is unavailable right now; try again shortly".
`RestRequestComposer.buildAuthHeaders` sends `oauth2` as `Authorization: Bearer`.

**D6. One token path, wired once.** `Main` builds the one `GoogleSheetsTokenProvider` (same inputs `GoogleSheetsWiring`
uses: grant repo, credential repo, token client, clock) before the driver, passes its adapter to the driver and the
provider itself to `ApiRoutes` → `GoogleSheetsWiring` through a new optional `GoogleSheetsSettings.tokenProvider`;
absent (tests) → the wiring builds its own as today. Alternative: a bind-once holder set after `ApiRoutes` is built.
Rejected: a read before binding would fail silently. A wiring test asserts the routes and the driver share one instance.

**D7. Pinned and read-only, checked twice (CR5).** A new pure
`GoogleSheetsRequestGuard.check(connector, config, sheetsBaseUrl): Either[String, Unit]`: provider is `google_sheets`
(else "This connector's OAuth provider is not supported"), `connector.baseUrl` equals `sheetsBaseUrl`, method `GET`,
no body, no pagination. Signatures: `RestConnectorResolver` gains ctor params `tokenSource:
Option[ConnectorTokenSource]` and `sheetsBaseUrl: String`, and `credentialFor(connector, config: RestApiConfig)`; its
`oauth2` branch runs the guard FIRST and only then calls the token source, so a refused config never reads or refreshes
a token. All three callers already hold `config`. `RestRequestComposer.composeRequest(config, connector, credential,
sheetsBaseUrl)` runs the same guard again for an `oauth2` shape (defence in depth for any future caller that skips the
resolver). The driver takes `sheetsBaseUrl: String = GoogleSheetsApi.BaseUrl` (`https://sheets.googleapis.com/v4`);
specs point it at a local stub. The grant scope stays `spreadsheets.readonly` (HEL-492; a test pins
`GoogleSheetsScopes`). Sheets normalised configs carry no `rateLimit`, so a retry waits at most the 60 s default; a
token that expires during a long retry gives Google's `401`, a curated read failure (refresh semantics: HEL-518).

**D8. Sheets source normalisation (create only).** New
`services/sources/GoogleSheetsSourceConfig.normalize(config, connector)` used by `SourceService.createRest` after it
resolves the connector (it already does for the pending/kind checks) when the connector's shape is the Sheets one:
validates `parameters.spreadsheetId|tab|range` and derives endpoint (`Uri.Path.Segment` encoding of the id and of
`'tab'!range`, quote doubled), query params `majorDimension=ROWS`, `valueRenderOption=UNFORMATTED_VALUE`,
`dateTimeRenderOption=FORMATTED_STRING` (CR3: without it dates come back as serial numbers and infer as numbers),
method, body, root selector `values`, `rowShape`, pagination and rateLimit `None`. Derived values are literal text, not
templates, so a `{{` in a tab cannot interpolate (it is percent-encoded). Not normalised: config edits
(`SourceConfigEditService` plans synchronously and holds no `ConnectorRepository`; no edit UI exists, HEL-514), inline
pipeline roots and proposals (HEL-514). D7 pins every one of them.

**D9. Errors and redaction.** Token errors are `Left` strings, so create/config-edit keep the source and set
`fetchError` (`CreateSourceEnvelope`), preview/refresh/infer use `SourceReadRefusal`, the test answers `ok: false`, a
run fails named for its source: no `500`. `RestResponseReads` builds `HTTP <code>: <body prefix>`. For an `oauth2` connector
ONLY, the access token value is replaced by `[redacted]` in that text (the token is the only secret; header and query
values are not). Implemented where the composed request is known: the oauth2 branch hands the token to the read as a
redaction value (e.g. a field on the composed request context / `ReadReservations`-style holder, executor's choice,
named in a comment), and the error text is filtered once before it leaves the issuer. Every other connector's error
text is byte-identical (asserted by an existing bearer-connector case in 5.8), so "Modified Capabilities: None" holds.
`ConnectionTestFailure.redact` is not reused for general reads. No new log line names a token; the adapter logs only
error classes.

**D10. `ConnectorAuthType.OAuth2.implemented = true`.** No production reader exists; the README's rule is "stays false
until a create path uses it", and D3 adds one. Its scaladoc says implemented for the `google_sheets` provider only.

## Risks / Trade-offs

- [The token is per user, the Connector per owner] → reads always use the connector owner's grant, as REST
  credentials do; a viewer of a shared source never lends their token.
- [Sheets omits trailing empty cells; types vary down a column] → D4 pads with `null`; full semantics are HEL-518.
- [A tab name with `'` or `!`] → A1 quoting with doubled quotes and segment encoding; unit-tested.
- [`RestRootSelector` signature widens] → all callers in one PR; `rowShape = None` is byte-identical (existing specs).

- [`RestApiConnectorDriver.scala` is 392 lines (CR6)] → after the edits, if it is over ~400, move the ephemeral
  bare-URL methods (`fetchEphemeral`, `testConnectionEphemeral`, `inferSchemaEphemeral`) to `RestEphemeralReads.scala`,
  behaviour-preserving, in this PR. New logic never goes into the driver.

## Test strategy (CR1)

The red run must fail on assertions, not on compilation. Step 1 adds signature-only stubs that compile and keep today's
behaviour (`ConnectorTokenSource` trait, the new optional driver/resolver params ignored, `rowShape` decoded but
unused, `GoogleSheetsRequestGuard.check` returning `Right(())`, `normalize` returning its input,
`GoogleSheetsConnectorTokenSource` returning `Left`, `ConnectorAuthShape.oauthProvider` and
`GoogleSheetsSettings.apiBaseUrl` declared but unused, `RestRowShape` returning the selector rows unchanged; the
executor adds any further stub a spec needs to compile, same rule), then the specs, then the red run. The red run is
saved whole by a redirect to `/home/matt/Development/helio/.concertino/scratch/HEL-504/red-run.txt` (never into the
change dir), then copied byte for byte (`cp`) to `evidence/red-run.txt` in the change dir and committed. Mutations recorded per spec
group: drop `oauthProvider` from `encode`; skip the baseUrl rule; call the token source with the caller instead of the
owner (5.3); keep the "rootSelector not found" `Left` for a missing `values` (5.5); pass `rowShape = None` in
`fetchInUnit`'s `toRowsEither` call, so the run returns raw arrays (5.7); remove the `RestResponseReads` redaction (5.8); drop the method check (5.4).

## Migration Plan

No migration (V166 unused). Rollback is a revert: existing connectors and sources never carry the new fields.

## Planner Notes

- Self-approved: D1 per the driver's "README wins"; D2 corrects the brief (a brand entry ships a tile); D10 flips
  `implemented`.
- Live proof: `fetchOverride` for driver units; a local stub server as Sheets base (D3/D7 setting) and a stub
  `GoogleTokenClient` for create and run specs (`PagingRunHarness` pattern). HEL-527 edits stay additive.
- README fixes: worked example (no brand yet, token wiring, row shape), auth section, token-sourced auth note.
