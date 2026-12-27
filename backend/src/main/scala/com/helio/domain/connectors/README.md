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

**Transport** is a declared value, `ConnectorTransport` (`http`, `sql`, `file`, `manual`, `object_storage`, `push`), required on every
`ConnectorMetadata`. Nothing moved on disk: the files of a transport are named here, not in a sub-package.
Two kinds ride `http`: `rest_api` and `bigquery` (HEL-527). The BigQuery driver sends its requests through
`RestRequestIssuer`'s SSRF-guarded `issuePage`, but it does not take part in REST retries, paging or rate
limits: it has its own `pageToken` paging, one 30 s total deadline and a fixed 1 GiB billing cap. Every BigQuery
reply takes the default-limit REST reservations (HEL-2211): one of the owner's 4 request slots (shared with that owner's
REST reads; `/infer` and `/test` use the caller's), a body reservation, the density check and a parse reservation, with
a wait of at most 10 s that ends in the busy refusal. The server-side wait of one call is at most 2 s, so a slow query
gives its slot back between polls. The flag `bigquerySource` (off for every tier, HEL-2252) gates the tile, create/infer/test,
config edit and every read: the driver asks it for the source's owner (or a draft's caller) before the key is loaded, and a driver
built without the gate refuses.

**The `http` deadline** (HEL-2253). Every REST read, REST connection test and URL source fetch is sent by
`services/sources/PinnedExchange` under one deadline for host lookup, connect, TLS, headers and body, the pool's retries included: at
most 60 s per request (15 s for a connection test; a paged read also ends its request at the time budget; an unpaged run read has
60 s plus `maxWaitSeconds` across its retries). Each request owns one pinned connection (`PinnedLane`) while it runs, so it can be
aborted alone, and the connection is reused only after a response body was read to its end. A permit, slot or reservation is released
when the request has ended, which after an abort that does not take effect is later than the caller's answer.

**`push`** (HEL-604, the `webhook` kind, "Incoming webhook") fetches nothing: an outside system sends the rows to
`POST /api/ingest/webhook/:sourceId`, with the source's ingest token in `Authorization: Bearer` or, for a source created for a
signing service (`config.service`, HEL-2271), that service's signature over the body. There is no egress, so infer,
connection test and refresh refuse with fixed text, a config edit takes `syncMode` alone, and a run or preview reads the stored
deliveries. This is not the pipeline-run hook (`/api/hooks/run`), which starts a run and takes no data.

Signing services are one `WebhookSignatureScheme` each (`services/sources/signing`): GitHub and Stripe. A new one adds an
object and its registry entry there, a `signingServices.ts` entry in the frontend and its id in
`schemas/sources/webhook-source-response.schema.json`; the ingest path does not change.

**Replays.** A Stripe delivery is refused when its signed time is more than 5 minutes from now; inside that window a captured
request can be sent again. GitHub signs no time (and `X-GitHub-Delivery` is outside the signature), so a captured GitHub
request stays valid until the secret is replaced. Capturing one needs TLS or an endpoint to be broken, and a captured token
is worse: it signs anything. In `replace` mode a replay puts an old delivery over newer rows; in `incremental` mode it adds its
rows again, as a GitHub redelivery or a Stripe retry of an event already stored does, and repeating it pushes real rows out at
the cap. Recognising repeats is not done yet (HEL-609).

**Sync mode** (HEL-606, `syncMode` in the config, the one key a config edit accepts). `replace`, the default and stored as absent:
each delivery replaces the rows. `incremental`: each delivery adds its rows after the stored ones, up to `StoredRowsCap` (10,000
rows, 16 MiB of stored text, 128 MiB of read memory), oldest dropped first and the newest delivery always kept whole; a delivery
sent twice adds its rows twice. The store is `webhook_payloads` (one row per delivery, `skipped_rows`, `heap_bytes`) plus
`source_row_state` (V172: nested-path shape, untyped columns, dropped count). A nested path's shape (separate columns or one map
column) is decided by the delivery in which it is first an object and never changes, so a stored row keeps the columns, width and
price it was accepted with; the column list only grows (`ColumnMerge`, with its limits). `StoredRowsPrice` is the one price of
reading a delivery. Switching changes no rows; `WebhookSyncModeSwitch` prices a `replace` delivery before a source becomes
`incremental`. The store is built for the pulled kinds to use unchanged: a sync is one payload with `run_armed = true`; a
watermark is theirs to add.

**`object_storage`** (HEL-564) reads one object of a bucket and parses it with `ObjectFormatParser` (CSV, JSON, NDJSON, Parquet). `ObjectStoreClient`
/ `ObjectStoreSession` is the provider seam: a second provider (S3, HEL-568) adds a client and a kind, not a second read path.
`ObjectStorageRead` fixes the order: resolve the format, stat the object (size and version), refuse a size over the format's cap before
reading, take the large-read permit, read exactly the statted version bounded at the cap, parse. The GCS client speaks the JSON API
(metadata `?fields=size,generation`, media `?alt=media&generation=<g>`; the object key is percent-encoded, `/` as `%2F`) through
`GuardedObjectFetch` (egress guard with a pinned address, redirects never followed, non-2xx bodies discarded), not the Google SDK. Only
the user's own service-account key is ever used: never Application Default Credentials, the metadata server or the uploads backend's
credentials (`GcsNoAmbientCredentialsSpec`). The flag `gcsSource` (off for every tier) gates the tile, create/infer/test, config edit and
every read. Operational notes: a read takes the instance's one large-read permit (`LargeReadPermits = 1`), so concurrent large reads queue
behind it (and a queued read that waits out the deadline ends in the timeout message with no media request made); one 15 s total deadline
covers the wait, the token exchange and the read; a Parquet file is read whole before parsing, so its worst case is the whole size cap
held at once, plus the decoded rows. Each object request (`GuardedObjectFetch`, GCS and S3 alike) has its own connection and what is left of
that deadline for connect, TLS, headers and body together: when it passes, the connection is aborted and the permit comes back once the
aborted request has ended. Only work that cannot be aborted (a parse) keeps the permit past the deadline, until it returns.

The S3 provider (HEL-568) is the second client on that seam: `S3ConnectorDriver` and `S3ObjectStoreClient` over the shared
`ObjectStorageDriverCore` (the owner gate, the 15 s deadline, the permit and the rows pool, extracted from `GcsConnectorDriver`). There is no
AWS SDK: `AwsSigV4` signs each request (service `s3`, empty-payload hash, signed headers `host;x-amz-content-sha256;x-amz-date`) and
`GuardedObjectFetch` sends the exact signed request target through Pekko's `Raw-Request-URI` header, because Pekko's own URI would collapse
dot segments and re-render `%2B`. The stat is a signed `HEAD` (size and ETag); the read is a signed `GET` with `If-Match: <etag>`, so a
changed object is refused (`412`), never half-read. A dotless bucket on Amazon is addressed virtual-hosted, a dotted one path-style; an
`endpoint` (https only) is always path-style (MinIO, R2). The access key id and secret are one `connector_credentials` row `s3:<sourceId>`;
only that key is ever used (`S3NoAmbientCredentialsSpec` proves it with the environment, the credentials file and a metadata endpoint all
present). The flag is `s3Source` (off for every tier).

### Prefix and glob sources (HEL-583)

With `objectMatch: "prefix" | "glob"` a `gcs` or `s3` source reads every matching object as one row set. `ObjectStorageDriverCore` branches to
`ObjectUnionRead` on the same owner gate, deadline, permit and rows pool; a single-object source does not go through it.

**Preview columns** (HEL-2268). Every preview shows the first 10 rows, flattened. A prefix or glob source previews the union a run reads. A
single-object source reads the first 100 rows, as schema inference does, and `ObjectPreviewRows` classifies nested objects over all of them; a column
none of the 10 shown rows holds is null in the first. So its preview has the schema's columns and is refused by the same nested-name limits. A run
reads up to the row cap, so past 100 rows it can have columns the schema and preview do not.

- **Permission.** Listing needs `storage.objects.list` / `s3:ListBucket`, which a key that only reads objects does not have. The clients'
  `openBucket` gives an `ObjectBucketSession` (list, stat, pinned read) whose failures are typed (`ObjectFailure`), so a refused listing names the
  permission. A single-object source never lists.
- **Glob** (`ObjectGlob`): `*` any run without `/`, `?` one character but `/`, `**` any run including `/`, everything else literal, no escape,
  matched over the whole key by code point. Bit-parallel, one pass per key, never a regex. The text before the first wildcard is the list prefix.
- **Selection** (`ObjectSelection`): keys ending `/` and zero-byte objects are skipped; listed keys must ascend in UTF-8 byte order (an S3
  directory bucket does not, and is refused); at most 200 objects, 64 MiB of listed sizes and 10 pages of 1,000 names. Format, size and key shape
  of every selected object are checked before any content is read. A `newest` source selects differently (below).
- **Reading** (`ObjectUnionRead`): consecutive objects in groups of at most 8 whose bounds sum to no more than one single-object read (a GCS
  object with a `contentEncoding` reads alone), fetched together and parsed in order. The outcome is that of reading them one by one and stopping at
  the row cap. Kept rows are charged to the rows pool and bounded at 192 MB.
- **Union** (`ObjectRowUnion`): limits over all rows, then flatten, then fill absent columns with null. Across objects, two types agree only
  where `SchemaInferenceEngine.join` joins them.
- **Time.** The 15 s total is unchanged. About 200 small CSV or JSON objects fit; a Parquet object starts one child JVM each, so perhaps 10 to 15
  small files fit, after which the timeout message says to match fewer objects.

### What a refresh or run reads again (HEL-587)

A config's `refreshMode` says it. Absent or `same` (stored as absent): the configured object, or every matching object, is read again.
`newest` (only with `objectMatch`): exactly one object is read, the newest match. There is no schedule and no edit of the mode here: a config
edit is refused for these kinds, so the mode is chosen when the source is created.

- **The rule.** Newest is the latest time the object's content was written (GCS `timeCreated`, not `updated`, which also moves on a metadata
  change; S3 `LastModified`, which has one-second resolution). Of equal times, the key last in UTF-8 byte order. Time and not name, because
  names do not sort by date in general (`export-9` against `export-10`). Connection test, infer, create, refresh, preview, sample and run all
  pick by it.
- **Cases.** Uploading an old file again, or copying an object onto itself, makes it the newest (back-fill under another prefix). An S3
  multipart upload is timed at its start. Keys ending `/` and zero-byte objects never count, so an export that lands empty leaves the previous
  file as the newest. If the newest match has an unknown extension with no `format`, is over the size cap, is refused or changed after the
  listing, the read fails: the next-newest is never taken.
- **Bound.** The whole listing is examined. If the tenth page still names another, the read fails and asks for a narrower prefix (a newer file
  might be on a page not read); so does a counted match with no valid write time. The union's 200-object and 64 MiB bounds do not apply, and
  nothing is ever reported as "left out".
- **Which file was read.** `GET /api/sources/:id/preview` returns `newestObject` (`key`, `writtenAt`) to the source's owner. Error texts, run
  records, samples and logs do not name it.
- **Changing columns.** A run reads the newest file as it is; the source's stored schema follows at the next refresh. A step that names a
  column the new file lacks behaves as for any other source whose columns change (a select drops it silently).
- **Boundary with incremental sync.** Every read is a full reload that replaces. `newest` keeps no marker of what it read and appends nothing;
  files that land between two reads are never seen. `supportsIncremental` stays false. Append (HEL-428, HEL-606) is its own setting, not a third
  `refreshMode`, and must refuse a source with `newest`.

| Transport         | Files                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |
| ----------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `http`            | `RestApiConnectorDriver`, `RestRequestIssuer`, `RestRequestComposer`, `RestRetry`, `RestRateLimit`, `RestPagination`, `RestPagedFetch`, `PagingEarlyStop`, `RestResponseReads`, `RestRowEstimate`, `TemplateInterpolator`, `ConnectionTestFailure` (test deadline), `LargeReadGate` / `DefaultReadPools` / `ReadReservations`, `OpenWork`, `ReadTimeLimit`, `RestEphemeralReads`, and the SSRF guard and sender in `services/sources/` (`ContentSourceSupport`, `PinnedExchange`, `PinnedLane`, `PinnedPoolSettingsCache`) |
| `sql`             | `SqlConnectorDriver`, `SqlConnectionPool`, `SqlPoolRegistry`, `SqlPooledAccess`, `SqlQueryGate`, `ReadOnlySqlGuard` / `ReadOnlySqlLexer`, `SqlReadOnlyTxn`, `SqlReadCaps`, `SqlRowReader`, `SqlRowsClaim`, `SqlTls`, `SqlEgressSocketFactories`, `SqlConnectionProbe`, `SqlClaimedRead`, `SqlConnectDeadline`, `SqlOpenConnection`, `SqlHelperPool`, `SqlLoginPlugins`                                                                                                                                                     |
| `http` (BigQuery) | `BigQueryConnectorDriver`, `BigQueryReader`, `BigQueryTypes`, `ServiceAccountKey`                                                                                                                                                                                                                                                                                                                                                                                                                                          |
| `http` (Twitch)   | `TwitchConnectorDriver`, `TwitchReplies`, `TwitchMessages`; `services/twitch/`; `services/sources/SourceTwitchOps`                                                                                                                                                                                                                                                                                                                                                                                                         |
| `object_storage`  | `GcsConnectorDriver`, `GcsObjectStoreClient`, `GuardedObjectFetch`, `GoogleServiceAccountToken`, and the provider-neutral seam `ObjectStoreClient` / `ObjectStorageRead` (HEL-564); `S3ConnectorDriver`, `S3ObjectStoreClient`, `AwsSigV4`, `S3AccessKey`, `ObjectStorageDriverCore` (HEL-568); `services/sources/SourceGcsOps`, `SourceS3Ops`                                                                                                                                                                             |
| `file`            | uploads and URL fetches read in `services/sources/` (CSV, text, PDF, image); no `ConnectorDriver`                                                                                                                                                                                                                                                                                                                                                                                                                          |
| `push`            | the `webhook` kind: `api/routes/sources/WebhookIngestRoutes`, `services/sources/WebhookIngestService` and `WebhookPayloadReader`; nothing is fetched                                                                                                                                                                                                                                                                                                                                                                       |
| `manual`          | the `dataset` kind: rows typed in; nothing is fetched                                                                                                                                                                                                                                                                                                                                                                                                                                                                      |

Object storage (S3, GCS) will be the next transport. It is documented, not declared, until it exists.

**Brand** is `ConnectorBrand` in `ConnectorBrandRegistry.all`, served by `GET /api/connector-brands` and rendered as
a tile in the Add source picker. Eight generic brands ship, one per kind, with plain icons. A brand names the source
`kind` a tile creates and that kind's `transport` (the invariant test fails if they differ), its `authTypes`
(`ConnectorAuthType`), an icon (`BrandIcon.Generic(key)` or `BrandIcon.Logo(assetKey)`), an optional
`defaultBaseUrl`, and a `LogoUsage` record. A `Logo` requires `LogoUsage.Checked(guidelinesUrl, checkedOn, notes)`:
read the brand's published usage guidelines, link them, and date the check. The record never goes on the wire.

**Source** is everything above the connector: its config, its rows and the sync marker.

**SQL driver errors** (HEL-2256). SQL driver calls go through `SqlDriverCall`, so driver errors become an ordinary connection
failure.

**The SQL connection deadline** (HEL-2256). `SqlConnectorDriver.connect` opens every source connection, pooled or not, under one
`SqlConnectDeadline` covering the host lookup, TCP connect, TLS and login: 30 s for the pipeline engine's reads
(`SqlReadCaps.engine`), 15 s for everything else. At the limit a timer closes the attempt's sockets (`ConnectSockets.expire`), so
the driver returns on the calling thread. The lookup, and the LDAP SASL and Kerberos login steps (`SqlLoginPlugins`), do not wait
on those sockets; they are waited for on three separate bounded pools (`SqlHelperPool`). It sets no driver or socket timeout.
For a connection test the 15 s are one total that also covers its query and close. Otherwise the deadline covers opening a
connection only.

**Steps on an open SQL connection** (HEL-2264, `SqlOpenConnection`). Everything Helio runs on an open connection other than the
query and its fetches is a step with a 10 s limit (`SqlReadCaps.stepLimit`): session setup, closing the result and statement,
rollback, close, and the pool's reset on return; the reset on borrow gets 5 s, inside the limit for opening, after which a new
connection is used. A step that runs out of time has its connection's sockets closed (`kill`: raw close, then `abort`), so the
driver returns on the calling thread; a read that already has its rows keeps them. A query's cancel connection gets the same
10 s, all addresses and its login included. No step contains the query, which has the reader's own deadline, and no driver or
socket timeout is set.

## Where auth lives

`ConnectorAuthType` is the vocabulary: `none`, `bearer`, `api_key`, `basic`, `oauth2`, `service_account` (HEL-527, BigQuery
only), `access_key` (S3) and `oauth2_client_credentials`. For a Connector, `oauth2` is implemented for the `google_sheets` provider ONLY
(HEL-504; `config.oauthProvider`, any other provider is refused at create, update and read).
Its token is never stored on the connector: `RestConnectorResolver` asks a `ConnectorTokenSource` for the connector OWNER's
HEL-492 grant token on every read. A stored `oauth2` row with no provider fails the read
with a clear error.

The `twitch` kind (HEL-2257) is `oauth2` with no Connector: `services/twitch/` holds the user's own grant, refreshes it under a
database lease (one refresh at a time across instances) and validates it hourly, `TwitchConnectorDriver` reads with it, and every
request goes through `TwitchHttp` over `PinnedExchange`. Its texts are `TwitchMessages`; the flag is `twitchSource`.

`oauth2_client_credentials` (HEL-595, REST only) is a type of its own: its client secret IS a stored credential, and
`config.clientCredentials` (`tokenUrl`, `clientId`, `scope`, `clientAuth`) says where it goes. `services/oauth` fetches the
access token (`OAuthTokenClient`, over `PinnedExchange`) and keeps it in process memory only (`ClientCredentialsTokens`, one
entry per Connector and version of credential row plus settings); `ClientCredentialsTokenSource` is the domain seam. A read
whose cached token the API answers `401` is repeated once (`RestSignInRepeat`). Sign-in failures are the fixed
`OAuthTokenMessages`; nothing of the token URL's reply is shown or logged. The secret goes only where its owner sent it:
`ClientCredentialsRules` validates the shape, and changing the token URL, client id, another sign-in setting or the base
URL's origin takes the secret again (`ClientCredentialsConnectorOps`, `ConnectorSignInWrites`).

- REST: a stored `Connector` (`connectors` row). `ConnectorAuthShape` reads `config` (`authType` none | bearer |
  api_key | oauth2, `apiKeyName`, `apiKeyPlacement`, `oauthProvider`, `brand`, `defaultHeaders`, `implicit`); the secret is encrypted in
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
  A result is also refused, as a read limit (`422`), when more than 8 column names, or more than 8 sub-field names of one record
  at any depth, share one hash code (`BigQueryTypes.sameHashRefusal`, checked in `BigQueryHeldRows.useSchema` before any row is built); the column count is not bounded.
  A read also stops, as a read limit (`422`), once the rows it holds pass 192 MB in total, however many pages it took (HEL-2211,
  `SourceReadLimits.BigQueryReadBudgetBytes`, the SQL read's limit). Each page is converted as it arrives and each row is
  estimated from the raw reply (`BigQueryRowEstimate`), checked against the limit and charged to the shared rows pool BEFORE it is
  built (`BigQueryHeldRows`); preview, refresh and `/infer` take a rows claim like a run. At the deadline the held rows are dropped even
  while a request is still in flight. Measured in the change `bound-bigquery-read-total` (HEL-2211; its `measurements.md` moves to `openspec/changes/archive/` with the change).
  Pages are sized to stay under the 8 MiB page limit (HEL-2218, `BigQueryPageSize`): after a reply with rows, the next `maxResults` is the number
  of rows that fit half the page limit at the widest bytes-per-row of any reply so far (`PageResponse.bodyBytes` over the rows), at most the rows
  still wanted and 10,000; before one, at most 1,001 rows (the default row cap plus one), fewer in table mode when the top-level column count at
  64 B a cell says so (a default table read of 66 or more columns takes more than one request). A page still over the limit is refused as before,
  never retried or split. `BigQueryRowEstimate` follows the measured heap (`BigQueryReadHeapSpec`) at a `HeapMargin` of 1.10, guarded in CI by
  `BigQueryRowEstimateMarginSpec`; 50 columns of 8-character Latin-1 strings (or nulls) read 25,000 rows inside the 192 MB total, 9-character strings
  stop at 24,670 rows, numbers at 23,259 (`measurements.md` of the change `bigquery-page-size-from-row-width` has the figures).
- Same-hash names (HEL-2212): more than 8 different column names with one `String` hash code are refused (`SourceReadLimits.tooManySameHash`) by
  `JsonFlattener.detectMapPaths` (REST/JSON: 422 with `FlattenSameHashMessage`, over every level and every row, counting full dotted names of leaves only),
  by `SqlRowReader` (before the first row), by `CsvLimits.violation`/`headerViolation` (raw and trimmed header; CSV routes answer 413), `CsvObjectRows` and
  the run's CSV and `dataset` loads (a `SourceReadLimitException` naming the source). Code that holds names a source chose uses `DistinctNames`/`ColumnPositions`
  (`java.util` hashed collections), never `distinct` or a Scala `mutable` hashed collection.
- File kinds and `dataset`: none.

### The credential stays with its address (HEL-2274)

A REST Connector's stored credential belongs to the origin (scheme, host, effective port; `SecretDestination.sameOrigin`) it was
entered for. Moving to another origin means entering it again: `PATCH` refuses the move while a secret is bound, and
`PUT .../credential` takes the new `baseUrl` with the credential. A credential is only bound when the request names the address
it is for (`expectedBaseUrl`, `baseUrl`, or both), or when the address cannot have changed (create, and a pending Connector).
Both writes lock the row and decide on it
(`ConnectorAddressWrites`); any new write of `connectors.base_url` belongs there.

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

Row shaping from a response sits in the connector package: `RestRootSelector.bounded(json, rootSelector, rowShape, maxRows)`
is the row-shape seam. The in-unit run path calls it with the rows it was asked for; schema inference and the source
preview call `RestRootSelector.read(json, config)`, which picks the source's row cap; the paged path (through
`toRowsEither`) and the ephemeral infer use `rows`, the form with no row limit. A row-shape option has to go through
`bounded`, so its bounds are checked before a row is built (see "Row shape" under the Google Sheets notes below).
Nested-JSON flattening is not here: it is `domain/engine/JsonFlattener`.

## Parsing object bytes (HEL-578)

An object-storage connector (GCS, S3) turns the bytes of one stored object into rows with
`services/sources/formats/ObjectFormatParser.parse(bytes, explicitFormat, objectKey, caps)`: CSV, JSON, NDJSON and Parquet,
one JSON object per row, `Left(curated message)` for the fetch-error envelope (`CreateSourceEnvelope` forwards it unmodified).
The format is the explicit setting, else the key's extension (`.csv`, `.json`, `.ndjson`, `.jsonl`, `.parquet`). CSV is read by
the pipeline run's own loader (`domain/engine/CsvRowParser`) and refuses an unbalanced quote that the run path tolerates; row
objects do not keep column order.

Parquet is decoded in a short-lived child JVM (`ParquetChildProcess`), never in the server: its own heap, stack and off-heap
limits, a 10 s wall clock, an empty environment, one child at a time. A hostile file ends in a curated error and the server keeps
serving. That is why the container is 3 GiB (`docs/deployment.md`).

The caller contract (the layer cannot bound bytes its caller already holds):

- Refuse an object over `caps.maxBytes` before reading it.
- Read and parse inside `largeReadGate.withPermit(caps.maxBytes, <the system default read limit>)`, so one permit covers the
  object's bytes and the rows: a permit is only taken when the limit passed is above the default.
- `parse` blocks: up to 15 s for Parquet (the child's 10 s clock plus up to 5 s waiting for the one child slot), and the permit
  itself can take another 30 s first, so 45 s in all, which is over Pekko's 20 s request timeout. Call it on a blocking
  dispatcher, not an actor or a route thread.
- Register `ObjectFormatLimits.message` with `isLimitError` where a caller classifies limit errors.

## Sync marker

`SyncMarker` (`Since(Instant)` or `Cursor(String)`) is an optional trailing parameter, default none, on SPI `fetch`,
`fetchInUnit` and `fetchPooled`. The engine passes none. No driver uses it: a read with a marker sends the same
request or runs the same query as one without (`SyncMarkerRunPathSpec`). Incremental pulls (SQL and REST, the tickets after
HEL-606) read the marker from the source and fill it in without changing these signatures again. A webhook source in
`incremental` mode uses no marker: a push source resumes from nothing.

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

## Brand-aware create sites (HEL-514, built)

`AddSourceModal` resolves the selected brand once and passes it down: `RestApiForm` and `GoogleSheetsSourceForm` hand it
to `ConnectorSelectField` (a required `brand` prop; lists only connectors whose DERIVED brand is that brand, so a
pre-brand OAuth Sheets connector lists under Sheets and generic REST lists the rest), then `CreateConnectorModal` and
`InlineConnectorSetup` (pre-fill `defaultBaseUrl`, limit `ConnectorCredentialField` to the brand's auth types, write
`config.brand`). A brand with its own form is registered in `frontend/src/features/sources/ui/brandForms.ts`
(`BRAND_FORMS[brandId] = {Form, ownsFooter}`); `AddSourceModal` reads it before the by-kind chain.

**Stored brand (HEL-514, built).** `ConnectorAuthShape.brand` carries `config.brand` through the two sites that re-encode
`config` from the keys the shape knows (`ConnectorCompletionService`, `ImplicitConnectorConfig`), so a save does not drop
it; pre-brand rows read as `brand = None` and re-encode without a `brand` key (`ConnectorAuthShapeSpec`).
`ConnectorBrandRules` validates it in `ConnectorEntityService.create` (known brand, same kind, and for a brand with an
`oauthProvider` the matching `authType`/provider; a generic brand id is dropped, not stored), and `update` carries the
stored brand into a replacement `config` that omits it, exactly as it carries `implicit`.

## Worked example: Google Sheets (HEL-504 and HEL-514, built; a brand with a tile)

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

Background on the token, kept from before:

4. The user's Google token (HEL-492, built): `GoogleSheetsTokenProvider.accessTokenFor(userId)` returns a valid read-only
   access token, refreshing it when it expires within 60 s, or `NotConnected` / `ReauthorizationRequired` /
   `Unavailable`. The grant is per user (`google_sheets_grants`), not per connector, and is made through
   `POST /api/google-sheets/oauth/start`; its tokens are `connector_credentials` rows named `google-sheets:refresh` and
   `google-sheets:access`. The client-credentials sign-in (HEL-595) does not supply this token. A BigQuery source's
   service-account key (HEL-527) is also a `connector_credentials` row, named `bigquery:<sourceId>` (one per source, so
   the name is a prefix, not a fixed pair). A future credentials list route must filter those two names AND every
   `bigquery:` row out: none of them belongs to a Connector.

Flattening stays in `JsonFlattener`.

Retries, rate limits and timeouts come from the HTTP transport for free for a `rest_api` brand (not for `bigquery`, see
the transport section above).
