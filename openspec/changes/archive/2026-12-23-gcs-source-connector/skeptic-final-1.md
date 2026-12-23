## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `d723728ffd788a4d1ed3bb4c92fa13baca69def5` (merges origin/main `4f50199c2`, HEL-2227). Review base resolved live with
`resolve-review-base.sh`: `4f50199c2b88e85197c31e4825711aa8fe3b555a` (= origin/main after a fresh fetch). 112 files, +5165/-171.

Evaluation-2 ran on `00011ff0e`, before the HEL-2227 merge. I treated it as claims and re-ran the affected gates on the merged HEAD myself.

### What I verified (with evidence)

**Fresh gate runs on d723728ff (mine)**
- Backend, `nice -n 19 sbt -J-Xmx3g testOnly ...`, lane DB, HELIO_TEST_JVM_XMX=2g: **41 suites, 405 tests, 0 failed**. The set: every Gcs* spec,
  GuardedObjectFetchSpec, ObjectStorageReadSpec, ObjectTooLargeMarkerSpec, GcsSourceServiceSpec, all of `infrastructure.storage.*`
  (GcsFileSystemSpec + 4 LocalFileSystem specs), ConnectorRegistrySpec, ConnectorBrandRegistrySpec, every *BigQuery* spec (14), every
  *FeatureFlag* spec (6), SourceConfigEditSpec/ReinferSpec, PlainRestEditGuardSpec, SheetsClientConfigDerivationSpec and
  SheetsConfigEditDerivationSpec (the HEL-2227 side of the merge). testOnly compiled the whole main and test trees.
  Raw output: `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/skeptic-final/sbt-targeted.txt`.
  `grep -c "PRIVATE KEY"` over that log is 0. The only token-failure WARN is BigQuery's own spec, and it logs the class name only.
- Frontend jest (2 workers), GcsSourceForm, SourceDetailPanel, connectorBrands, SourceBrandPicker: 4 suites, 34 tests, all pass
  (`/home/matt/Development/helio/.concertino/scratch/HEL-564/skeptic-final/jest-gcs.txt`).
- I did not re-run the full 6-shard `testFull` on the merged HEAD. The merge's conflict surface was the SourceConfigEditService constructor
  and the `SourceService.configEdit` call. Both are covered by the suites above, plus the full-tree compile.

**Merge with HEL-2227 kept both behaviours** (`git show --cc d723728ff`)
- `SourceConfigEditService` keeps HEL-2227's `derivation: SheetsRequestDerivation` (required) and its `plan(source, name, cfg, user).flatMap`.
  It adds `featureGate: FeatureGate = FeatureGate.Closed` and the `case Some(_: GcsSource)` arm before it.
- `SourceService.configEdit` passes both `sheetsDerivation` and `featureGate`.
- The Sheets derivation specs pass, and so does the gcs config-edit spec ("403 FEATURE_OFF while off, the create-a-new-source 400 while on").

**AC2 / C3 (OWNER): no ambient or uploads credentials can be reached**
- `GoogleServiceAccountToken.credentials` builds `ServiceAccountCredentials` from the validated key fields only, with the token URI pinned to
  `ServiceAccountKey.TokenUri`. There is no `fromStream`, no `getApplicationDefault`, and no default chain.
- `GcsConnectorDriver.loadKey` = `credentialRepo.decryptForUse(config.credentialId, ownerId)` then `ServiceAccountKey.parse`. A `None` or a
  decryption failure is a curated `Left`.
- `git grep` for getApplicationDefault|GoogleCredentials|StorageOptions|ComputeEngineCredentials|fromStream|GOOGLE_APPLICATION_CREDENTIALS
  across `domain/connectors`, `services/sources` and `api` finds only pre-existing `FileSystem` imports and README/ServiceAccountKey comments.
  None of them is in the gcs path.
- `git diff 4f50199c2...HEAD -- backend/src/{main,test}/scala/com/helio/infrastructure/storage` is empty, so the uploads backend is untouched.
- `GcsNoAmbientCredentialsSpec`: I read it in full and ran it green.
  - Ambient credentials are made present and observable: GOOGLE_APPLICATION_CREDENTIALS names a fake key whose `token_uri` is the loopback
    stub, and GCE_METADATA_HOST points at the same stub.
  - A positive control proves that ADC reaches the stub.
  - With the real `loadKey` over a real repository and Flyway chain, a missing, undecryptable or malformed stored key is refused, and the stub
    sees zero requests.
  - A valid stored key's JWT `iss` is the stored key's email.
  - The red run against the ADC-fallback mutation is committed as `red-run/d4a-adc-mutation-in-loadkey.txt`.
- Production wiring (`ApiRoutesPipelineWiring.scala:101-102`) is the only `new GcsConnectorDriver` in main. It uses the credential repo and
  `featureGate.decide(GcsSource, _)`.

**Key never in a response or a log line (AC3, AC6)**
- The stored `data_sources.config` (`GcsConfigCodec.encode`) holds only bucket, objectKey, format, rowCap, credentialId and clientEmail. The key
  lives only in the encrypted `connector_credentials` row.
- `GcsSourceConfigPayload.fromDomain` sets `serviceAccountKey = None` and goes through `SecretRedaction.redact`. `credentialId` is not a payload
  field. Every response path (create, get, list, rename/PATCH and the MCP relay of those) goes through `DataSourceResponse.fromDomain`. That
  is the only `GcsSource` response arm (an inventory of every `BigQuerySource` site shows a matching gcs arm).
- `ServiceAccountKey.parse` refusals are two fixed strings. The driver, fetch and token logs print the exception class and status only.
- Live check (lane backend, owner tier): I created a source with a malformed key containing a marker. The response was
  `400 {"message":"The service-account key is not a valid Google service-account JSON key"}`. The marker does not appear in the backend log
  (`grep -c` = 0, and `private_key` = 0) or in the DOM after a UI submit.

**AC7 / C4 (OWNER): flag off for every tier, gating every entry point**
- `FeatureFlags.GcsSource.onFor = Set()`, and `all = Vector(GoogleSheets, GcsSource)`. Readiness is on CONNECTOR_MASTER_KEY/_ID
  (`FeatureFlagWiring`), and names are logged, never values.
- Gates by entry point:
  - tile: brand `feature = Some(GcsSource)`, plus `BRAND_FORMS.gcs.feature = "gcsSource"`, and no fallback brand;
  - create, infer, test: `whenOn` -> `featureGate.require` first;
  - config edit: flag first;
  - every read (preview, refresh, sample, pipeline run, and scheduled run via `apiRoutes.pipelineRunService`, `Main.scala:331`): the driver's
    `ownerGate`, which fails closed (`None` = unavailable; a driver with no gate refuses).
- Live, free tier on the lane backend: `/api/connector-brands` has no `gcs` entry, and create, infer and test on `gcs` each return
  `403 {"code":"FEATURE_OFF"}`. After setting the throwaway user to owner by exact id: `/me` shows `gcsSource:true` and the brand lists
  `object_storage`.

**AC5: large objects refused before and while reading**
- `ObjectStorageRead.read` refuses `stat.size > caps.maxBytes` before the permit and before any media request. The size is a strict JSON string
  of digits; anything else is refused.
- The read then runs under `LargeReadGate.withPermit`, with an `ended()` re-check. `GuardedObjectFetch` uses `entity.toStrict(timeout, maxBytes)`,
  so a declared or streamed overrun fails while reading. Non-2xx bodies are discarded, and 3xx is a failure. The metadata read is capped at
  4 KiB. Rows are charged to the rows pool.
- Specs: GcsConnectorDriverSpec "size" (3 tests) and GuardedObjectFetchSpec all pass.

**AC4 read-only:** the scope is `devstorage.read_only`. Requests are GET only (`HttpRequest(uri, headers)`, default method), and the specs
assert that only GETs are recorded across create, preview, refresh and run.

**C1 / V168:** the file only drops and re-adds the CHECK with V167's exact list plus `'gcs'`. `git ls-tree origin/main` (fetched just now, at
4f50199c2) tops out at V167, so V168 is free. GcsSourceServiceSpec "the V168 migration" runs the real chain.

**C5 brand:** `brand-check.md` records the guideline pages and the approval-form requirement. The tile is a generic lucide `Cloud` with
`LogoUsage.NoThirdPartyMark`, in the existing registry (`ConnectorBrandRegistry`, `brandForms.ts`, fixtures).

**AC1, AC9, AC10:** service and run-path specs cover create, infer and store; preview; refresh; and a pipeline run, all against the loopback
stub with no real endpoint. The uploads specs (GcsFileSystemSpec and the LocalFileSystem specs) pass unchanged.

**File length:** every file this PR grows, checked against the base:
- No source file passes 400. The largest is SourceReadLimits.scala, 386 -> 393.
- `schemas/sources/data-source.schema.json` grows 439 -> 468, from an already-over base (see the notes).

**UI / design judgment (DESIGN.md), lane servers on 5996/8903, lane DB, `gcsSource=owner`, a throwaway example.test user (deleted afterwards by
exact id with `buildUserDeleteSql`)**
- Picker: the Cloud Storage tile sits after BigQuery and before Sheets, uses the same tile component and icon weight as its siblings, and wraps
  its two-line label the same way BigQuery's does.
  - Dark: `.../skeptic-final/01-picker-light.png` (the file name is wrong; the capture is the dark theme) and `.../02-gcs-form-dark.png`.
  - Light: `.../06-gcs-form-light.png`.
- Form: it uses the shared `FormField`, `TextField`, `Select` and `Textarea mono`. Hints use the FormField hint style, and the gap is
  `var(--space-4)`, a token, with no hardcoded values.
  - The footer (borderless Cancel, bordered Test connection, primary Create) matches the sibling Sheets form, which also owns its footer
    (`.../03-gcs-form-dark-bottom.png` vs `.../05-sheets-form-dark-bottom.png`).
  - The native file input is the same pattern BigQuery uses.
- Refusal state: the curated message renders as `p[role=alert]`, and focus moves to it (`document.activeElement` = `P[alert]`). The key
  textarea is cleared. There is no horizontal overflow at 1440 or 375 (`.../07-gcs-refusal-light.png`, `.../08-gcs-refusal-light-375.png`).
- Light/dark parity holds. The only console error is the expected 400 from the refused create.
- All screenshots are persisted under `/home/matt/Development/helio/.concertino/runs/HEL-564/evidence/.concertino/scratch/HEL-564/skeptic-final/`.
  The claims above rest on screenshot content, not on mtimes.

### Verdict: CONFIRM

### Non-blocking notes
- **File length, for the driver to rule on.** `schemas/sources/data-source.schema.json` was 439 lines on main and is 468 here.
  - CONTRIBUTING.md's split rule names *source files*. This is a JSON Schema contract, and HEL-504 and HEL-527 each grew this same file past
    400 without a split, so I do not treat it as a Fix-in-PR breach.
  - Evaluation-2's line "No changed file grows past ~400 lines" is literally inaccurate for this file.
  - If the owner reads the rule as covering schemas, the fix is moving the per-kind `$defs` into their own schema files.
- Design D7 said to widen `BrandFormProps` from the Sheets props type to a shared one. It is still `BrandFormProps = GoogleSheetsSourceFormProps`
  (`brandForms.ts:14`). This is cosmetic: GcsSourceForm uses a subset of those props.
- Test connection with a malformed key shows the generic "could not run" text instead of the server's curated 400 message. BigQuery does the
  same; this is a shared follow-up candidate (MINOR).
- The source detail panel's Preview button says "not supported" for `gcs`, as it does for sql and bigquery. The preview API works. This is a
  shared follow-up candidate (MINOR).
- Redaction "red first" is a compile-failure red (the types did not exist yet). The redaction is structural (the key is never in the domain
  config or the payload projection), so the risk is low.
- Pre-existing, not this change: evaluation-2's `SourceSameHashRequestRoutesSpec` -> `DataSourceRoutesRowsAppendSpec` order dependence on main
  (BUG, Medium follow-up triage).
