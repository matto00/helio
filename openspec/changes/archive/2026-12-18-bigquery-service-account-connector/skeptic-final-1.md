## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `fd7decdb25714bc15c77bf75455e5b47f20a8d1c`. The base was resolved live with `resolve-review-base.sh` as `572f9d54a3138c47f324649106d07e102839e8d8`. After a fresh `git fetch`, origin/main was still at that commit. The diff is 105 files, +11987/-86. I did not modify any code. HEAD did not change during the review.

### What I verified (with evidence)

**Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/bigquery-service-account-connector/hel-527`.

**Fresh gate runs (my own; logs are in `.concertino/scratch/HEL-527/skeptic-*.txt` in the main checkout):**
- Backend (`nice -n 19 sbt -J-Xmx3g testOnly ...`, lane DB `helio_hel527`): BigQueryConnectorDriverSpec, BigQuerySourceServiceSpec, ReadOnlySqlGuardBigQuerySpec, ConnectorRegistrySpec, ConnectorBrandRegistrySpec, ConnectorAuthTypeSpec, DataSourceSpec, ConnectorRoutesSpec, CredentialSurfaceEnumerationSpec and WorkspaceTeardown*. Result: `Suites: completed 10, aborted 0`, `Tests: succeeded 100, failed 0`, exit 0.
- Frontend jest (3 workers, after `npm ci`): `Test Suites: 1345 passed`, `Tests: 13485 passed`, exit 0. The full suite ran; BigQueryForm.test.tsx is included.
- helio-mcp (root jest): bigQuerySource.test.ts and server.test.ts, 2 suites and 12 tests passed.
- On the changed frontend, e2e and MCP files: `npm run typecheck` exit 0, eslint `--max-warnings=0` exit 0, and prettier `--check` clean.
- File length: the only touched files over 380 lines are PipelineRunService.scala (398, was 396) and types/dataSource.ts (399, was 381). Both are under 400, so the fix-in-PR rule holds.
- Classpath: `evidence/classpath-diff.txt` shows "identical, 255 entries each". build.sbt pins `google-auth-library-oauth2-http` 1.27.0 directly (C102).
- Migration: no V166 or V167 exists on origin/main. V167 adds `bigquery` to V106's seven kinds.

**Acceptance criteria, traced to code:**
1. *Reads rows and infers a typed schema with nullability.* `BigQueryReader.query`/`table` and `BigQueryTypes.dataType`/`inferredSchema` handle this. Nullability comes from the BigQuery `mode`. Spec: "read rows and infer a typed schema with nullability" and "map every BigQuery type".
2. *DDL/DML is rejected before execution, and only the read scope is requested.* Layer 1 is `validateConfig` → `ReadOnlySqlGuard.check(.., BigQuery)` (`BigQueryConnectorDriver.scala:79`), which runs before any key, token or HTTP call. Layer 2 is the dry run's `statementType` != `SELECT` → refuse (`BigQueryReader.scala:62`). The scope is fixed at `cloud-platform.read-only`, with the token URI pinned through `setTokenServerUri` (`:59-69`), and the spec asserts both. Live probe: `DELETE FROM x WHERE 1=1` got a 400 "BigQuery sources are read-only: ...".
3. *The key never appears in a response, and auth failure is an envelope, not a 500.* `fromDomain` sets `serviceAccountKey = None` and passes it through `SecretRedaction.redact` with a `HasSecrets` declaration. `credentialId` never reaches the wire. `accessToken` maps every exception to `AuthMessage` by type and logs only the class name and status. The `withReader` recover logs only the class name. `ServiceAccountKey.toString` is redacted. Live probes on my own backend:
   - key sent as a JSON object: 400 "does not match the expected shape (field: config.serviceAccountKey)", with no echo (BodyDecodeErrors).
   - foreign `token_uri` (169.254.169.254): 400 ForeignEndpoint, with no echo.
   - bad PKCS#8: 400 Malformed.
   - `grep -c` of the backend log for my markers (`SKEPTICMARK|PRIVATE KEY|skeptic-do-not-echo|MIIBVQ`) returned 0.
   - The MCP `guarded` error path prints only the server's message, which is curated.
   - Spec "answer with a fetchError envelope when the token exchange is refused" passes, as does the C106 `setHttpTransportFactory` 400 `invalid_grant` test.
4. *ScalaTest with a mocked client.* There are `apiBase`, `accessToken`, `loadKey` and `tokenTransport` override hooks, and BigQueryStub is built from the discovery excerpt field names. I checked the excerpt myself: `QueryResponse.statementType`, `pageToken`, the `maximumBytesBilled` int64 string, and the `getQueryResults` `location`/`pageToken` params.
5. *Additive kind, and parseKind round-trips.* Spec passes. DataSourceSpec covers "exhaustive pattern matching covers all 8 subtypes".

**Carried-over paging and truncation:** `fetchInUnit` reads `maxRows + 1`, keeps `take(maxRows)` and sets `truncated = size > maxRows`. Pages follow `pageToken` with `location`, and `maxResults` shrinks to what is still needed. Spec "follow pageToken across pages ... report truncation at the cap": three 40-row pages, cap 100 → 100 rows, truncated, 2 GETs, each with `location=EU`.

**Billing cap (C101):** the dry run refuses when the estimate is over 1 GiB or absent/unparseable. A red run (`red-cycle2-absent-estimate.txt`) shows the absent case failing against the old `getOrElse(0L)`. The real query sends `maximumBytesBilled: "1073741824"`.

**Mutation evidence:** mutation-1..5 each show the named spec going red: statementType (2 failures), maximumBytesBilled (1), token_uri (2), credential delete (1) and teardown credential delete (1). The files do not record their diffs, which the evaluator also noted. The failing test names match the mutants claimed in tasks 7.5.

**Credential lifecycle across every `data_sources` delete path:** `git grep` over `backend/src/main` finds three paths:
- `DataSourceWriteOps.delete`: owner-filtered; the credential delete is in the same transaction, only when a row was deleted and the kind is bigquery.
- `WorkspaceTeardownRepository`: owner+tag filtered, same transaction.
- The V92 user cascade: I checked `connector_credentials.user_id ... ON DELETE CASCADE` at V92 line 17.

Every service-level delete (patch-set rollback, undo, first-run, proposals) goes through `DataSourceService.delete` → `dataSourceRepo.delete`. All of these run under the owner's user context, so they are compatible with FORCE RLS on `connector_credentials`. The create path is `insertWithCredential`: one `withUserContext(...).transactionally`, credential then row, with the repository passed as a parameter (C104). Specs "delete its encrypted key ... (no orphan)" (source delete and teardown) and "leave no credential row when the source insert fails" pass.

**Run and /sample paths:** `ApiRoutesPipelineWiring` builds the single `bigQuery` before `sourceSampleService`, `sourceService` and `pipelineRunService`, and threads it into all three. The engine's `EngineSourceLoadOps` has a `BigQuerySource` case that calls `fetchInUnit` with the run's `rowsHold` inside `withRowCap`. The only engine without the driver is the draft-preview one, which is design D7 and matches REST. Specs "a pipeline run" and "serve /sample" pass.

**C105:** the token refresh runs inside `Future { blocking { ... } }`.

**UI (design judgment, my own servers on 5959/8866 with the lane DB; `assert-phase.sh servers` → PASS).** The shared Playwright MCP page was on another lane's port (5936), so I did not touch it. I drove a separate headless Chromium pinned to `http://localhost:5959`. Persisted screenshots:
- `/home/matt/Development/helio/.concertino/runs/HEL-527/evidence/.concertino/scratch/HEL-527/shots/desktop-light-picker.png`
- `.../shots/desktop-light-form-table.png`
- `.../shots/desktop-dark-form-query-error.png`
- `.../shots/phone-light-form-table.png`
- `.../shots/phone-dark-form-query-error.png`
- `.../shots/results.json`

What I saw:
- The form reuses the shared `TextField`, `Textarea mono`, `SegmentedRadioGroup` and `DataGrid`, plus the `add-source-modal__*` chrome, and is laid out like SqlTab.
- The raw `<input type="file" class="add-source-modal__input">` matches its siblings CsvForm and UnstructuredSourceForm, so it is not off-pattern.
- Spacing uses `--space-*` tokens and the CSS adds no hardcoded values.
- Light and dark themes are at parity. The phone layout wraps the action row cleanly.
- The radiogroup moves with the arrow keys: from "A query", ArrowLeft checks "A table" in all 4 runs.
- The malformed-key alert shows the fixed message and no input.
- The only console errors were the expected 400 resource lines.

**Cleanup:**
- I deleted the 5 throwaway users from `helio_hel527` by exact id with `buildUserDeleteSql`. A count of `hel527-skeptic-%` users afterwards returned 0.
- I stopped the servers with `stop-servers.sh`, which printed `STOPPED ports=5959,8866`.
- No background process is left running.

### Verdict: CONFIRM

### Non-blocking notes
- The picker tile label "Google BigQuery" wraps onto two lines, so the second tile row is about 16 px taller than the first (desktop-light-picker.png). Polish candidate (MINOR).
- After a failed save, the form clears the key, but "Create source" stays enabled because `inferredFields` is kept. A retry then gets "serviceAccountKey is required" instead of a prompt to re-enter the key. MINOR.
- `createBigQuerySource` drops `fetchError`, as `createSqlSource` does. This is the shared follow-up the evaluator already noted.
- Infer and preview run a real billed query, capped at 1 GiB, not a dry run. That is within the cap and by design, but the form hint could say that Infer schema reads data.
- TIMESTAMP decoding assumes the REST default float-seconds format. If Google changes the default to `useInt64Timestamp`, int64 microseconds would decode to the wrong instant. Sending `formatOptions.useInt64Timestamp: false` explicitly would pin it. Not observed and not testable without a live project (HEL-2200).
- Mutation evidence files should record their diff, so a reader can verify the mutant without trusting its name.
