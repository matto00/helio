## Context

See proposal.md (Why). Owner rulings (escalation HEL-527-1797619667741-d6191e): all-in-one scope; Google's auth
library as a direct dependency; a fixed 1 GiB billing cap. The ticket's file list predates HEL-2181; where it and
`domain/connectors/README.md` disagree, the README wins. The ticket says "no DB migration"; that is wrong:
`data_sources_source_type_check` (V106) lists the allowed kinds, so V167 must add `bigquery`. Google API facts below
cite `.concertino/runs/HEL-527/evidence/bigquery-discovery-excerpt.json` (main checkout; the v2 discovery document,
revision 20261203, fetched 2026-12-18). Every stub response is built from that excerpt's field names.

## Goals / Non-Goals

Goals: one new kind on the `http` transport, reusing the sql kind's create/read/claim seams, with the key encrypted
at rest. Non-goals: see proposal.md. Config edit stays refused for `bigquery` (explicit case, clear 400).

## Decisions

**D1 Transport: `http`, own driver.** `BigQueryConnectorDriver` (companion `metadata`, `transport = Http`, kind
`bigquery`, `authKind = "service_account"`) in `domain/connectors/`, built with an `ActorSystem` and the
`ConnectorCredentialRepository`. API calls go through the http transport's guarded client (`RestRequestIssuer`, or its
`guardedPoolSettings` with `Http().singleRequest`; SSRF guard kept). Paths from the excerpt, under root
`https://bigquery.googleapis.com/bigquery/v2/`: `POST projects/{p}/queries`, `GET projects/{p}/queries/{jobId}`
(with `location`, `pageToken`, `maxResults`, `timeoutMs`), `GET projects/{p}/datasets/{d}/tables/{t}`,
`GET .../tables/{t}/data`. `protected def apiBase` is the override hook (stub via `Http().newServerAt("127.0.0.1", 0)`
and `isBlocked = (_, _) => false`, as `DefaultReadStub` does). Rejected: a new `warehouse` transport (one member).

**D2 Auth: google-auth-library-oauth2-http, direct, token endpoint pinned.** `build.sbt` declares
`"com.google.auth" % "google-auth-library-oauth2-http" % "1.27.0"` (the cached jar; task 1.1's classpath diff is the
proof and corrects the version if it differs; the artifact set must be identical). Credentials are built with
`ServiceAccountCredentials.newBuilder()` from the validated fields only (`client_email`, `private_key` parsed as
PKCS#8 with `java.security.KeyFactory` (RSA), `private_key_id`, `project_id`), with `setTokenServerUri(
https://oauth2.googleapis.com/token)` and scopes `Set("https://www.googleapis.com/auth/cloud-platform.read-only")`.
Never `fromStream` on the raw key: it honours the key's `token_uri` and `universe_domain`, an SSRF outside the guard.
Scope: the discovery document lists `bigquery`, `cloud-platform` and `cloud-platform.read-only` for all four methods
and does not declare `bigquery.readonly` at all (the HTML reference lists it; the two disagree), so the only read-only
scope both sources accept is `cloud-platform.read-only`. The service account's IAM roles stay the real boundary.
`refreshAccessToken()` blocks, so it runs on the blocking dispatcher; it counts against the 30 s read deadline.
Second override hook (owner-accepted): `protected def accessToken(key): Future[Either[String, String]]`. A pure
`scopedCredentials(key)` is unit-tested for the scope set and token URI without a network call. Every google-auth
exception (token refusal, PKCS#8 parse, IO) maps to curated text keyed on the exception type or Google's error code,
never `getMessage`. No token cache (one token per read).

**D3 Source-to-credential link.** Domain `BigQuerySourceConfig(projectId, dataset, table, query, location, rowCap,
credentialId: ConnectorCredentialId, clientEmail)`. The create payload carries a write-only `serviceAccountKey`
(`HasSecrets` `SecretField`); stored and response payloads carry `clientEmail` and `hasServiceAccountKey`, never the
key or `credentialId` on the wire.
- Create: new `DataSourceRepository.insertWithCredential(source, userId, keyJson)` composing
  `ConnectorCredentialRepository.insertAction(userId, "bigquery:<sourceId>", keyJson)` and `insertRowAction` in one
  `withUserContext(...).transactionally` (`insertRowAction` is `private[sources]`, so this lives in persistence). A
  missing master key fails the create through the existing `ConnectorCredentialEncryptionFailed` mapping.
- Read: `decryptForUse(credentialId, source.ownerId)` per read, as `RestConnectorResolver.credentialFor` does; a shared
  viewer's run decrypts with the owner's id.
- Delete: `DataSourceWriteOps.delete` (l.71-87) adds `deleteAction(credentialId)` to its transaction after
  `owned.delete`, only when a row was deleted and the row is `bigquery`. `InlineSourceCleanup` is untouched (bigquery is
  never an inline root; it deletes through `DataSourceService.delete` anyway). User deletion: both tables cascade (V92).
  Task 3.3 enumerates every other path that removes `data_sources` rows (git grep) and either shows it is the user
  cascade or adds the credential delete; a test asserts no orphan row after a source delete.
- Rejected: an FK column (`ON DELETE RESTRICT` fights the user-delete cascade) and an AFTER DELETE trigger (RLS on
  `connector_credentials` never runs in dev/CI, see MISTAKES.md, so a trigger's behaviour there is unproven).
- Credential name prefix `bigquery:` is reserved; the README note on filtering `google-sheets:*` extends to it.

**D4 Read-only, two layers; layer 2 is authoritative.** (1) `ReadOnlySqlGuard.check(query, "bigquery")` before any
HTTP call, mapped to the mysql scanner set. Already refused there: MERGE, DECLARE, BEGIN, EXECUTE (leading-denied) and
CALL (non-postgres); the one new keyword is `EXPORT`. The mysql lexer is not GoogleSQL: `--` without a following
space, triple-quoted and `r'..'`/`b'..'` literals lex differently, so layer 1 can be masked. (2) The dry run's
`QueryResponse.statementType` (excerpt: top-level, "Output only. The type of query statement, if valid") must equal
`SELECT`; absent or anything else refuses with "BigQuery did not confirm a read-only SELECT". No read-scope fallback
exists (`jobs.insert`, whose `JobStatistics2` also carries it, needs write scopes), so fail-closed is the design; a
live miss shows as that exact message. A test passes a GoogleSQL-divergent query through layer 1 and shows layer 2
refusing it. Known limitation (documented): `oldKeywordCheck` refuses identifiers containing a whole-word `delete`,
`update` or `create` (e.g. `` `p.update-logs.t` ``). Table mode builds no SQL; dataset/table names are validated
against `^[A-Za-z0-9_]{1,1024}$` and `^[A-Za-z0-9_\-$ ]{1,1024}$` and percent-encoded into the path.

**D5 Billing and rows.** Query mode: dry run (`dryRun: true`, `useLegacySql: false`, `location`) → `statementType`
and `totalBytesProcessed <= 1073741824` → real `jobs.query` with `maximumBytesBilled: "1073741824"`,
`maxResults` = min(cap + 1, 10000), `timeoutMs` = remaining budget. While `jobComplete` is false or a `pageToken`
remains and fewer than cap + 1 rows are held, call getQueryResults with the token and `location`. One 30 s deadline
covers token, dry run, query and pages; on expiry "BigQuery query did not finish within 30 s" (no cancel:
`jobs.cancel` needs a write scope). Table mode: tables.get schema, tabledata.list paged the same way, no query bytes.
Result: `FetchOutcome(rows.take(cap), truncated = rows.size > cap, availableRowCount = totalRows)`; row cap and limits
from `SourceReadLimits` as for `sql`.

**D6 Types and key validation.** Rows arrive as `{f:[{v}]}` strings; mapping per spec. `TIMESTAMP` is epoch seconds
(float string) rendered ISO-8601 UTC. `InferredSchema` comes from the BigQuery schema (incl. mode), not sniffed. Key
validation: JSON object, `type == "service_account"`, non-empty `client_email` and `private_key` that parses as
PKCS#8; `token_uri` absent or exactly `https://oauth2.googleapis.com/token`; `universe_domain` absent or
`googleapis.com`. Anything else is a 400 with input-free text and no outbound request.

**D7 Wiring and silent defaults.** One construction in `ApiRoutesPipelineWiring` (`private[api] val bigQuery`, over the credential repository it builds), not `app/Main.scala`. The engine
gets `private[engine] val bigQuery: BigQueryConnectorDriver = null` beside `connector`; `EngineSourceLoadOps.loadInUnit`
gains a `BigQuerySource` case (rows claim, then fetch, inside `withRowCap`) failing fast with the REST branch's style
of message when unwired. Threaded into `PipelineRunService` (l.130), `SourceSampleService` (l.61, builds its own
engine), `SourceService` / `SourceRefreshPreviewOps` / `CreateSourceEnvelope`, and `SourcePreviewRoutes`. The
draft-preview engine (`ApiRoutesPipelineWiring.scala:289`) stays without it, like REST. Explicit `bigquery` cases at
`EnginePreReadOps.rootClaim` (as `sqlClaimBytes`), `SourceReadLimits.rowCap`, `SourceSampleService.isLive` (true),
`PipelineCostEstimator.RemoteKinds`, refresh/preview (supported), `SourceConfigEditService.plan`/`reinfer` (refusal),
`SourceRoutes` create and `SourcePreviewRoutes` `/infer` and `/test`. Inline-root, proposal and assistant enums stay
(they reject `bigquery` loudly); `DataSourceHostProjection` stays `rest_api`/`sql`.

**D8 Frontend.** `BigQueryForm.tsx` (+ css, test) in `features/sources/ui/forms/`, modelled on `SqlTab.tsx`, under 400
lines; `AddSourceModal` maps `bigquery` to it and excludes it from `configureFooter`. Thunk, service function, kind
unions, `labelForKind`, `SourceDetailPanel`, `SourceListTable`, `dataSourceService` base path, `TestConnectionAffordance`.
The key comes from a file input or textarea, is sent once, and is cleared from state after save. `sourcesSlice.ts`
(300) and `dataSourceServiceCreate.ts` (248) are split in this PR if they would pass 400.

**D9 MCP.** `create_bigquery_data_source` in a new `helio-mcp/src/tools/bigQuerySource.ts`, client in
`helioApi/sources.ts`, `EXPECTED_TOOL_NAMES` updated.

**D10 Brand and contracts.** `generic("bigquery", "Google BigQuery", Http, Vector(ServiceAccount), "warehouse")`,
appended last; `ConnectorAuthType.ServiceAccount("service_account", implemented = true)` added to `all`; frontend
`"warehouse"` icon (lucide `Warehouse`). `schemas/sources/connector-brand-response.schema.json` `authTypes` enum gains
`service_account`; `data-source.schema.json` gains `$defs.BigQuerySourceResponse`. No logo: Google Cloud's brand rules
were not verified for this use, so `LogoUsage.NoThirdPartyMark`.

## Merge recipe with HEL-504 (Google Sheets read, in parallel)

HEL-504 adds no kind, brand, tile, fixture entry or migration, so the registries, `brands.json`, fallback brands and
tile counts are mine alone. Real overlaps and the rule for each (keep both sides, never revert HEL-504's wording):
- `ConnectorAuthType.scala`: HEL-504 flips `OAuth2.implemented`; I add `ServiceAccount` and extend `all`. Union; the
  scaladoc lists both. If `oauth2` became implemented, the brand spec's vocabulary sentence says so in my delta too.
- README "Where auth lives" ("Only `oauth2` is not implemented") and the Sheets worked example: take HEL-504's text,
  then add the `service_account` line and the `bigquery:` credential prefix.
- `SourceConfigEditService` (HEL-504 adds Sheets normalisation), `SourceService`, the API-contract skill: union of
  both additions, each in its own case/bullet.
- Spec deltas: if HEL-504 modified `connector-brands`/`connector-registry` on main first, rebuild my MODIFIED blocks
  from main's text plus the `bigquery` additions.
Merge `origin/main` before the final gate; if HEL-504 merged first, build on its shape.

## Risks / Trade-offs

- [`statementType` missing from a real dry run] → every query fails closed with a named message; table mode unaffected.
- [`cloud-platform.read-only` is broader than BigQuery] → read-only; IAM on the service account bounds it.
- [INT64 above 2^53 loses precision as a JSON number] → same as `sql` today; stated in the spec mapping.
- [A timed-out job keeps running in the user's project] → bounded by `maximumBytesBilled`.
- [The key passes through an MCP agent's context] → as `create_sql_data_source`'s password; never echoed.
- [UI-level live read cannot reach a localhost stub (HEL-2200)] → read proof is in-process ScalaTest; the e2e proves the
  tile, form and the 400; the PR says so.

## Migration Plan

V167 `V167__add_bigquery_source_type.sql`: `ALTER TABLE data_sources DROP CONSTRAINT IF EXISTS
data_sources_source_type_check; ALTER TABLE data_sources ADD CONSTRAINT data_sources_source_type_check CHECK
(source_type IN ('rest_api', 'csv', 'dataset', 'sql', 'text', 'pdf', 'image', 'bigquery'));` (V106's list plus
`bigquery`; never V49's list, which has `static`). Re-check `git ls-tree origin/main` for V167 before merge.
Rollback: delete `bigquery` rows first, then re-add V106's constraint.

## Planner Notes

- Self-approved: tabledata.list for table mode (the ticket's `SELECT * ... LIMIT` bills a full scan); scope `cloud-platform.read-only` instead of the ticket's "read-only BigQuery scope" (evidence above).
- Self-approved: config edit/key rotation out of scope; refresh in scope; no token cache.
- Connector-registry scenario names say "seven"/"SQL and REST" because openspec refuses renamed scenarios in MODIFIED.
