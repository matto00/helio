## Context

See proposal.md and ticket.md (owner rulings, restated criteria). Facts this design rests on (live tree, cb5ad3115):
HEL-564 built the object-storage seam: `ObjectStoreClient`/`ObjectStoreSession` (`open`, `stat`, `read(stat, maxBytes)`),
`ObjectStorageRead` (format resolve, open, stat, refuse over cap unread, `LargeReadGate` permit, bounded read, parse in
`Future(blocking)`), and `GuardedObjectFetch.get` (egress guard, pinned address, 2xx only, 3xx never followed, non-2xx
body discarded, `toStrict(timeout, maxBytes)`). `GcsObjectStoreClient` avoids the vendor SDK on purpose (ambient
credentials, outside the egress guard). `GuardedObjectFetch.get` returns body bytes only, no response headers.
Credential plumbing is already per-kind: `insertWithCredential(..., kind)`, `SourceCredentialLinks` map
(`bigquery`, `gcs`). Flag pattern: `FeatureFlags.GcsSource`, `AuthRefusal.GcsSourceOff`, readiness in
`FeatureFlagWiring` on `CONNECTOR_MASTER_KEY`/`_ID`, driver-level owner gate. No AWS SDK in `backend/build.sbt`.

## Goals / Non-Goals

Goals: S3 as a client plus a config on the HEL-564 seam; ambient AWS credentials unreachable by construction and
proven so. Non-goals: the AWS SDK, role/STS/session-token auth, prefix or multi-object reads, any write or list call.

## Decisions

**D1 Kind, transport, auth.** Kind `s3` (bare, like `gcs`). Transport `ConnectorTransport.ObjectStorage`. New
`ConnectorAuthType.AccessKey("access_key", implemented = true)`, used only by `s3`; added to `all`, the frontend auth
union and `schemas/sources/connector-brand-response.schema.json`. `S3ConnectorDriver.metadata` (companion `val`):
required fields `bucket`, `objectKey`, `region`, `accessKeyId` (secret), `secretAccessKey` (secret).

**D2 Seam reuse, no fork.** `S3ObjectStoreClient extends ObjectStoreClient`; version = the ETag. `ObjectStorageRead`
and `ObjectStoreClient.scala` are NOT edited. Where `GcsConnectorDriver` holds vendor-neutral code S3 also needs
(deadline, owner gate, rows-pool charge, `fetchInUnit`/`inferSchema*`/`test*` shapes), the executor extracts it once
into a shared object-storage driver helper, behaviour-preserving, with every GCS spec passing UNEDITED as the guard
(one exception: the helper is added to `GcsNoAmbientCredentialsSpec`'s scanned file list, an additive entry);
copying that code into an S3 driver is a fork and is refused at review. If an extraction would change any GCS
behaviour, stop and escalate instead.

**D3 `GuardedObjectFetch.head` (additive).** S3 reports size and ETag only in `HEAD` response headers. Add
`head(url, rawTarget, headers): Future[Either[Failure, HeadResult]]`, `HeadResult(declaredSize: Option[Long],
etag: Option[String])`, same guard, pin, 2xx check and `Failure` values as `get` (deadline: D3a). Pekko 1.1.0 (skeptic-design-1, CR1) folds
a HEAD with `Content-Length: 0`, with none, and with a non-numeric one into an empty entity whose
`contentLengthOption` is `Some(0)`. So `declaredSize` is `Some(n)` ONLY for `HttpEntity.Default(_, n, _)` (n > 0);
an empty entity, or a raw `content-length` left in `headers` (a malformed value), is `None`. Decision: `None` is
refused with `BadSizeMessage`, so a zero-byte object is refused too (it holds no rows, and an absent size cannot be
told from 0). Rejected: ListObjectsV2 (needs `s3:ListBucket`, prefix-matches other keys); GetObjectAttributes (extra
permission, unsupported on R2/MinIO); `Range: bytes=0-0` GET (still needs headers, costs a GET).

**D3a One request deadline, really aborted (security finding on 45615bcc5, 2026-12-23; supersedes "no timeout
parameter" in D3).** `endpoint` makes the host user-controlled, and `get`'s `timeout` covered only `toStrict` while
`head` had none, so a host that accepts and never answers could hold a shared large-read permit past the read's
deadline. Both `get` and `head` take one `timeout` covering connect, TLS, response headers and body. When it passes:
the caller gets the existing typed failure (`Unreachable`), so `ObjectStorageRead` returns and the permit is released,
and the connection itself is torn down (a kill switch or equivalent on the connection flow), so no late byte is
buffered and no pooled connection stays busy; a timer raced against the future is not enough. A read that ends after
the total deadline reports the driver's timeout message, never a racing "could not be reached". The guard and the
pinned address are unchanged. GCS gets the same bound; its other behaviour and its specs are unchanged. Proof:
proofs.md P6.
Measured on the pre-fix code (red-run/probe-deadline.txt): connecting-timeout 10 s, client and pool idle-timeout 30 s,
pool max-retries 5; a silent host failed GET and HEAD only after 183.8 s (6 attempts) with the permit held 184-190 s
although the driver had answered at 3.1 s; trickled headers never ended. So: one connection per request (no pool, hence
no retry) with a kill switch on the pinned transport.
The result comes from the aborted stream ending, not from the timer (a 5 s last resort bounds a stream that does not
end). D6 (a) is restated by a driver ruling of 2026-12-23 (coordinator session, not the owner): only work that cannot
be aborted (a parse, a client that does not return) keeps the permit past the deadline.

**D4 SigV4 signer, hand-rolled.** `AwsSigV4` (pure, `domain/connectors`), inputs: method, host (with the port when it
is not the scheme default), canonical URI, canonical query, headers to sign, the signed-header list, payload hash,
region, service, time, key. Production caller fixes service `s3`, empty query, signed headers
`host;x-amz-content-sha256;x-amz-date`, payload hash = SHA-256 of the empty body (sent in `x-amz-content-sha256` AND
as the canonical request's last line). Canonical URI: each key segment UTF-8 percent-encoded once (RFC 3986
unreserved kept, so space -> `%20`, `+` -> `%2B`, `%` -> `%25`, `~` kept), `/` separators kept, no normalisation.
`Authorization` is sent as a raw header, byte-exact `AWS4-HMAC-SHA256 Credential=<id>/<date>/<region>/s3/aws4_request,
SignedHeaders=<list>, Signature=<64 hex>` (never Pekko's modelled `GenericHttpCredentials`, which may quote values).
Clock injected. Known-answer vectors, both re-derived by the orchestrator and the skeptic with node crypto: get-vanilla
(service-generic) and AWS's S3 GetObject example (the S3 oracle); values in proofs.md P1. Secrets: `S3AccessKey`,
the signer's result and the client session override `toString`; the signer logs nothing (leak proof: proofs.md P4).

**D5 Addressing and the wire target.** No endpoint: `https://{bucket}.s3.{region}.amazonaws.com/{key}` when the
bucket has no `.`, else path-style `https://s3.{region}.amazonaws.com/{bucket}/{key}` (TLS wildcard certs do not cover
dotted names). With `endpoint`: always path-style `{endpoint}/{bucket}/{key}`. Pekko's `Uri` parse collapses `.`/`..`
segments (also `%2E`) and re-renders `%2B` as `+` (CR2), so the request sent would not be the request signed. Fix:
the client builds the canonical path itself and sends it verbatim in a `Raw-Request-URI` header (honoured by the
request renderer); the full URL still goes to the egress guard for scheme/host/address checks and pinning. Keys with a
`.` or `..` segment are refused at validation (S3-compatible stores disagree on them); `//`, `~`, space, `+`, `%` and
UTF-8 are allowed and proven on the wire (proofs.md P2). Host (skeptic-design-2 CR1): Pekko sets `Host` from its own
URL parse, which lowercases the host and drops a default port. So the endpoint host is lowercased (and a default
`:443` dropped) at validation and stored canonical, and the signed `host` is computed from Pekko's own parse of the
final URL (`Uri(url).authority`, the same value the renderer sends), never from the raw input string. Unit cases:
an uppercase endpoint host, `:443`, `:9443`; mutation shown red: sign the raw input host. The client takes an overridable base and the
`resolveHost`/`isBlocked` hooks (GCS precedent); the URL builder (virtual-hosted, dotted path-style, endpoint
path-style, https-only endpoint validation) is unit-tested on its own, since the loopback stub base bypasses it.

**D6 Credentials.** Validation (spec) before anything is stored. One `connector_credentials` row `s3:<sourceId>`
holding `{"accessKeyId":...,"secretAccessKey":...}`, read back with `decryptForUse(credId, ownerId)` and parsed
strictly (`S3AccessKey.parse`); any `Left` ends the read before any request. `SourceCredentialLinks` adds
`s3 -> S3ConfigCodec`. Config stores `bucket`, `objectKey`, `region`, `endpoint`, `format`, `rowCap`, `credentialId`.
Response payload: no key id, no secret, `hasAccessKey: true`, via `HasSecrets`/`SecretRedaction`. Config edit refused
like `gcs` ("create a new source"), after the flag check; rename allowed when off.

**D7 Requests.** `stat`: signed `HEAD`; `declaredSize` `None` (D3) or no ETag -> the D10 empty/unsized text. `read`: signed
`GET` with `If-Match: <etag>` (unsigned header), bounded at `maxBytes`; `412` -> curated "changed" text. `HEAD`/`GET`
only; no SDK means no credential provider, chain or env read anywhere on the path.

**D8 Ambient-credential proof (owner, C3, C8).** Behavioural spec with ambient AWS credentials present (env vars, a
shared credentials file, metadata endpoints on the loopback stub) and stored keys missing, undecryptable or
malformed: the read is refused and the stub records zero requests. Positive: with valid stored keys every recorded
`Credential=` carries the stored id. Because there is no SDK, nothing on the path reads the file or the metadata
endpoints, so each leg gets its OWN mutation in the real key-load path, shown red, with the assertion that turns red
recorded; there is no positive control like GCS's ADC test, because no code path that honours ambient AWS
credentials exists to point at. Plus a source-scan guard over an explicit file list. Details: proofs.md P3.

**D9 Flag `s3Source`.** `FeatureFlags.S3Source` (off for every tier), `all` updated, `S3SourceOffMessage`,
`AuthRefusal.S3SourceOff` (`FEATURE_OFF`), readiness on `CONNECTOR_MASTER_KEY`/`_ID`. Gates: brand `feature`;
`BRAND_FORMS.s3` with `feature: "s3Source"`; create/infer/test `featureGate.require` first; config edit flag first;
reads: driver owner gate before key decrypt (driver without a gate refuses every read). `isLimitError` registers the
off message. Fixtures `me-*.json`, `brands.json`, `brands-off.json`; `FALLBACK_CONNECTOR_BRANDS` omits `s3`. The e2e
backend flag list adds `s3Source=owner` next to `gcsSource=owner`.

**D10 Errors and limits.** Same deadline (15 s total, under Pekko's 20 s), permit and rows-pool semantics as GCS D6,
by reuse (D2). Fixed messages: not found (404), access refused (401/403: S3 uses 403 for both missing permission and a
rejected signature), 3xx ("check the bucket's region"), 400 ("S3 refused the request: check the region and bucket"),
other 4xx/5xx ("S3 returned an error (HTTP n)"), empty or unsized object (S3 client's own text "The object is empty
or its size could not be read"; `ObjectStorageRead.BadSizeMessage` stays unedited), changed (412), blocked
endpoint, unreachable, timeout, plus the parse layer's own texts. No key, signature, URL or upstream body in any
message or log line. Kind arms gain `s3` next to `gcs`: `EnginePreReadOps`, `EngineSourceLoadOps`,
`SourceReadLimits` (`rowCap`, `isLimitError`; 393 lines, split if it passes ~400), `PipelineCostEstimator.RemoteKinds`,
`SourceSampleService.isLive`, rename/projection, `SourcePreviewRoutes` (infer/test dispatch), `SchemaShells`,
`DataSourceWriteOps`, `DataSourceRepository`, `ApiRoutesPipelineWiring` (driver + owner gate); full list proofs.md P5.

**D11 Formats.** All four ship through `ObjectStorageRead` if no parse-layer code changes (C2); else refuse at create.

**D12 Brand.** Generic icon `hard-drive` (lucide `HardDrive`), label "Amazon S3", `LogoUsage.NoThirdPartyMark`,
after `gcs`, before `google_sheets` (brand-check.md).

**D13 Frontend.** `s3SourceConfig.ts` types; `dataSourceServiceS3.ts`; thunks in their own file; `S3SourceForm`
(bucket, object path, region, optional endpoint, access key id, secret as a password input never prefilled, optional
format, row cap, Test connection), reusing any GcsSourceForm part that can be shared without changing GCS behaviour;
`labelForKind`, `SourceListTable` (`s3://bucket/key`), `SourceDetailPanel` (379 lines: split if it passes ~400),
`SOURCES_ROUTE_KINDS`, `TestConnectionAffordance`. Every file this PR creates or grows past ~400 lines is split here.

**D14 MCP and contracts.** No MCP create tool, so no MCP input change (as HEL-564 D12). Red-first proof on the
responses MCP read tools relay (`GET /api/sources/:id`, list). Schemas: `s3-source-response.schema.json`, the
`data-source.schema.json` arm, the auth enum. API-contract skill and docs/feature-flags.md updated.

## Risks / Trade-offs

- [Hand-rolled SigV4 is security-sensitive] -> pure function, two external vectors, and a signature-VERIFYING stub
  that recomputes SigV4 from the raw request target and Host and answers 403 on a mismatch (proofs.md P2); small
  surface (HEAD/GET, empty payload, no query).
- [Path-style deprecation on AWS] -> used only for dotted buckets and custom endpoints; virtual-hosted otherwise.
- [Overlap with HEL-2238] -> `SourceService.scala` (one `s3` field + `SourceS3Ops` mixin), `DataSourceRepository.scala`
  (an `s3` arm next to gcs at :96/:153; HEL-2238 edits :26/:182) and `FeatureFlagSheetsRoutesSpec.scala:57-66` (the
  exact flag map; HEL-2238 edits it too). Hunks are disjoint; `CreateSourceEnvelope` is called, never edited.
- [Shared GCS code] -> any extraction is behaviour-preserving with GCS specs unedited, except one additive entry:
  the extracted helper joins `GcsNoAmbientCredentialsSpec`'s scanned file list, so the GCS guard does not shrink.
- [Zero-byte objects refused] -> honest consequence of D3; the message says the size could not be read.

## Migration Plan

V169 (reserved by the driver; re-check `git ls-tree origin/main` before merge): drop and re-add
`data_sources_source_type_check` with V168's exact list plus `'s3'`:
`('rest_api','csv','dataset','sql','text','pdf','image','bigquery','gcs','s3')`. Tested on the real Flyway chain on
the lane DB plus a spec inserting an `s3` row. Rollback: delete `s3` rows, re-add V168's constraint.

## Planner Notes

Self-approved: kind `s3`; no SDK (seam precedent; no credential chain exists); additive `head`; `access_key` auth;
virtual-hosted addressing with path-style fallback; no session token; test connection = HEAD only. Owner-ruled: auth,
flag, brand. Driver claims corrected: "static credentials provider" (no SDK); "companion DataType" (gone).
Skeptic revisions: round 1 CR1-CR8 (D3-D5, D7, D8, D10, Risks, proofs.md, s3 spec, tasks); round 2 CR1 host (D5,
spec, P1), CR2 the one GCS-spec exception (D2, Risks, C6, 2.6, P3), notes in D10/P1-P4. Prefix: HEL-583, HEL-587;
"seven kinds" title kept (openspec refuses a MODIFIED block that drops an existing scenario name).
