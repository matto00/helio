## Context

See proposal.md (Why) and ticket.md (owner rulings, restated criteria). Facts this design rests on (live tree, c7a0af5c9):
BigQuery (HEL-527) is the per-source service-account precedent: `ServiceAccountKey.parse` (pinned token endpoint),
`scopedCredentials`/`accessToken` in `BigQueryConnectorDriver`, key stored in one `connector_credentials` row
`bigquery:<sourceId>` via `DataSourceWriteOps.insertWithCredential` (prefix hard-coded), deleted by
`deleteBigQueryCredential` and `WorkspaceTeardownRepository` (kind hard-coded). `ObjectFormatParser.parse` (HEL-578)
has no production caller yet; its caller contract is in `domain/connectors/README.md` ("Parsing object bytes").
`RestRequestIssuer.issuePage` returns parsed JSON only; `ContentSourceSupport.fetchUrl` returns bytes but takes no
headers. `GcsFileSystem.fromEnv` is the only `StorageOptions` use (ADC), reached only when `HELIO_UPLOADS_BACKEND=gcs`.
`googleSheets` gates reads at one seam (its token source); a `gcs` kind has no such seam, so its read gate goes in
the driver. `data_sources_source_type_check` (V167) lists kinds, so a new kind needs a migration.

## Goals / Non-Goals

Goals: an object-storage seam S3 reuses unchanged; ambient credentials unreachable by construction, not by
convention. Non-goals: an SDK client, multi-object reads, any write call, new parse code, an MCP create tool.

## Decisions

**D1 Kind and transport.** Kind `gcs` (bare, like `bigquery`); new `ConnectorTransport.ObjectStorage` (`object_storage`),
added to the frontend union and the README table. `GcsConnectorDriver.metadata` (companion `val`, literal kind string):
`authKind = service_account`, required fields `bucket`, `objectKey`, `serviceAccountKey` (secret). Alternative (ride
`http` like BigQuery) rejected: the README already names object storage as the next transport and S3 is not HTTP-JSON.

**D2 Object-storage seam.** `ObjectStoreClient` trait in `domain/connectors`: `open(owner, loc)` authenticates once
(GCS: one key decrypt + one token exchange) and returns a session whose `stat()` gives size and a version token (GCS
generation, later S3 ETag) and whose `read(stat, maxBytes)` gives bytes, both reusing that one token. One shared
`ObjectStorageRead` does everything that is not vendor-specific, in this order: resolve the format
(`ObjectFormat.resolve`, fail before any request), open, stat, refuse `size > caps.maxBytes` unread (GCS `size` is a
JSON string: parsed strictly; missing or non-numeric is a refusal, never "read anyway"), take
`LargeReadGate.shared.withPermit(caps.maxBytes, systemDefault)`, read bounded at `maxBytes` for that version, parse
with `ObjectFormatParser.parse` inside `Future(blocking { ... })` (BigQuery's `accessToken` idiom; no named blocking
dispatcher exists), cut to the row cap, charge `SourceRowsPool.shared` like BigQuery. "Test connection" is open + stat
only (proves key, permission and existence; no media read). S3 adds a client
and a config; it reuses this reader, the credential plumbing (D5) and the flag pattern (D7).

**D3 GCS client over the JSON API through the egress guard, not the SDK.** Requests: metadata
`GET https://storage.googleapis.com/storage/v1/b/{bucket}/o/{key}?fields=size,generation` and media
`...?alt=media&generation={g}` (the version the size check saw). `{key}` percent-encodes every byte outside RFC 3986
unreserved (so `/` is `%2F`). Bytes come from a new small guarded byte fetch in `domain/connectors`
(`GuardedObjectFetch`): `ContentSourceSupport.validateAndResolve` + `pinnedPoolSettings`, explicit 2xx check, headers
allowed, `entity.toStrict(timeout, maxBytes)` so a declared or streamed body over the cap fails while reading
(`RestResponseReads` documents both cases), non-2xx bodies discarded unread. The GCS client takes BigQuery's test seams (an overridable base URL plus the
`resolveHost`/`isBlocked` hooks), so specs 4.2/4.3 run the real client against a loopback stub. Alternatives: `google-cloud-storage`
(`StorageOptions` falls back to ADC/project discovery and bypasses the egress guard: rejected); widening `issuePage`
to bytes (touches every REST read: rejected).

**D4 Token: the user's key only.** Extract BigQuery's `scopedCredentials` + `accessToken` into
`GoogleServiceAccountToken(scope)` (behaviour-preserving: every BigQuery spec passes unchanged; BigQuery keeps
`accessToken`/`tokenTransport` as overridable seams and `scopedCredentials` as a delegate). GCS scope
`https://www.googleapis.com/auth/devstorage.read_only`. The key is loaded with `credentialRepo.decryptForUse(credId,
ownerId)` then `ServiceAccountKey.parse`; any `Left` ends the read with a curated message. Nothing in the gcs/object
storage code names `GoogleCredentials.getApplicationDefault`, `fromStream`, `StorageOptions`, `ComputeEngineCredentials`
or `infrastructure.storage`. Proof (C3), each shown failable by a named mutation:
(a) behavioural, ambient credentials made observable: a local recording HTTP stub (loopback, test-only) stands in for
both Google's token endpoint and the metadata server. The ambient key file (named by `GOOGLE_APPLICATION_CREDENTIALS`
through the existing env-mutation helper) is a valid fake key whose `token_uri` is that stub, and the metadata host is
pointed at it (`GCE_METADATA_HOST`; the env-mutation helper is copied into a new test helper, not extracted from
`GcsFileSystemSpec`, which stays unedited), so any ADC or metadata fallback lands on the stub instead of the network. With the
stored key missing, undecryptable or malformed, the read is refused and the stub records zero requests. Mutation: a
`GoogleCredentials.getApplicationDefault()` fallback in the key-load path; the spec goes red (the stub records the
ambient key's JWT). Positive check: with a valid stored key, the token request recorded by the injected transport is
a JWT whose `iss` is the stored key's `client_email`, never the ambient key's. (b) a source-scan guard over the new
files for the names above, red under a mutation that adds one. If google-auth cannot be redirected as described,
the executor reports that before claiming (a), never substitutes a weaker test silently.

**D5 Credential plumbing, generalised once.** `insertWithCredential` takes the name prefix (`bigquery`, `gcs`).
`delete` and the tagged teardown read a credential id from a small per-kind map (`bigquery` → `BigQueryConfigCodec`,
`gcs` → `GcsConfigCodec`) instead of a `bigquery` literal. Config stores `bucket`, `objectKey`, `format`, `rowCap`,
`credentialId`, `clientEmail`. Response payload: `serviceAccountKey` never, `clientEmail`, `hasServiceAccountKey: true`,
via `HasSecrets`/`SecretRedaction` like `BigQuerySourcePayloads`. Config edit is refused like BigQuery ("create a new
source"), after the flag check; the flag check sits only on the config branch, so rename stays allowed when off.

**D6 Limits and deadline.** Caps `ObjectFormatLimits.Caps.Default`; row cap = source `rowCap` (default 1,000, same
validation as BigQuery). One 15 s total deadline over token, stat, permit wait, read and parse, below Pekko's 20 s
request timeout (`application.conf`), so a slow create still answers with the fetch-error envelope. Not BigQuery's
30 s: a create past 20 s would get the server's 503 instead. Deadline and permit, each with a red-capable test:
(a) the deadline wraps `withPermit` from outside; the permit stays held until stat/read/parse actually return (the
caller stops waiting, the work does not stop), so the shared large-read budget is never over-granted; (b) a read that
gets its permit after the deadline has passed returns the timeout at once and makes no media request (an `ended`
check like `BigQueryReader.scala:63`; mutation: drop the check, the stub records a media GET); (c) at the deadline
only the rows charged to the rows pool are released; the bytes and an in-flight parse are released when the parse
returns, still under the permit. `ObjectFormatLimits.message` and the GCS off message are registered in
`SourceReadLimits.isLimitError`. `EnginePreReadOps`, `SourceReadLimits.rowCap`, `PipelineCostEstimator.RemoteKinds`
and `SourceSampleService.isLive` gain `gcs` arms mirroring BigQuery.

**D7 Flag `gcsSource`.** Declared in `FeatureFlags` (off for every tier), `all` updated, plus `GcsSourceOffMessage`
and `AuthRefusal.GcsSourceOff` (code `FEATURE_OFF`). Readiness: storing a key needs connector-secret encryption
(without it create is a 500, as `SourceBigQueryOps` shows), so `FeatureFlagWiring` adds `gcsSource` readiness on
`CONNECTOR_MASTER_KEY` and `CONNECTOR_MASTER_KEY_ID` (names only in the WARN, never values; checked by presence like
the Sheets settings). Gates: brand `feature = Some(GcsSource)`; frontend
`BRAND_FORMS.gcs = {Form: GcsSourceForm, ownsFooter: true, feature: "gcsSource"}` (widen `BrandFormProps` from the
Sheets props type to a shared one; make the brand-branch name placeholder brand-aware); `createGcs`/`inferGcs`/`testGcs`
`featureGate.require` first; config edit flag check first; reads: the driver takes an owner gate
(`FeatureGate.decide(GcsSource, ownerId)`, fails closed, `None` = curated unavailable) checked before the key is read.
A driver built without a gate refuses every read. Fixtures `me-*.json`, `brands.json`, `brands-off.json` updated;
`FALLBACK_CONNECTOR_BRANDS` omits `gcs` like Sheets. e2e backend flag list adds `gcsSource=owner` for the tile spec.

**D8 Errors.** Fixed messages: object not found (404), permission denied for this object (401/403), token exchange
failed (key rejected), timed out, plus the parse layer's own curated texts. Upstream bodies, tokens and keys never
reach a message or a log line (log the exception class and status only, like BigQuery).

**D9 Formats.** All four ship if wiring `ObjectFormatParser` needs no change under `services/sources/formats/` (C2). If
any format needs parse-layer code, it is refused at create with a curated message and the change says which shipped.

**D10 Brand.** Generic icon, `LogoUsage.NoThirdPartyMark` (brand-check.md: Google product icons need an approval
form). New generic key `cloud` (lucide `Cloud`) in `brandIcons.tsx`. Order: after the 8 kind brands, before Sheets.

**D11 Frontend.** `gcsSourceConfig.ts` types; `dataSource.ts` is at 399 lines, so the source-interface additions move
it under 400 by splitting in this PR. Service + thunks in their own files (`sourcesSlice.ts` is 350). `GcsSourceForm`
(bucket, object path, optional format select, row cap, key textarea, Test connection), `labelForKind`,
`SourceListTable` (location `gs://bucket/key`), `SourceDetailPanel`, `SOURCES_ROUTE_KINDS`, `TestConnectionAffordance`.
`AddSourceModal.tsx` (386) gains nothing beyond what `BRAND_FORMS` needs; any file passing ~400 is split here.

**D12 MCP.** No create tool, so no MCP change: `credentialDenylist.ts` only rejects named create-tool inputs and
`CredentialSurfaceEnumerationSpec` enumerates input surfaces (skeptic-design-1 checked both). MCP get/list tools relay
the backend response, so the red-first MCP proof is on that response: a spec renders a stored `gcs` source through
the exact payload the MCP read tools receive (`GET /api/sources/:id`, list) and asserts no key material.

**D13 Contracts for the new transport.** `schemas/sources/connector-brand-response.schema.json` transport enum adds
`object_storage`, plus a test validating `shared-test-fixtures/connector-brands/brands.json` against that schema (none
exists today, so the enum drift would pass unseen). `ConnectorBrandRegistry`'s header comment is updated (a flagged
kind brand now sits between the kind brands and Sheets). Spec deltas: connector-registry, connector-spi, connector-brands.

## Risks / Trade-offs

- [Parquet worst case 45 s (HEL-578) exceeds the 15 s deadline] → a slow Parquet read or a long permit wait ends in a
  curated timeout envelope, never a 503; the user can retry, and the limit is documented in the README.
- [Token exchange runs on google-auth's transport, outside the egress guard] → same as BigQuery: the endpoint is pinned
  to Google's constant, never taken from the key.
- [Hard-coded `bigquery` sites missed] → executor greps every `BigQuerySource`/`DataSourceKind.BigQuery` use and gives
  each a `gcs` decision; sites with a `case _` fallback get a test.
- [Shared code with BigQuery] → D4/D5 extractions are behaviour-preserving; BigQuery specs run unchanged as the guard.

## Migration Plan

V168 (reserved by the driver; re-check `git ls-tree origin/main` before merge): drop and re-add
`data_sources_source_type_check` with V167's exact list plus `'gcs'`:
`('rest_api','csv','dataset','sql','text','pdf','image','bigquery','gcs')`. Tested by running the real Flyway chain
on the lane DB and a spec inserting a `gcs` row. Rollback: delete `gcs` rows, re-add V167's constraint.

## Planner Notes

Self-approved: kind name `gcs`; new transport; JSON API over the SDK; no MCP create tool; config not editable
(BigQuery precedent); readiness on the connector master key (skeptic-design-1 item 4); 15 s deadline (item 3);
test connection = metadata only. Driver-approved: V168, restated scope. Round-1 skeptic revisions: D2, D4(a), D6, D7,
D12, D13, Risks, and the connector-registry/connector-spi/gcs-source-connector spec deltas.
