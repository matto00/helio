## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `2de0f594ad8ae535bd299f4fc30e9c0009ea3586` (red commit 045b9b2a9, then the implementation commit 2de0f594a). The diff
base was resolved live as `c7a0af5c916a3242480075663b67e55d9300f3de` (merge-base with origin/main). origin/main has since moved one
commit (44937da21, HEL-2221) and that commit is not merged into this branch yet. V168 is still free on origin/main (origin/main ends at V167).

### Gates (my own fresh runs, in WORKTREE_PATH)

Raw output is in `/home/matt/Development/helio/.concertino/scratch/HEL-564/eval1/`.

- `npm run lint`: exits 1 with 34 errors, all in the gitignored rendered `scripts/concertino/**/*.cjs` (the known CON-313 failure, not part of
  this diff). `eslint --max-warnings=0` on every changed .ts/.tsx/.js file: clean.
- `npm run format:check`: clean. `npm run typecheck`: clean. `npm run check:schemas`, `check:openspec`, `check:scala-quality`: clean.
- `npm test` (root and frontend, 2 workers): 140 + 1374 suites, 1423 + 13752 tests, all pass.
- `npm --prefix frontend run build`: passes.
- `sbt testFull` in 6 shards (`HELIO_TEST_SHARD_COUNT=6`, lane DB): 1335 suites, 14632 tests, 0 failed (the 22 canceled are assumption skips).
  A targeted run of every Gcs*/BigQuery*/GcsFileSystem/LocalFileSystem*/FeatureFlag* spec: 36 suites, 352 tests pass.
- The lane DB Flyway chain, run by a lane backend start: V168 applied (`success = t`), and `data_sources_source_type_check` now lists V167's
  values plus `'gcs'`. This closes the open part of task 2.1.
- e2e (dev project, lane backend from `scripts/e2e-backend.sh lane-start` with `gcsSource=owner`, 2 workers):
  `hel2216-feature-flag-sheets-tile` passes; **`hel564-gcs-source` FAILS** (see Phase 3).
- Skipped hooks (CON-185): the executor said both commits used `-n` because of the CON-313 rendered-script eslint failure. My gate runs
  above cover the content. No hook skip was left undisclosed.

### Phase 1: Spec Review — FAIL

Issues:
1. **AC2 / C3 (OWNER) is not proven at runtime.** Design D4(a) requires the ambient-credentials spec to go red under the named mutation "a
   `GoogleCredentials.getApplicationDefault()` fallback in the key-load path". `GcsNoAmbientCredentialsSpec.scala:52-61` overrides
   `loadKey` (the production key-load path, `GcsConnectorDriver.scala:96-100`) with a fixed `Future`. A fallback added inside `loadKey`
   therefore cannot be reached by either runtime test, and the test stays green, as the executor reported. The production path
   (`credentialRepo.decryptForUse`, `ConnectorCredentialDecryptionFailed`) is never run with ambient credentials present. D4 says the
   executor must not "substitute a weaker test silently". The executor did report it, but the owner's requirement is still unmet. Task 4.1
   is unchecked.
2. **AC1 / spec "preview, refresh and a pipeline run read the same rows", and "Only GETs ... created, previewed, refreshed and run".** No
   spec exercises a pipeline run over a `gcs` root: `EngineSourceLoadOps.scala:147-162` (the gcs arm), the `EnginePreReadOps` gcs claim and
   `SourceSampleService.isLive` have no test. The read-only test (`GcsSourceServiceSpec` "issue only GET requests") covers create, preview and
   refresh only.
3. **AC7 / spec "Flag off refuses a run of an existing source ... no outbound request".** No run-path test. In `GcsSourceServiceSpec`
   ("keep the source and its data but refuse the reads when it goes off"), `seen.clear()` is called but `seenList` is never asserted, so
   "no outbound request" is not checked at the service level either. The driver-level test does check it.
4. **C2: Parquet is documented as shipped but not proven.** The README, the helio-api-contract skill and the spec delta all list `parquet`,
   and the form hint offers it. `GcsConnectorDriverSpec` covers CSV, JSON and NDJSON only. Task 4.8 is unchecked.
5. **D11 / task 3.2: Test connection is missing from the form.** Design D11 lists "Test connection" in `GcsSourceForm`, and the backend
   `testGcs` route exists. `TestConnectionAffordance.tsx:19` still types `"sql" | "rest_api" | "bigquery"`, and `GcsSourceForm.tsx` renders
   no test-connection control. D11 also specifies a "format select", but the form has a free-text field (`GcsSourceForm.tsx`, `#gcs-format`).
6. **Tasks 5.1 / 5.2 unchecked.** There is no jest test that a stored `gcs` source's redacted config renders the email only
   (SourceDetailPanel/SourceListTable). The e2e spec was not run by the executor, and it fails (Phase 3).
7. **The executor's item 2 (MCP-relayed redaction) is mostly covered.** MCP reads `/api/data-sources` and `/api/data-sources/:id`. Every
   source response goes through `DataSourceResponse.fromDomain`, which `GcsSourceServiceSpec` asserts free of key material for the create,
   list and rename projections. This matches design D12, so I do not count it as a blocker.
8. **The rest is satisfied:** AC3 (curated 4xx/fetchError, no key echo: verified live too), AC4 (GET-only client, `devstorage.read_only`),
   AC5 (size refused before media; streamed cap; permit; rows pool), AC6 storage and delete/teardown, AC8 (`brand-check.md`, generic `cloud`
   icon), AC9 (loopback stub only), AC10 (no file under `infrastructure/storage` touched; GcsFileSystemSpec and the LocalFileSystem specs
   pass), and C1 (V168 is CHECK widening only, run on the real chain in embedded PG and on the lane DB). C4 was verified live: with the flag
   off, the brands list omits `gcs`, and create, infer and test answer `403 FEATURE_OFF`. C5 is met.

### Phase 2: Code Review — FAIL

Issues:
1. **[mechanical] CONTRIBUTING.md "Imports & Qualifiers" (never inline a fully-qualified name):**
   - `backend/src/main/scala/com/helio/domain/connectors/GcsObjectStoreClient.scala:67` uses `new java.lang.StringBuilder`.
   - `backend/src/test/scala/com/helio/domain/connectors/GcsNoAmbientCredentialsSpec.scala:71` uses `java.net.URLDecoder.decode`.
   - `backend/src/test/scala/com/helio/domain/connectors/GcsNoAmbientCredentialsSpec.scala:112` uses `java.nio.file.Paths.get`.
   (`check:scala-quality` does not catch these.)
2. **Tests that cannot fail:**
   - The D4(a) issue in Phase 1 item 1.
   - `GcsSourceServiceSpec` "leave a bigquery source's key handling unchanged" only asserts `DataSourceKind.parseKind`, which this diff does
     not touch. It proves nothing about the shared prefix or the delete map.
3. **The source-scan guard (D4b) skips a file on the read path.** `GcsNoAmbientCredentialsSpec.scala:113-116` does not scan
   `domain/connectors/GoogleServiceAccountToken.scala`, which builds the credentials every `gcs` token comes from. A
   `GoogleCredentials.getApplicationDefault` added there would pass the scan.
4. **Readability:**
   - `WorkspaceTeardownRepository.scala:166`: `bigQueryCredentialIds` now holds every keyed kind's ids.
   - `GuardedObjectFetch.scala`'s header says a non-2xx body is "cancelled unread", but `discardEntityBytes()` drains it. The behaviour is
     fine; the comment is wrong.
5. **Drive-by behaviour changes from the extraction:**
   - BigQuery's token-failure WARN text changed from "BigQuery token exchange failed: ..." to "token exchange failed: ...". The logger class
     is unchanged; this is non-blocking.
   - The frontend `BUCKET_PATTERN` (`GcsSourceForm.tsx:21`) rejects dotted names over 63 characters that the server's `validBucket` accepts.
     Non-blocking.
6. **The rest is sound:** the seam (`ObjectStoreClient`/`ObjectStorageRead`) suits S3 reuse; the egress guard is pinned; the generation is
   pinned; strict size parsing; deadline and permit semantics follow D6; the flag is checked first; the credential map is DRY; no file
   passes 400 lines; no `any`; types are sound.

### Phase 3: UI Review — FAIL

Run on DEV_PORT 5996 and BACKEND_PORT 8903 with the lane DB, the backend from `e2e-backend.sh lane-start` (`gcsSource=owner`), and the frontend
from `start-servers.sh`. I checked that the shared browser was on port 5996 before every step.

Issues:
1. **The new e2e spec is red.** `e2e/hel564-gcs-source.spec.ts:46` waits for `getByRole("alert")` containing "key". The server's curated
   refusal does appear, but as a plain `<p>` with no role or live region. The only `alert` on the page is the empty toast region.
   Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/test-results/hel564-gcs-source-HEL-564--58ff4-rated-refusal-for-a-bad-key-dev/error-context.md`,
   plus `/home/matt/Development/helio/.concertino/scratch/HEL-564/eval1/e2e.txt`.
2. **The submit error is not announced, and focus is lost (a11y).**
   - `GcsSourceForm.tsx` renders the failure with `<InlineError error={error} />` (the "text" variant: no `role="alert"`). The peer
     `BigQueryForm.tsx:228` renders its submit error with `role="alert"`.
   - I reproduced it live: after a refused create, the error `<p>` has no role or live ancestor, and `document.activeElement` is `<body>`.
     The Create button is disabled while saving, so focus drops.
   - A screen-reader user gets no feedback.
3. **What passed:**
   - Flag off (free user): no tile; the API refuses create, infer and test with `403 FEATURE_OFF`.
   - Flag on (owner): the tile shows after Google BigQuery and before Google Sheets with the generic cloud icon, and the form opens with the
     brand-aware name placeholder.
   - A malformed key gives the curated 400; the key textarea is cleared and no key fragment is echoed.
   - No horizontal overflow at 1440, 1100, 768 or 375.
   - The only console errors were the expected 403/400 responses from my probes; there were no unhandled exceptions.
   - The `hel2216` e2e passes with `gcsSource` in `/me`.

### Overall: FAIL

### Change Requests
1. **Make the C3 proof reach the production key-load path.**
   - In `GcsNoAmbientCredentialsSpec`, stop overriding `loadKey`. Build the driver over a real `ConnectorCredentialRepository` (embedded PG,
     as `GcsSourceServiceSpec` does) or over a fake repository whose `decryptForUse` returns `None`, or throws
     `ConnectorCredentialDecryptionFailed`, or returns malformed JSON. Keep `GOOGLE_APPLICATION_CREDENTIALS` and `GCE_METADATA_HOST` pointed
     at the stub.
   - Then show the D4(a) mutation red: add `GoogleCredentials.getApplicationDefault()` as a fallback inside `loadKey`, run the spec, and
     commit the verbatim red run as .txt.
   - Add `domain/connectors/GoogleServiceAccountToken.scala` to the D4(b) scan list (`GcsNoAmbientCredentialsSpec.scala:113-116`).
2. **Make the submit refusal announced.** In `GcsSourceForm.tsx`, give the create-failure message `role="alert"` (as
   `BigQueryForm.tsx:228` does), or use an announced `InlineError` variant. Run `e2e/hel564-gcs-source.spec.ts` against a lane backend with
   `gcsSource=owner` and confirm it passes. Run `e2e/hel2216-feature-flag-sheets-tile.spec.ts` alongside it.
3. **Add a run-path spec for a `gcs` root.** Through `InProcessPipelineEngine` with a `GcsConnectorDriver` over the loopback stub, assert:
   - (a) flag on: the run reads the same rows as preview, and the stub records only GETs;
   - (b) flag off for the owner: the run fails with `FeatureFlags.GcsSourceOffMessage` reported as a read-limit refusal, and the stub records
     zero requests.
   In the existing `GcsSourceServiceSpec` "go off" test, assert `seenList shouldBe empty` after the off preview and refresh.
4. **Parquet (C2):** either add a Parquet object case to `GcsConnectorDriverSpec` "the other formats" (generate a small Parquet file with the
   writer the HEL-578 parse-layer specs use), or remove `parquet` from the README, the api-contract skill, the spec delta and the form hint,
   and state that it did not ship.
5. **Test connection (D11):** add a Test connection control to `GcsSourceForm` (widen `TestConnectionAffordance`'s `type` to include
   `"gcs"`; the backend `POST /api/sources/test` already exists). If you keep the free-text format field instead of a select, record that in
   the design. Add the jest cases from task 5.1: a redacted stored config renders the client email and never a key field.
6. **Inline FQNs:** import `java.net.URLDecoder` and `java.nio.file.Paths` at the top of `GcsNoAmbientCredentialsSpec.scala` (lines 71 and
   112). Replace `new java.lang.StringBuilder` at `GcsObjectStoreClient.scala:67` with Scala's `StringBuilder`, or an import alias such as
   `import java.lang.{StringBuilder => JStringBuilder}`.
7. **Vacuous test:** replace `GcsSourceServiceSpec` "leave a bigquery source's key handling unchanged" with a real check that creating and
   deleting a `bigquery` source still names the credential row `bigquery:<id>` and deletes it. If that is already covered elsewhere, delete
   the test.
8. **Tasks:** update `tasks.md` checkboxes (2.1 is now verified on the lane DB) and `files-modified.md` to match.
   Before the final gate, merge origin/main (44937da21, HEL-2221).

### Non-blocking Suggestions
- Rename `bigQueryCredentialIds` to `keyedCredentialIds` (`WorkspaceTeardownRepository.scala:166`).
- Fix the "cancelled unread" wording in `GuardedObjectFetch.scala`'s header (the body is drained by `discardEntityBytes`).
- Keep the original BigQuery WARN prefix by passing a log prefix into `GoogleServiceAccountToken`, so existing log searches still match.
- Align `BUCKET_PATTERN` with the server's `validBucket` for dotted names (up to 222 characters), or leave the check to the server.
- The "unread" state shows the same text twice: once in the banner and once in the `<p>` hint below it (`GcsSourceForm.tsx`).
- `readRows` computes `rows.take(want)` twice (`GcsConnectorDriver.scala`); reuse `kept`.
- The native `<input type="file">` renders the browser-default "Choose File" button. This is a design-judgment item for the skeptic.
