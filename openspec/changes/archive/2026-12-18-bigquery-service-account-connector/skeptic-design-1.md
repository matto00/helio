## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 1a3b2c4459c97b7194f62723ac355a70f4694ac4 (= origin/main; the change dir is untracked planning output).
Owner rulings (all-in-one scope, direct pinned google-auth dependency, fixed 1 GiB cap) were not re-opened.

### What I verified (with evidence)

- **V167 is required: confirmed.** `V106__dataset_rows.sql:139-140` re-adds `data_sources_source_type_check` as
  `CHECK (source_type IN ('rest_api','csv','dataset','sql','text','pdf','image'))`; no later migration touches it
  (`git grep source_type_check -- backend/src/main/resources/db/migration`). origin/main tops out at V165; no local or
  remote branch carries V163-V169 (ls-tree over every ref). The driver brief reserves V167 for this lane. HEL-504's
  design says "No migration (V166 unused)", so there is no constraint-rewrite race with it.
- **D3 seams exist as named.** `ConnectorCredentialRepository.insertAction` (l.43, encrypts eagerly, returns
  `Either[MasterKeyError, (DBIO, meta)]`), `decryptForUse(id, userId)` (l.85, runs under `withUserContext(userId)`),
  `deleteAction(id)` (l.103), `ConnectorCredentialEncryptionFailed` (l.165). `RestConnectorResolver.credentialFor`
  (l.50-64) decrypts with `connector.ownerId`, so "decrypt with the owner id for shared runs" does mirror REST.
  `connector_credentials` is FORCE RLS owner-only (V92:31-38), `user_id ... ON DELETE CASCADE` (V92:17).
  No ownership-transfer path for `data_sources` exists (grep), so owner-id decrypt cannot go stale.
- **D3 rejected FK alternative.** REST does use an FK (`connectors.credential_id ... ON DELETE RESTRICT`, V93:23), so
  the rationale only weighs RESTRICT; an FK would not delete the credential on source delete anyway, so the choice
  (transactional create/delete) is defensible. Delete-site coverage is where it is incomplete: see CR3.
- **Delete paths for `data_sources`.** `DataSourceWriteOps.delete` (l.71, one `.transactionally` under
  `withUserContext`), reached from `DataSourceDeleteOps.deleteAfterPrecheck`; `InlineSourceCleanup` deletes **through**
  `DataSourceService.delete` (InlineSourceCleanup.scala doc, l.62-68) and bigquery is never an inline root;
  `WorkspaceTeardownRepository.teardown` (l.164) deletes rows directly but selects by `tag`, and tags are set only at
  create on the csv/text/pdf/image URL requests (`DataSourceRequestModels.scala:27-39`), so it cannot reach a bigquery
  source as planned.
- **D4 guard.** `ReadOnlySqlGuard`: `oldKeywordCheck` regex over raw text (l.34, l.110); `leadingDenied` already holds
  `MERGE`, `DECLARE`, `BEGIN`, `EXECUTE` (l.42-48); `CALL` is refused for every non-postgres dialect (l.107);
  unknown dialects get pg+mysql scanners (l.79). `ReadOnlySqlLexer.scala:119`: in mysql mode `--` starts a comment
  only when followed by whitespace/control. Backtick idents are `QuotedIdent` for non-pg (l.104).
  `` `p.ds.delete_log` `` passes the raw regex (`delete_` has no word boundary) — the planned test is valid.
- **D7 wildcard sites.** Re-derived with `git grep` over `SqlSource`, `DataSourceKind.Sql`, `"sql"` in backend main:
  EnginePreReadOps.rootClaim (l.65), SourceReadLimits.rowCap (l.237), SourceSampleService.isLive (l.179),
  PipelineCostEstimator.RemoteKinds (l.57), SourceRefreshPreviewOps (l.23-29, 70-76), SourceConfigEditService.plan
  (l.56-72)/reinfer (l.112-118), SourceRoutes (l.38, falls to REST decode), SourcePreviewRoutes (l.56, l.81),
  EngineSourceLoadOps (l.122, `case other` fails), DataSourceHostProjection (l.25) — all listed. Exhaustive matches
  (DataSourceRepository l.137, DataSourceWriteOps l.50, DataSourceResponses l.194, PatchSetPreviewSourceProjection
  l.23, DataSourceService l.213, DataSourceProtocol l.79/91) are compile-forced. Inline/proposal/assistant sites
  (PipelineRootWrites.inlineShapeProblem `case other` 400, PipelineProposalService l.165, AssistantProposal*Schemas,
  ProposalResolveOps) reject loudly as D7 says. `InProcessExecutionBackend` l.60 (pre-run `SqlQueryGate` refusal) is
  sql-only and harmless. Missing items are in CR4 and CR5 (wiring and a contract schema), not in the match list.
  Frontend: `AddSourceModalTypes.ts:1`, `editSourceSettings.ts`, `EditSourceSettings.tsx` also enumerate kinds; the
  "kind unions" wording covers the type, and editing is refused, so no extra revision.
- **openspec claim.** `openspec validate bigquery-service-account-connector --strict` → valid. I reproduced the
  rename claim in a detached scratch worktree (removed afterwards): renaming the two scenarios fails with
  `MODIFIED "ConnectorRegistry enumerates every source kind" omits scenario(s) the current spec still has`. Claim holds.
- **google-auth.** `backend/build.sbt:316` `google-cloud-storage 2.40.1`; coursier cache holds oauth2-http 1.23.0
  (pom only) and 1.27.0 (jar). In the 1.27.0 sources, `ServiceAccountCredentials.fromJson` reads `token_uri`
  (l.168) and `universe_domain` (l.170) from the key JSON and uses that token URI (l.139-140). See CR1.
- **HEL-504 overlap.** Its design (worktree hel-504, design.md D1, D2, D3, D10): **no new kind, no brand entry, no
  tile, no migration**; it does flip `ConnectorAuthType.OAuth2.implemented` to true, changes `RestConnectorResolver`,
  `RestRequestComposer`, `SourceService.createRest`, `SourceConfigEditService` and the README auth/worked-example text.
  The merge recipe is built on the driver's "it adds another kind" premise. See CR7.
- **Engine construction sites.** `new InProcessPipelineEngine(` in production: `PipelineRunService.scala:130`,
  `SourceSampleService.scala:61`, `ApiRoutesPipelineWiring.scala:289` (draft preview, fileSystem only); the sole
  production driver construction is `Main.scala:222`. 71 test constructions of the engine. See CR4.

### Verdict: REFUTE

The shape (new kind on the `http` transport, own driver, credential in `connector_credentials`, two read-only layers,
fixed cap) is sound and follows the connectors README. The revisions below are specific gaps, one of them a security
hole the current design would ship.

### Change Requests

1. **D2/D6 — pin the token endpoint; the key's `token_uri` is an SSRF.** `ServiceAccountCredentials.fromStream`
   honours the key's `token_uri` (google-auth 1.27.0 `ServiceAccountCredentials.java:168,139-140`) and
   `universe_domain` (l.170). A user-supplied key with `"token_uri": "http://10.x.x.x/..."` (or the metadata host)
   makes the backend POST a signed assertion to that URL on every read, outside the SSRF-guarded client D1 requires,
   and google-auth's IOException text can carry the response body. Revise D2/D6 to: build the credentials so the
   token URI is fixed to `https://oauth2.googleapis.com/token` (refuse at validation any key whose `token_uri` is
   present and different, and any `universe_domain` other than `googleapis.com`), and map **every** google-auth failure
   (including local PKCS#8 parse errors on a malformed `private_key`, which passes D6's non-empty check) to curated
   text, never `getMessage`. Add a spec scenario + task: a key with a foreign `token_uri` is a 400 on create with no
   outbound request.
2. **D4/D5 — persist evidence for the two Google API facts the whole query mode rests on.** The fail-closed layer 2
   needs `statementType` in the `jobs.query` dry-run response, and the design needs `bigquery.readonly` to authorize
   `jobs.query`, `getQueryResults`, `tables.get` and `tabledata.list`. Every planned test runs against a stub written
   from the same assumption, so a wrong assumption ships a connector that refuses every real query (or gets 403
   `insufficient scopes`) with all gates green. "Checked 2026-12-18" in Planner Notes is a claim. Before code: save a
   verbatim excerpt of the BigQuery v2 discovery document (QueryResponse properties; each method's `scopes`) under
   `.concertino/runs/HEL-527/evidence/`, cite it in design.md, and state the fallback if `statementType` is not a
   `QueryResponse` field. The stub's response shape must be built from that excerpt.
3. **D3 — name the real delete/create seams and drop the wrong one.** (a) Remove `InlineSourceCleanup` from the delete
   list: it deletes through `DataSourceService.delete`, and bigquery is never an inline root. (b) State that the
   credential delete joins the transaction in `DataSourceWriteOps.delete` (l.71-87, after `owned.delete`, only when a
   row was deleted). That needs a repository-level change, because `DataSourceDeleteOps` only calls `dataSourceRepo.delete`.
   (c) The create transaction has the same need: `insertRowAction` is `private[sources]` in
   `infrastructure.persistence.sources`, which `services.sources` cannot reach. Name the new repository method that
   composes `insertAction` + `insertRowAction` in one `withUserContext(...).transactionally`. (d) Record that
   `WorkspaceTeardownRepository` and user deletion are covered (tag-less create; V92 cascade). Alternatively, adopt an
   `AFTER DELETE` trigger on `data_sources` in V167 (V128 pattern) that covers every path; either way, decide in
   design.md.
4. **D1/D7 — specify the driver wiring.** The design never says where `BigQueryConnectorDriver` (ActorSystem +
   `ConnectorCredentialRepository`) is built or how the readers get it. The engine only knows `connector:
   RestApiConnectorDriver` (InProcessPipelineEngine.scala:108). Without explicit threading,
   `GET /api/data-sources/:id/sample` (SourceSampleService.scala:61 builds its own engine) and runs
   (PipelineRunService.scala:130) fall into `EngineSourceLoadOps`'s `case other` "Unsupported source type". List: the
   single construction in `Main` (next to l.222); a defaulted `bigQuery: BigQueryConnectorDriver = null`-style engine
   parameter with the fail-fast message the REST branch uses; threading into PipelineRunService, SourceSampleService,
   SourceService / SourceRefreshPreviewOps / CreateSourceEnvelope, SourcePreviewRoutes; and a statement that the
   draft-preview engine (ApiRoutesPipelineWiring.scala:289) stays without it, like REST. Add a sample-endpoint spec over a
   stubbed BigQuery source to 7.1.
5. **Contract — `schemas/sources/connector-brand-response.schema.json:21` enumerates `authTypes` as
   `["none","bearer","api_key","basic","oauth2"]`.** A `service_account` brand violates it. Add it to D10 and task 3.6,
   along with any test that validates `brands.json` against that schema.
6. **D4 — say what the mysql lexer gets wrong for GoogleSQL, and which layer guards it.** In mysql mode `--` is a
   comment only when followed by whitespace (ReadOnlySqlLexer.scala:119); in GoogleSQL `--x` is a comment. Triple-quoted
   (`'''…'''`) and raw/bytes (`r'…'`, `b'…'`) literals also lex differently. A query like ``SELECT 1 --'`` + newline + more
   code can therefore mask real code as a literal for layer 1. Either add a `bigquery` lex mode (`--` without
   whitespace, triple-quoted strings), or state that layer 2 (`statementType == SELECT`, fail closed) is the
   authoritative control. In the second case, add a test where layer 1 passes such a divergent query and layer 2
   refuses it. Also correct the keyword list: `MERGE`, `DECLARE`, `BEGIN` and `EXECUTE` are already in `leadingDenied`
   and `CALL` is already refused for non-postgres dialects, so only `EXPORT` (`EXPORT DATA`) is new. And note that the
   raw `oldKeywordCheck` regex refuses any project/dataset/table named with a whole-word `delete`/`update`/`create`
   (e.g. `` `p.update-logs.t` ``). That is a known limitation to document, not to fix here.
7. **Merge recipe — rebuild it from HEL-504's actual design.** HEL-504 adds no kind, brand, tile, fixture entry or
   migration, so the "keep both sides, HEL-504's entries first, recount N" rules for registry/brands/fixtures/e2e
   TYPES do not apply. The real overlaps are: `ConnectorAuthType.scala` (HEL-504 flips `OAuth2.implemented`; you add
   `ServiceAccount` and extend `all`), the README "Where auth lives" sentence ("Only `oauth2` is not implemented") and
   worked example, `SourceConfigEditService` (HEL-504 adds Sheets normalisation; you add the bigquery refusal case),
   `SourceService` and the API-contract skill. State the rule for each, including the `ConnectorAuthType` scaladoc and
   the brand spec's auth-type vocabulary sentence if HEL-504 changes `oauth2`'s implemented state.
8. **Migration Plan — give V167's exact list.** "Same pattern as V49" invites copying V49's list, which has `static`
   and no `dataset`. Re-adding that constraint fails on any existing `dataset` row. Write the exact constraint:
   V106's seven kinds plus `bigquery`.

### Non-blocking notes

- D2 leaves the auth-library version as `<version>`. 1.27.0 is the jar in the local cache, and 1.23.0 is pom-only (an
  evicted candidate). Task 1.1's classpath diff settles it; naming it in design.md would make the evidence checkable.
- D5: pass `location` on `getQueryResults` too, or non-US/EU jobs 404 on the poll. Also say whether the token fetch
  counts against the 30 s deadline (google-http-client default timeouts are 20 s each).
- Scope vs 3 execution cycles: big (driver with two modes, auth, guard, tx create/delete, engine wiring, form, MCP,
  e2e) but each piece copies an existing seam. Feasible only if cycle 1 lands the whole backend. If cycle 1 slips, the
  frontend/MCP/e2e work is the natural place to hit the budget, so plan it as a separable block.
- The connector-registry scenario names ("all seven kinds", "SQL and REST entries…") now contradict their bodies.
  The validator forces this (reproduced). A one-line note in the delta, saying the names are kept for the validator,
  would stop a later reader from "fixing" them.
- Pre-existing, not this ticket's: `ConnectorEntityService.create` accepts any `DataSourceKind` for a Connector
  (l.80). Once `bigquery` is in the registry, `POST /api/connectors {kind:"bigquery"}` will be accepted as it already is
  for `csv`. That is worth a MINOR follow-up only if the evaluator sees it surface.
