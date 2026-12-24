## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: `cb5ad311503ffcb6d87c70278e95d960a504fad0` (HEAD = origin/main; the change dir is untracked planning output).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/s3-source-connector/HEL-568`.
Inputs read in full: the driver brief p568.txt, ticket.md, proposal.md, design.md, tasks.md, brand-check.md, the three spec deltas.
I treated the orchestrator's re-derivation and the driver's claims as claims to verify.

### What I verified (with evidence)

- **Seam (ask 3).** I read `ObjectStoreClient.scala` (29 lines), `ObjectStorageRead.scala` (65), `GuardedObjectFetch.scala` (74),
  `GcsConnectorDriver.scala` (220) and `GcsObjectStoreClient.scala` (93).
  - `GuardedObjectFetch.get` returns `Array[Byte]` only and never returns response headers. So the additive `head` (D3) is justified:
    S3's size and ETag come only from HEAD headers, and `ObjectStoreSession.stat()` has to get them somehow.
  - `GcsConnectorDriver` holds vendor-neutral logic: the deadline with `firstCompletedOf`/`pattern.after`, the owner gate, the rows-pool
    `RowsUnit.run` with `charge`, `readRows`/`fetchInUnit`/`inferSchemaWithKey`/`testWithKey`. The GCS-specific parts are the messages, `loadKey`,
    `accessToken` and the client constructor. Extracting the shared part is justified. Copying it would be a fork.
  - HEL-564's claim that S3 needs "only a client" is false as written. S3 needs a client, a HEAD, a signer and a driver. The design states this
    correctly.
- **Pekko HEAD / Content-Length (ask 3).** I read `pekko-http-core_2.13-1.1.0-sources.jar` (the version in `backend/build.sbt:259`) from the
  local coursier cache, extracted to `.concertino/scratch/HEL-568/skeptic-d1/`.
  - `HttpResponseParser.scala:185-193`: for a HEAD request, `Content-Length > 0` gives `HttpEntity.Default(ct, n, Source.empty)`. Any other case
    (`Content-Length: 0` **or no Content-Length at all**) goes to `finishEmptyResponse()`, which gives `HttpEntity.Empty`/`HttpEntity.empty(ct)`
    (`HttpMessageParser.scala:396-397`). `contentLengthOption` is `Some(0)` for both.
  - `HttpMessageParser.scala:172`: `Content-Length` is consumed into `clh` and is not added to `headers`. The design's "not in
    `response.headers`" is correct.
  - `HttpHeaderParser.scala:570-574`: a malformed modeled header, such as a non-numeric `Content-Length`, becomes a `RawHeader` after an
    illegal-header warning. `clh` is then `None`, so it also gives an empty entity with `Some(0)`. See CR1.
- **Pekko URI handling of the signed path (ask 1).** In the same sources:
  - `Uri.apply(String)` → `UriParser.parseUriReference` → `createUriReference` calls `collapseDotSegments` when there is a scheme
    (`UriParser.scala:381-383`, `Uri.scala:890-915`). Segments are decoded first, so `.`, `..`, `%2E` and `%2E%2E` all collapse.
  - `UriRendering.renderPath` (`Uri.scala:1020-1028`) re-encodes each decoded segment with `pchar-base`, which keeps sub-delims. So `%2B` in
    the URL string goes on the wire as `+`.
  - The request renderer honours a `Raw-Request-URI` header verbatim (`HttpRequestRendererFactory.scala:49-56`).
  - Result: unless the plan changes how the request target is built, what Pekko sends is NOT the canonical URI the signer signed. See CR2.
- **SigV4 vectors (ask 1).** I recomputed with node crypto. The script and output are in `.concertino/scratch/HEL-568/skeptic-d1/sigv4.cjs`,
  and anyone can re-run it with `node sigv4.cjs`.
  - get-vanilla, signed headers `host;x-amz-date`: canonical-request hash `bb579772…7e63`, signature `5fa00fa3…fbf31`. These match the design.
  - get-vanilla with `x-amz-content-sha256` added to the signed headers, which is D4's fixed set `host;x-amz-content-sha256;x-amz-date`:
    `bd2af82b…f823` / `726c5c48…1642`. These do NOT match. D4 contradicts its own known-answer test (CR3).
  - AWS's published S3 GetObject example (examplebucket, `/test.txt`, `range:bytes=0-9`, `20130524T000000Z`, us-east-1, `s3`,
    secret `wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY`): canonical-request hash `7344ae5b7ee6c3e7e6b0fe0640412a37625d1fbfff95c48bbb2dc43964946972`,
    signature `f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41`. This is a real S3-service vector with the payload hash both in
    `x-amz-content-sha256` and on the canonical request's last line.
- **Ambient-credential proof (ask 2).** I read `GcsNoAmbientCredentialsSpec.scala` (171 lines): the env-mutation helper (reflection on
  `System.getenv`'s map), a real `ConnectorCredentialRepository` over embedded Postgres, a positive control, and a file-list source scan.
  - `backend/build.sbt` contains `sys.env` at lines 136, 138, 154, 188, 207, 224 and 254. D8(b) scans `build.sbt` for `sys.env` (CR4).
  - No AWS SDK in `build.sbt` or `backend/src` (`git grep software.amazon|awssdk`: 0 hits). The "no static credentials provider" correction
    holds.
- **Flag (ask 4).** `git grep gcsSource|GcsSource` gives these entry points:
  - `ApiRoutesPipelineWiring.scala:102` (driver owner gate)
  - `SourceRoutes.scala:52` (create dispatch) and `SourcePreviewRoutes.scala:66,104` (infer/test dispatch)
  - `SourceGcsOps.scala:29` (`featureGate.require` first)
  - `SourceConfigEditService.scala:55-56`
  - `ConnectorBrandRegistry.scala:45`, `brandForms.ts:30` and `connectorBrands.ts:47`
  - `FeatureFlagWiring.scala:27` (readiness)
  - `SourceReadLimits.scala:122` (`isLimitError`)
  - `scripts/e2e-backend.sh:82`

  D9 and tasks 2.9/2.11 cover each one, by name or as "route wiring". The parity is sound.
- **Migration (ask 4).** `V168__add_gcs_source_type.sql` lists `('rest_api','csv','dataset','sql','text','pdf','image','bigquery','gcs')`. The
  planned V169 list is exactly that list plus `'s3'`. `git ls-tree origin/main …/db/migration/`: the highest version is V168, so V169 is free
  today. Correct.
- **HEL-2238 overlap (ask 5).** `git diff origin/main...origin/bug/create-root-schema-double-parse/HEL-2238`:
  - It touches `SourceService.scala` (+18/−6), `CreateSourceEnvelope.scala` (adds `buildRestWritten`/`buildSqlWritten`; the generic `build`,
    which `SourceGcsOps.scala:60` uses, is unchanged) and `DataSourceRepository.scala` (+12, near lines 26 and 182).
  - It also touches `FeatureFlagSheetsRoutesSpec.scala`.
  - The plan's SourceService footprint (one field plus one mixin, the GCS pattern at `SourceService.scala:59-66`) is minimal.
  - The plan does not disclose that `DataSourceRepository.scala` (gcs arms at :96/:153) and `FeatureFlagSheetsRoutesSpec.scala:57-66` must
    also be edited (CR7).
- **File sizes (ask 6).**

  | File | Lines |
  | --- | --- |
  | `SourceDetailPanel.tsx` | 379 |
  | `dataSource.ts` | 370 |
  | `SourceService.scala` | 345 |
  | `DataSourceResponses.scala` | 290 |
  | `DataSource.scala` | 329 |
  | `SourceReadLimits.scala` | 393, not named in the plan; D10 adds a `rowCap` arm and an `isLimitError` term there |

  D13 and task 6.1 apply the general split rule. That is adequate, with a note below.
- **Brand.** brand-check.md quotes the AWS guidelines (Sec. 3(d), 4, 13 and 17). A generic icon with a plain-text label is the conservative
  reading the owner ruling asks for when permission is not confirmed. I did not re-fetch the pages (no network calls at this gate). The
  decision is safe either way.
- **Exact-equality flag consumers.** These assert the `/me` features map exactly and break when `s3Source` is added:
  `e2e/hel2216-feature-flag-sheets-tile.spec.ts:49,58`, `FeatureFlagPayloadConsistencySpec.scala:45`, `FeatureFlagSheetsRoutesSpec.scala:57-66`,
  `FeatureFlagTestSupport.scala:14` and `shared-test-fixtures/feature-flags/me-*.json` (6 files). The plan names only the fixtures and the e2e
  flag list (CR7).

### Verdict: REFUTE

The plan is close: the seam reasoning, the flag parity, the migration and the owner rulings are sound. But the security-sensitive core (D3, D4
and D8) has defects that would either ship a signer whose wire request differs from what it signed, or certify guarantees the code cannot give.
All of them are cheap to fix now and expensive to find in execution.

### Change Requests

1. **D3/D7 and the spec "Size is capped" requirement: a missing or malformed `Content-Length` cannot be detected through
   `entity.contentLengthOption`.** Pekko 1.1.0 gives `Some(0)` for a HEAD with `Content-Length: 0`, with no `Content-Length`, and with a
   non-numeric one (see the evidence above). As designed, D7's "missing/non-numeric `Content-Length` → `BadSizeMessage`" and the spec's "A
   missing or malformed size … SHALL be a refusal" cannot be met, and a task 4.4 "bad size" test would either fail or pass for the wrong reason.
   Revise D3/D7 to specify:
   - the extraction: only `HttpEntity.Default(_, n, _)` counts as a declared size `n`; a raw `content-length` header in `headers` (malformed)
     is `BadSize`;
   - a decision for the empty-entity case: either refuse it (an empty object is refused, which is honest, because a missing size and a size of
     0 cannot be told apart), or accept it as size 0 and reword the spec scenario, relying on the GET cap;
   - stub tests for each of: `Content-Length` absent, `0`, non-numeric, and over the cap.
2. **D4/D5: the wire request target must equal the signed canonical URI, and the plan must say how.**
   - `HttpRequest(uri = url)` parses the URL with `collapseDotSegments`, so an object key with a `.` or `..` segment (`reports/./q1.csv`,
     `a/../b.csv`, or `%2E%2E`) is signed as written but sent collapsed.
   - Pekko re-renders `%2B` as `+`.
   - "No normalisation" in D4 therefore holds for the canonical string only, not for the request.

   Specify one mechanism:
   - send the canonical path verbatim with a `Raw-Request-URI` header (honoured at `HttpRequestRendererFactory.scala:49-56`), keeping the
     `url` passed to the egress guard for host validation; or
   - refuse keys with `.`/`..`/empty segments at validation and prove the remaining encodings survive Pekko.

   Then replace "the stub verifying the header shape" (Risks) with a **signature-verifying stub**:
   - Configure the stub server with `raw-request-uri-header = on`.
   - Have it recompute SigV4 from the raw request target and the received `Host` header (including the non-default port the loopback stub
     uses), using the known test secret.
   - Have it answer 403 on a mismatch.

   Assert it end to end for keys containing a space, `+`, `%`, UTF-8, `//`, `.` and `..` segments, and `~`. Canonical-string assertions alone
   cannot catch transport rewriting.
3. **D4: the signed-header set contradicts the cited known-answer vector, and an S3-service vector is needed.**
   - get-vanilla's published values (`bb579772…`, `5fa00fa3…`) are reproducible only with signed headers `host;x-amz-date`. With D4's fixed
     `host;x-amz-content-sha256;x-amz-date` the same inputs give `bd2af82b…` / `726c5c48…` (`skeptic-d1/sigv4.cjs`). Make the signed-header
     set a signer input, with the production caller fixed to `host;x-amz-content-sha256;x-amz-date`.
   - Add AWS's documented S3 GetObject vector: canonical-request hash `7344ae5b7ee6c3e7e6b0fe0640412a37625d1fbfff95c48bbb2dc43964946972`,
     signature `f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41`. It is the only vector that exercises the S3 service, the
     `x-amz-content-sha256` header, and the payload hash in both places against an external oracle.
   - Keep get-vanilla as the service-generic check.
   - Specify the exact `Authorization` rendering (a raw header: `AWS4-HMAC-SHA256 Credential=<id>/<scope>, SignedHeaders=<list>,
     Signature=<hex>`; Pekko's modelled `GenericHttpCredentials` may quote parameter values) and assert it byte for byte.
4. **D8(b): the source scan as written is red on day one.** `backend/build.sbt` contains `sys.env` seven times. Split the scan:
   - `build.sbt` is scanned only for `software.amazon` / `awssdk`.
   - The full forbidden list applies to an **explicit file list**, as `GcsNoAmbientCredentialsSpec` does, not to "the new S3 files". The list
     must include `AwsSigV4`, `S3AccessKey`, `S3ObjectStoreClient`, `S3ConnectorDriver`, `SourceS3Ops`, the extracted shared object-storage
     driver helper, `GuardedObjectFetch` and `ObjectStorageRead`.
   - Add to the forbidden names: `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`, `AWS_SHARED_CREDENTIALS_FILE`, `AWS_CONTAINER_CREDENTIALS`,
     `AWS_WEB_IDENTITY_TOKEN_FILE`, `169.254.169.254` and `user.home`.
   - The extraction moves code out of `GcsConnectorDriver.scala` into a file the GCS scan does not list. State that the new helper is added to
     `GcsNoAmbientCredentialsSpec`'s file list as an additive edit, or that the S3 scan is the guard for it. Otherwise "GCS specs unedited" (D2)
     silently shrinks the GCS guard.
5. **D8(a): make each ambient leg failable, or label it a guard.** With no SDK on the class path, nothing reads `AWS_SHARED_CREDENTIALS_FILE`,
   `AWS_CONFIG_FILE`, `AWS_EC2_METADATA_SERVICE_ENDPOINT` or `AWS_CONTAINER_CREDENTIALS_FULL_URI`. "Zero stub requests" under those settings
   cannot go red under the single planned mutation (`sys.env.get("AWS_ACCESS_KEY_ID")`). Name one mutation per leg, each in the real key-load
   path, each shown red, and record which assertion turns red in each case:
   - (i) env: a fallback that builds a key from `AWS_ACCESS_KEY_ID` and `AWS_SECRET_ACCESS_KEY`. It turns red because the stub records a
     request and `Credential=` carries the ambient id.
   - (ii) shared file: a fallback that parses the file named by `AWS_SHARED_CREDENTIALS_FILE`. It turns red because a request is signed with
     the file's key id.
   - (iii) metadata: a fallback that GETs the endpoint named by `AWS_CONTAINER_CREDENTIALS_FULL_URI`. It turns red because the stub records
     that GET.

   Also state that there is no positive control analogous to GCS's ADC test, and why.
6. **D4 secret-leak proof: widen what the test asserts is absent.** Today it asserts only "the secret". Per the review brief, assert that the
   secret, the signing key (hex), the signature, the full `Authorization` value and the string to sign are absent from:
   - logs captured at DEBUG for all loggers, `org.apache.pekko` included;
   - every `Left` message across the D10 failure cases;
   - the `toString` of `S3AccessKey`, the signer's result type and the client session.

   Name the capture mechanism (the existing `ListAppender` pattern, e.g. in `ApiRoutesDataSourcesSpec.scala`).
7. **Footprint and enumeration gaps.**
   - (a) The overlap disclosure (Risks) omits `DataSourceRepository.scala` (gcs arms :96/:153; HEL-2238 edits :26/:182) and
     `FeatureFlagSheetsRoutesSpec.scala:57-66` (HEL-2238 edits it too). List both, and note the hunks are disjoint.
   - (b) Add the exact-equality flag consumers to tasks 2.11/4.6/5.2: `e2e/hel2216-feature-flag-sheets-tile.spec.ts:49,58`,
     `FeatureFlagPayloadConsistencySpec.scala:45`, `FeatureFlagSheetsRoutesSpec.scala:57-66` and `FeatureFlagTestSupport.scala`.
   - (c) Name the other kind arms D10/D13 omit: `SourcePreviewRoutes.scala:66,104`, `SchemaShells.scala:67`, `DataSourceWriteOps.scala:54`,
     `ApiRoutesPipelineWiring.scala:102`, `dataSourceServiceCreate.ts:251-252`, `AddSourceModalTypes.ts:10` and
     `dataSourceService.ts:83`.
8. **Spec: the `accessKeyId` rule contradicts the MinIO claim (AC4).** "16 to 128 characters of `A-Z a-z 0-9`" refuses typical MinIO keys:
   MinIO's minimum is 3 characters, the default is `minioadmin` (10), and user keys may contain other characters. Either widen the rule (for
   example 3 to 128 printable ASCII characters, excluding whitespace, `/`, `,` and `=`, which would break the `Credential=` field), or drop
   MinIO from the AC4 wording and the proposal.

### Non-blocking notes

- `SourceReadLimits.scala` is at 393 lines and D10 grows it. The general split rule covers it, but name it next to the others so the evaluator
  checks it.
- D5: the endpoint override is https-only, but the stub is http on loopback. Say which seam the AC4 test uses: the base override bypasses
  endpoint validation and the virtual-hosted/path-style choice. Unit-test the URL builder separately for virtual-hosted, dotted path-style and
  endpoint path-style.
- D3 `head(url, headers, timeout)`: the entity is discarded at once, so `timeout` bounds nothing on that path. The read deadline is the
  driver's `firstCompletedOf`. Drop the parameter or say what it bounds.
- connector-registry spec: the scenario title "Registry contains all seven kinds" is stale (it lists 10). Fix it while editing.
- HEL-583/HEL-587 still say "companion DataType". The planner already reported this to the driver.
