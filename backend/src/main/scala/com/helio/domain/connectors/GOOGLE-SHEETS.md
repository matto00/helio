# Worked example: Google Sheets (HEL-504 and HEL-514, built; a brand with a tile)

Split from this folder's `README.md`, which covers the connector layers and how to add one.

Sheets is a `rest_api` Connector, not a new kind, and a `ConnectorBrandRegistry` brand (`google_sheets`: `oauth2` only,
pinned `defaultBaseUrl`, `oauthProvider` `google_sheets`, the generic `sheet` icon with `LogoUsage.NoThirdPartyMark`
because Google's product icons need an approval form). Its tile opens `GoogleSheetsSourceForm`, and the MCP tool
`create_google_sheets_data_source` creates the same connector and source. The flow is off in production for now
(the `googleSheets` feature flag, `FeatureFlags.scala`, is off for every tier): the brand is left out of the list and the Sheets routes answer
`403 FEATURE_OFF`. With the flag on and `HELIO_APP_URL` unset, Connect answers "Google Sheets is not available yet".

1. Connector: `POST /api/connectors` with `baseUrl` `https://sheets.googleapis.com/v4` and
   `config {authType: "oauth2", oauthProvider: "google_sheets"}`, no credential. `GoogleSheetsConnectorRules` validates it.
2. Source: `parameters {spreadsheetId, tab, range}` on a source of that connector; `GoogleSheetsSourceConfig.normalize`
   derives the endpoint `/spreadsheets/{id}/values/'{tab}'!{range}`, the query, `rootSelector` `values` and `rowShape`
   `header_row`, so a client never chooses the request. HEL-2227: `SheetsRequestDerivation` is the ONE caller of `normalize`
   (owner-scoped connector lookup, the `googleSheets` flag, then `normalize`) and every path goes through it: source create
   (and the inline-root create, dry run and proposal apply that call it), the config edit (`PATCH /api/data-sources/:id`),
   `POST /api/sources/infer` and `/test` with a `connectorId`, and analyze-proposal's inline `connectorId` root. A config edit of a
   Sheets source answers `403 FEATURE_OFF` while the flag is off (after the request checks, before any parameter check), refuses an
   edit of a derived key (`endpoint`, `method`, `queryParams`, `body`, `bodyContentType`, `rootSelector`, `rowShape`, `pagination`,
   `rateLimit`) with a `400` unless it equals the derived value, and rebuilds the request when `parameters` is sent (so a row whose
   stored request disagrees is repaired by its next `parameters` edit; a tuning-only edit leaves it untouched). With no connector
   repository wired, a `connectorId` edit, infer or test fails closed with `400`.
3. Read-only guard: `GoogleSheetsRequestGuard` (GET, no body, no pagination, pinned base URL, `google_sheets` provider) runs
   before the token is read and again in `RestRequestComposer.composeRequest`.
4. Token wiring: `GoogleSheetsTokenWiring.build` makes the ONE provider of the process (`Main`); the driver gets its
   `ConnectorTokenSource` adapter and `ApiRoutes`/`GoogleSheetsWiring` the same provider.
5. Row shape: `RowShape.HeaderRow` (`header_row`) in `RestRowShape`: the first array names the columns, later arrays are
   rows, short rows pad with null, a `""` row cell (Google's blank cell inside a row) reads as null in inference, preview and
   run reads alike, a missing last selector segment is zero rows. Not combinable with pagination.
   The row seam is `RestRootSelector.bounded(json, selector, shape, maxRows)`, returning a `RowsRead`: the rows built (at most
   `maxRows`) and the reply's own row count; `RestRootSelector.read(json, config)` picks the limit for a config's own reads
   (inference, preview): the source's `rowCap` (default 1,000; a stored value out of range is a read-limit error, never clamped),
   or no limit for a paged source. A run read passes the `maxRows` it was given. A source without `rowShape` is untouched.
   Bounds, all in `SourceReadLimits` and all checked before a row is built, in this order: at most 1,000 columns; each
   name at most 1,000 characters (a number's plain length is computed, not written out); no duplicate names; at most 8
   names sharing one `String.hashCode`; columns x rows to build at most 750,000 (`MaxJsonValues`); name characters x
   rows to build at most 16,777,216. "Rows to build" is the smaller of the row limit and the rows in the reply. Each
   refusal is a read-limit error (422, `fetchError` on create). Rows are `VectorMap`s, so a wide row is not built or
   looked up in quadratic time. Because inference reads only the rows a run would read, raising a source's `rowCap`
   does not widen its stored schema: refresh the source to infer from the larger batch.
6. Errors: an `oauth2` read's upstream error text has the access token replaced (`RestTokenRedaction`).
   HEL-2266: every fixed text a Sheets read can end with is written in `GoogleSheetsMessages` (matched whole by
   `SourceReadLimits.isLimitError`, so a run, a dry run and a step preview show it as written; `GoogleSheetsMessagesSpec`
   fails for a sentence written in the producer files it scans, not anywhere: add a new producer file to its list). A direct read
   answers `503` with `Retry-After` for "unavailable right now" and "too many requests" and `422`
   for the rest; the header-row shape texts are the same for a plain REST source with `rowShape` `header_row`, the repeated-header
   one included (it names cell positions, never the name). Google's `401`, `403`, `404` and `400` to a read or connection test end in
   the reconnect, no-access, not-found and tab-or-range texts (HEL-2313), after one request: `RestSignInRepeat` reads the status the
   mark of `RestSignIn` kept on the request, never the reply's text. A `429` ends in the too-many-requests text and a `5xx` in the
   unavailable one (HEL-2331). A `5xx` is not retried. A `429` is retried by the engine's reads (run, dry run, sample, step and
   Output previews) under the source's rate-limit settings (`rest-source-rate-limit`; up to 4 requests by default), so the text
   appears once the retries are used up, or at once when Google asks for a longer wait than they allow; preview, refresh, infer,
   connection test and create send one request.
   With the reply gone, the server log keeps the causes apart: one `WARN` per refused read
   (`Google Sheets refused a read: connector=<id> status=<status>`) or refused header row
   (`A header row was refused: <text>`), and a connection test of an `oauth2` Connector logs no excerpt of the reply.
   After a `401` the grant is checked (HEL-2293, `ConnectorTokenSource.refused`): if it still holds the refused access token it
   is refreshed, so a revoked grant is removed and stops reading as connected. The read does NOT wait: it runs inside its
   large-read permit, slot and rows claim, so a wait would hold up other sources. One check runs at a time per user on a server,
   so a burst of refused reads sends Google one request. HEL-2331: a check refreshes at most once per user in 10 minutes, on all
   instances together and whatever the refresh's outcome (`GoogleSheetsGrantRepository.claimRefusalCheck`, one conditional
   `UPDATE` of `updated_at`, judged by the database clock). A grant stored or refreshed less than 10 minutes ago is therefore not
   checked: the read still ends in the reconnect text, and the status reads connected until a refused read after those 10
   minutes, or until the token expires. A refresh of an expired token is not limited.
   The source's page offers Reconnect when a failed read's text holds "reconnect Google Sheets": only `Reconnect` and `NoAccess`
   may hold those words (`GoogleSheetsMessagesSpec`).
7. Disconnect (HEL-2331): `DELETE /api/google-sheets/oauth` removes Helio's grant and tokens first, then asks Google to revoke
   the removed grant's refresh token (`GoogleSheetsGrantService.disconnect`, `GoogleTokenClient.revoke`: form body only, a
   5 second limit, a connection pool of its own, no retry, the address derived from the token endpoint). Google ends the access
   for Helio's whole Cloud project, so other Helio accounts on the same Google account lose it too and must reconnect; the
   sentence beside every Disconnect button says so. "Sign in with Google" uses the same client, so the next sign-in may ask
   for consent again; login stores no Google token, so nothing breaks. `204` when Google confirmed or there was nothing to end,
   else `200 {"endedAtGoogle": false}`, and the UI then says where to remove Helio at Google. A reconnect does not revoke the
   grant it replaces.

Background on the token, kept from before:

4. The user's Google token (HEL-492, built): `GoogleSheetsTokenProvider.accessTokenFor(userId)` returns a valid read-only
   access token, refreshing it when it expires within 60 s, or `NotConnected` / `ReauthorizationRequired` /
   `Unavailable`. The grant is per user (`google_sheets_grants`), not per connector, and is made through
   `POST /api/google-sheets/oauth/start`; its tokens are `connector_credentials` rows named `google-sheets:refresh` and
   `google-sheets:access`. The client-credentials sign-in (HEL-595) does not supply this token. A BigQuery source's
   service-account key (HEL-527) is also a `connector_credentials` row, named `bigquery:<sourceId>` (one per source, so
   the name is a prefix, not a fixed pair). A future credentials list route must filter those two names AND every
   `bigquery:` row out: none of them belongs to a Connector.
