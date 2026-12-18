# Connectors

How helio reads data from outside, in three layers (HEL-2181). Adding a SaaS connector should be mostly config.

```
Source       owns the data format, flattening and the sync marker
  ^
Brand        a thin config entry: id, name, kind, transport, auth types, icon or logo
  ^
Transport    owns auth, retries, rate limits and timeouts
```

Does NOT hold: the config case classes (`SqlSourceConfig`, `RestApiConfig`, ... in `domain/model/`), the pipeline
engine that calls connectors (`domain/engine/InProcessPipelineEngine`), or source-ingestion services
(`services/sources/`).

## The layers, as code

**Transport** is a declared value, `ConnectorTransport` (`http`, `sql`, `file`, `manual`), required on every
`ConnectorMetadata`. Nothing moved on disk: the files of a transport are named here, not in a sub-package.
Two kinds ride `http`: `rest_api` and `bigquery` (HEL-527). The BigQuery driver sends its requests through
`RestRequestIssuer`'s SSRF-guarded `issueAndParse`, but it does not take part in REST retries, paging or rate
limits: it has its own `pageToken` paging, one 30 s total deadline and a fixed 1 GiB billing cap.

| Transport         | Files                                                                                                                                                                                                                                                                                                                                                                                        |
| ----------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `http`            | `RestApiConnectorDriver`, `RestRequestIssuer`, `RestRequestComposer`, `RestRetry`, `RestRateLimit`, `RestPagination`, `RestPagedFetch`, `PagingEarlyStop`, `RestResponseReads`, `RestRowEstimate`, `TemplateInterpolator`, `ConnectionTestFailure` (test deadline), `LargeReadGate` / `DefaultReadPools` / `ReadReservations`, and the SSRF guard in `services/sources/ContentSourceSupport` |
| `sql`             | `SqlConnectorDriver`, `SqlConnectionPool`, `SqlPoolRegistry`, `SqlPooledAccess`, `SqlQueryGate`, `ReadOnlySqlGuard` / `ReadOnlySqlLexer`, `SqlReadOnlyTxn`, `SqlReadCaps`, `SqlRowReader`, `SqlRowsClaim`, `SqlTls`, `SqlEgressSocketFactories`, `SqlConnectionProbe`                                                                                                                        |
| `http` (BigQuery) | `BigQueryConnectorDriver`, `BigQueryReader`, `BigQueryTypes`, `ServiceAccountKey`                                                                                                                                                                                                                                                                                                            |
| `file`            | uploads and URL fetches read in `services/sources/` (CSV, text, PDF, image); no `ConnectorDriver`                                                                                                                                                                                                                                                                                            |
| `manual`          | the `dataset` kind: rows typed in; nothing is fetched                                                                                                                                                                                                                                                                                                                                        |

Object storage (S3, GCS) will be the next transport. It is documented, not declared, until it exists.

**Brand** is `ConnectorBrand` in `ConnectorBrandRegistry.all`, served by `GET /api/connector-brands` and rendered as
a tile in the Add source picker. Eight generic brands ship, one per kind, with plain icons. A brand names the source
`kind` a tile creates and that kind's `transport` (the invariant test fails if they differ), its `authTypes`
(`ConnectorAuthType`), an icon (`BrandIcon.Generic(key)` or `BrandIcon.Logo(assetKey)`), an optional
`defaultBaseUrl`, and a `LogoUsage` record. A `Logo` requires `LogoUsage.Checked(guidelinesUrl, checkedOn, notes)`:
read the brand's published usage guidelines, link them, and date the check. The record never goes on the wire.

**Source** is everything above the connector: its config, its rows and the sync marker.

## Where auth lives

`ConnectorAuthType` is the vocabulary: `none`, `bearer`, `api_key`, `basic`, `oauth2`, `service_account`. Only `oauth2` is not
implemented (`implemented = false`; HEL-595 fills it for REST sources; the Google Sheets token is the HEL-492 grant, see the worked example). Declaring a value changes no create path.

- REST: a stored `Connector` (`connectors` row). `ConnectorAuthShape` reads `config` (`authType` none | bearer |
  api_key, `apiKeyName`, `apiKeyPlacement`, `defaultHeaders`, `implicit`); the secret is encrypted in
  `connector_credentials` and `RestConnectorResolver` joins the two per read.
- SQL: on the source's own config (`user`, `password`, redacted through `HasSecrets`). `basic` means this today.
- BigQuery (`service_account`, HEL-527): a Google service-account key, stored whole in one `connector_credentials` row
  named `bigquery:<sourceId>` (envelope-encrypted, owner-only), written in the same transaction as the source row
  (`DataSourceRepository.insertWithCredential`) and deleted in the same transaction as the source
  (`DataSourceWriteOps.delete`, and `WorkspaceTeardownRepository`'s tagged teardown; a user's deletion cascades both
  tables, V92), so no credential outlives or precedes its source. The source config keeps only
  `credentialId` and the key's `clientEmail`; the key is never in a response, an error, a log line or an MCP result
  (`ServiceAccountKey.toString` is redacted). The driver never calls `ServiceAccountCredentials.fromStream` (it would honour
  the key's own `token_uri`): `ServiceAccountKey.parse` accepts only Google's token endpoint and the default universe
  domain, and `scopedCredentials` pins both. The scope is `cloud-platform.read-only`.
  Read-only is two layers: `ReadOnlySqlGuard.check(query, "bigquery")` first, then the dry run's
  `statementType == SELECT` is authoritative (a script, DDL or DML is refused before any billed request). A query whose
  dry run estimates more than 1 GiB billed is refused; the cap is fixed and also sent as `maximumBytesBilled`. Known
  guard limitation: it scans words, so an identifier containing a whole-word `update`, `delete` or `create` (for example
  `p.update-logs.t`) is refused (pinned by `ReadOnlySqlGuardBigQuerySpec`).
- File kinds and `dataset`: none.

### Custom request headers (`defaultHeaders`, HEL-1717)

`ConnectorHeaders.validate` is the one validator, called by `ConnectorEntityService.create` and `update` before any write
(rules and the `400` wording: the helio-api-contract skill). `ConnectorAuthShape.read` keeps only string-valued entries, so
one bad stored entry never collapses the auth shape. `RestRequestComposer.composeRequest` merges connector and source headers
case-insensitively (the source wins); the credential header is added last-wins as before. A connector default `Content-Type`
is the entity content type of a request with a body (`bodyContentType`, else the default, else `application/json`; one that
does not parse falls back to `application/json`), never a raw header: Pekko drops a raw `Content-Type`. Header values are
not secret, but `ConnectionTestFailure` redacts every request header value of 4 or more characters from an echoed error.

## Two read paths

The SPI methods (`ConnectorDriver.testConnection`, `inferSchema`, `fetch`) serve connection tests and schema
inference. A pipeline run does not call SPI `fetch`: `EngineSourceLoadOps` calls `RestApiConnectorDriver.fetchInUnit`
and `SqlConnectorDriver.fetchPooled`, which take the rows pool claim first. A guard on a driver has to hold on both.

## Format and flattening

Row shaping from a response sits in the connector package: `RestRootSelector.rows(json, rootSelector)` is the
row-shape seam. The in-unit run path, the paged path (through `toRowsEither`), schema inference and the source preview
all reach it. `rows` takes no config today; a row-shape option has to widen its signature and its call sites.
Nested-JSON flattening is not here: it is `domain/engine/JsonFlattener`.

## Sync marker

`SyncMarker` (`Since(Instant)` or `Cursor(String)`) is an optional trailing parameter, default none, on SPI `fetch`,
`fetchInUnit` and `fetchPooled`. The engine passes none. No driver uses it: a read with a marker sends the same
request or runs the same query as one without (`SyncMarkerRunPathSpec`). Incremental sync (HEL-606) reads the marker
from the source and fills it in without changing these signatures again.

## How to add a connector

**A brand only (a new SaaS on an existing transport and kind).**

1. Add a `ConnectorBrand` to `ConnectorBrandRegistry.all`: `kind` and `transport` of the existing kind, `authTypes`,
   `defaultBaseUrl`.
2. For a logo: put the SVG in `frontend/src/assets/connector-logos/`, add one line to
   `frontend/src/features/connectors/brandIcons.tsx`, and set `LogoUsage.Checked`. Do not ship a logo for a connector
   that does not work yet.
3. Update `shared-test-fixtures/connector-brands/brands.json` and `FALLBACK_CONNECTOR_BRANDS`
   (`frontend/src/features/connectors/connectorBrands.ts`); both are pinned to each other by tests.
4. Make the create sites brand-aware (below).

**A new kind on an existing transport.** Add the `ConnectorMetadata` (with `transport`) to `ConnectorRegistry.all`
(`DataSourceKind.All` derives from it), a driver for the SPI if the kind is read, the per-kind payload in
`DataSourceProtocol` and `schemas/sources/data-source.schema.json`, the `SourceService` and engine loader, and a
frontend form. Then add its brand.

**A new transport.** Add a `ConnectorTransport` value, name its files in the table above, and give it a driver that
owns its auth, retries, rate limits and timeouts so brands never have to.

## Brand-aware create sites (not built yet)

Only REST connectors are stored today, so the Add Connector modal and the inline setup still create a plain
`rest_api` connector. When a second HTTP brand ships, `AddSourceModal` passes the selected brand to `RestApiForm`, then
`ConnectorSelectField` (shows only connectors whose `config.brand` is that brand; generic REST shows unbranded ones),
then `CreateConnectorModal` and `InlineConnectorSetup` (pre-fill `defaultBaseUrl`, limit `ConnectorCredentialField` to
the brand's auth types, write `config.brand`).

**Stored brand warning.** `config.brand` is not part of `ConnectorAuthShape`, whose `encode` rewrites `config` from the
keys it knows. Add the field there first, with a read-back test of existing rows, or a save will silently drop it.

## Worked example: Google Sheets (token built, connector not)

1. Brand `google_sheets`: kind `rest_api`, transport `Http`, auth `OAuth2`, `BrandIcon.Logo("google-sheets")`,
   `defaultBaseUrl` `https://sheets.googleapis.com/v4`, `LogoUsage.Checked(<Google's brand guidelines URL>, <date>, ...)`.
2. The SVG and one `brandIcons` line.
3. Brand-aware create sites, as above.
4. The user's Google token (HEL-492, built): `GoogleSheetsTokenProvider.accessTokenFor(userId)` returns a valid read-only
   access token, refreshing it when it expires within 60 s, or `NotConnected` / `ReauthorizationRequired` /
   `Unavailable`. The grant is per user (`google_sheets_grants`), not per connector, and is made through
   `POST /api/google-sheets/oauth/start`; its tokens are `connector_credentials` rows named `google-sheets:refresh` and
   `google-sheets:access`. HEL-595 is generic REST OAuth2 and does not supply this token. A future credentials list
   route must filter those two names out. `OAuth2` stays `implemented = false` until a create path uses it.
5. Format: Sheets answers `values`, a header row plus row arrays, which row shaping does not map to objects. That ticket
   adds a row-shape option to the REST source config and applies it in `RestRootSelector.rows`, widening its signature
   and call sites. Flattening stays in `JsonFlattener`.

Retries, rate limits and timeouts come from the HTTP transport for free for a `rest_api` brand (not for `bigquery`, see
the transport section above).
