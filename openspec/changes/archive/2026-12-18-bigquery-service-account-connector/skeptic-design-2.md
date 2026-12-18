## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 1a3b2c4459c97b7194f62723ac355a70f4694ac4 (= origin/main after a fresh fetch; the change dir is untracked
planning output). Spawn guard: `assert-cwd.sh` → `READY`. Owner rulings (escalation HEL-527-1797619667741-d6191e,
events.jsonl line 6: `all-in-one`, `rest-transitive-google-auth`, `cap-1gib-fixed`) were checked, not re-opened.
`skeptic-design-1.md` was treated as a claim; each of its eight change requests was re-checked against the code.

### What I verified (with evidence)

- **Discovery evidence is real and matches the full document.** `sha256sum` of
  `.concertino/scratch/HEL-527/discovery/bigquery-v2-discovery.json` = `ff5a74de…526b`, equal to the excerpt's
  `sha256_of_full_doc`. Revision `20261203`, root `https://bigquery.googleapis.com/`, servicePath `bigquery/v2/`.
  I queried the full doc myself (jq):
  - `jobs.query` (`POST projects/{+projectId}/queries`), `jobs.getQueryResults` (`GET projects/{+projectId}/queries/{+jobId}`,
    params include `location`, `pageToken`, `maxResults`, `timeoutMs`), `tables.get`, `tabledata.list`
    (`.../tables/{+tableId}/data`): every one lists exactly `bigquery`, `cloud-platform`, `cloud-platform.read-only`.
  - `auth.oauth2.scopes` declares no `bigquery.readonly` at all. `jobs.insert` lists only write-capable scopes
    (`bigquery`, `cloud-platform`, devstorage*), so D4's "no read-scope fallback" is correct.
  - `QueryResponse.properties.statementType` exists (readOnly, "Output only. The type of query statement, if valid",
    enum text includes `SELECT`, `SCRIPT`, `EXPORT_DATA`, DML/DDL); `totalBytesProcessed` is documented as the dry-run
    estimate; `QueryRequest` has `dryRun`, `maximumBytesBilled` (string int64), `useLegacySql`, `location`,
    `maxResults`, `timeoutMs`. `GetQueryResultsResponse` and `TableDataList` carry `pageToken`/`rows`/`totalRows`.
- **Scope judgment (`cloud-platform.read-only`).** Sound. It is the only read-only scope the machine-readable contract
  grants on all four methods; `bigquery.readonly` is not declared in the doc, so choosing it risks a 403 on every real
  read with every stub-based gate green. It satisfies the AC "only read scope is requested": it is a read-only scope
  and the only one requested (spec scenario "Only the read-only scope is requested" + task 2.2 pin the exact set). It is
  broader in service reach than a BigQuery-only scope, but the token never leaves the process and IAM on the service
  account bounds it; design Risks says so. Because `jobs.query` accepts the read-only scope, the scope does not stop
  DML; the design correctly makes the dry-run `statementType == SELECT` check (layer 2) authoritative.
- **google-auth 1.27.0 builder API exists.** `javap` on the cached
  `google-auth-library-oauth2-http-1.27.0.jar`: `ServiceAccountCredentials.newBuilder()`, and on `$Builder`:
  `setClientEmail(String)`, `setPrivateKey(java.security.PrivateKey)`, `setPrivateKeyId(String)`,
  `setProjectId(String)`, `setScopes(Collection<String>)`, `setTokenServerUri(java.net.URI)`,
  `setHttpTransportFactory(HttpTransportFactory)`, `build()`; `refreshAccessToken() throws IOException`,
  `getScopes()`, `getTokenServerUri()`. Source (1.27.0 sources jar, `ServiceAccountCredentials.java:495-506`):
  `refreshAccessToken` POSTs the signed assertion to `tokenServerUri` through `transportFactory` — so the pinned URI is
  what is used, and the round-1 SSRF (CR1) is closed by D2+D6 (builder from validated fields, `token_uri`/
  `universe_domain` refused at validation, spec scenario with `169.254.169.254`, mutation in 7.5).
- **D1 transport seam.** `RestRequestIssuer` is `private[connectors]` with `private[connectors] def issueAndParse`;
  `guardedPoolSettings` is `private`, but `issueAndParse` funnels through it, and a driver in `domain/connectors` can
  call it. `DefaultReadStub` (test) constructs with `isBlocked = (_, _) => false` as D1 says.
- **D3 seams.** `ConnectorCredentialRepository.insertAction` (l.43, eager encrypt, `Either[MasterKeyError, (DBIO, meta)]`),
  `decryptForUse` (l.85), `deleteAction` (l.103); `DataSourceWriteOps.insertRowAction` is `private[sources]` (l.34);
  `DataSourceWriteOps.delete` l.71-87 is one `withUserContext(...)(action.transactionally)` with `owned.delete` last;
  `DbContext.withUserContext` (l.50-51) already wraps in `.transactionally`. Every production source delete
  (`DataSourceDeleteOps:49`, `DataSourceService:103` inline cleanup, `SourceService:80` create-failure cleanup,
  `PatchSetApplyRollback:122` via the service) goes through `dataSourceRepo.delete`, so the D3 change covers them.
  The only other `DELETE FROM data_sources` in tree is V119 (one-off migration). `ConnectorCredentialTable` is public in
  the companion object, so the persistence layer can build the delete without a repository instance.
- **D4.** `ReadOnlySqlGuard`: `leadingDenied` holds MERGE/EXECUTE/BEGIN/DECLARE (l.42-48); `refuseCall = dialect !=
  PostgreSql` (l.104); `ddlDmlPattern` raw word-boundary regex (l.34) — the documented identifier limitation is real.
  Mysql scanner choice fits GoogleSQL on `#` comments, backtick identifiers and double-quoted strings.
- **D7 wiring.** `InProcessPipelineEngine` l.106-121 (`connector: RestApiConnectorDriver = null` pattern);
  production engine constructions only at `PipelineRunService.scala:130`, `SourceSampleService.scala:61`,
  `ApiRoutesPipelineWiring.scala:289` (draft preview); sole `PipelineRunService` construction at
  `ApiRoutesPipelineWiring.scala:199`; driver construction at `Main.scala:222`. Re-enumerated every `SqlSource` /
  `DataSourceKind.Sql` site in backend main (29 files): each is either listed in D7, compile-forced (exhaustive
  match, e.g. `DataSourceService:213`, `DataSourceWriteOps:50`), or an inline/proposal/assistant path D7 deliberately
  leaves rejecting (`InlineFetchRoots:39`, `PatchSetPipelineResolvers:137`, `ProposalDryRunOps:62`,
  `ProposalStructureOps:76`, `PipelineRootDryRun:47`). `InProcessExecutionBackend:60` is a sql-only pre-run gate,
  harmless for bigquery.
- **V167.** `V106__dataset_rows.sql:139-140` list = `('rest_api','csv','dataset','sql','text','pdf','image')`; the
  Migration Plan's list is exactly that plus `bigquery`. No other CHECK enumerates source kinds. Across every local and
  remote ref the highest migration is V165; V167 is free.
- **HEL-504 recipe.** HEL-504's worktree (read via paths only, branch at main, change dir untracked) design D1/D2/D10:
  no kind, no brand, no migration ("V166 unused"), flips `OAuth2.implemented`. The recipe's overlaps
  (`ConnectorAuthType.scala`, README "Where auth lives" l.42 sentence + worked example, `SourceConfigEditService`,
  `SourceService`, API-contract skill, spec deltas) are real. Two more shared files are listed in a note below.
- **Contracts and frontend claims.** `connector-brand-response.schema.json:18` `authTypes` (D10 adds `service_account`);
  `shared-test-fixtures/connector-brands/brands.json` exists; `ConnectorBrandRegistry.generic(...)` takes the five
  arguments D10 uses; lucide-react 1.89.0 ships `warehouse.mjs`; `EXPECTED_TOOL_NAMES` at `helio-mcp/src/server.test.ts:52`;
  `helio-mcp/src/helioApi/sources.ts` exists; Edit settings renders only for `rest_api`/`sql`
  (`SourceDetailPanel.tsx:249`), so the config-edit refusal has no UI entry point.
- **openspec.** `openspec validate bigquery-service-account-connector --strict` → "is valid". MODIFIED blocks keep the
  main-spec text plus the bigquery additions; the scenario-name note is now in the delta (round-1 nit fixed).
- **Ticket ACs → plan.** Typed read + nullable (spec "Valid query-mode create…", "Every scalar type…", D6, 2.6);
  DDL/DML rejected before execution + read scope only (D4, spec "Reads are read-only", 2.2/2.3/7.1); key never in a
  response + auth failure is an envelope (spec "Responses carry no key material", "Auth failure on create yields the
  envelope", C103); mocked client via override hooks (`apiBase`, `accessToken`, D1/D2); additive kind + parseKind
  round-trip (spec create requirement, 7.2); paging/truncation carried from HEL-555 (D5, spec rows requirement).
  Every AC has a task.

### Verdict: CONFIRM

All eight round-1 change requests are resolved in the artifacts, and the new Google API and google-auth claims hold
against the primary sources. The notes below are implementation guidance and do not block execution.

### Non-blocking notes

1. **D3 how, not where.** `DataSourceRepository` has no `ConnectorCredentialRepository` and 286 construction sites
   (`git grep -c 'new DataSourceRepository('`); `Main.scala:139` builds it before the credential repo (l.216). Do not
   add a defaulted-null constructor parameter (a silent orphaning default in production). Pass the credential
   repository or its `insertAction` result into `insertWithCredential`, and build the delete from
   `TableQuery[ConnectorCredentialRepository.ConnectorCredentialTable]` (or a companion-level action). The credential id
   is generated inside `insertAction`, so `insertWithCredential` must build the source's config after it (for example
   take `ConnectorCredentialId => DataSource`). The delete must read `source_type` + `config` in the locked select to get
   the credential id.
2. **Fix-in-PR file lengths not named in D8.** `PipelineRunService.scala` is 396 lines and gains a parameter + engine
   argument; `SourceDetailPanel.tsx` is 370, `SourceService.scala` 326. Plan the split if any passes 400.
3. **D7 intermediate hops.** The driver reaches the services through `ApiRoutes` (constructor l.45) and
   `ApiRoutesPipelineWiring` (l.118-119, 199). Name these too, or build the driver inside `ApiRoutesPipelineWiring`
   (it already has `system` and builds a credential repository at l.95).
4. **"Blocking dispatcher".** None is named in the code; `SqlConnectorDriver` uses `scala.concurrent.blocking` on the
   caller's ec (l.233, l.333). Do the same. google-auth retries the token POST with backoff, so the 30 s deadline
   must time out the Future, not wait for the thread.
5. **Test the curated-error mapping, not just the hook.** Overriding `accessToken` skips the google-auth exception →
   curated text mapping. Use `Builder.setHttpTransportFactory` (exists in 1.27.0) with a stub transport answering
   `400 invalid_grant` in one spec, so the mapping (and "never `getMessage`") is under test.
6. **Test keys.** Generate RSA keys at runtime (`KeyPairGenerator`) and never commit a PEM or JSON service-account key
   fixture: GitHub push protection can block a push with a Google key.
7. **Merge recipe additions.** HEL-504 also edits `SourceConfigPayloads.scala` (RestApiConfigPayload ~186-229) and
   `schemas/sources/data-source.schema.json` (`rowShape`, its task 4.1). Both are union merges next to your
   `BigQuery*` payload / `$defs.BigQuerySourceResponse`.
8. **Wire details to stub.** `TIMESTAMP` values come as float-second strings, and BigQuery commonly writes them in
   scientific notation (`"1.7E9"`): parse with `BigDecimal`. Table mode on a VIEW or external table fails
   `tabledata.list`. Map it to a curated "table mode reads base tables only; use query mode" message, using
   `tables.get`'s `type`.
9. **Planner self-approval to surface.** The owner's escalation text named `bigquery.readonly`; the design moved to
   `cloud-platform.read-only` on evidence. That is within the AC, but say so in the PR body so the owner sees it.
