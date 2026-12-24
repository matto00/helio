# HEL-568 proof obligations (companion to design.md; each is red first, raw output committed as .txt)

## P1 Signer known-answer vectors (D4)

Both were re-derived with node crypto by the orchestrator and, independently, by the design-gate skeptic
(`.concertino/scratch/HEL-568/skeptic-d1/sigv4.cjs`). A spec asserts the canonical request string, its SHA-256, and
the signature for each.

- get-vanilla (AWS SigV4 suite, vendored in botocore `tests/unit/auth/aws4_testsuite`, Apache-2.0). Key
  `AKIDEXAMPLE`, secret `wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY`, time `20150830T123600Z`, region `us-east-1`,
  service `service`, `GET /`, host `example.amazonaws.com`, signed headers `host;x-amz-date` (NO
  x-amz-content-sha256), payload hash `e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855`.
  Canonical request:
  `GET\n/\n\nhost:example.amazonaws.com\nx-amz-date:20150830T123600Z\n\nhost;x-amz-date\n<payload hash>`.
  Canonical-request hash `bb579772317eb040ac9ed261061d46c1f17a8133879d6129b6e1c25292927e63`, signature
  `5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31`, Authorization byte-exact
  `AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20150830/us-east-1/service/aws4_request, SignedHeaders=host;x-amz-date, Signature=5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31`.
- S3 GetObject (AWS S3 API reference, header-based auth example). Key `AKIAIOSFODNN7EXAMPLE`, secret
  `wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY`, time `20130524T000000Z`, region `us-east-1`, service `s3`,
  `GET /test.txt`, headers `host:examplebucket.s3.amazonaws.com`, `range:bytes=0-9`,
  `x-amz-content-sha256:<empty payload hash>`, `x-amz-date:20130524T000000Z`, signed headers
  `host;range;x-amz-content-sha256;x-amz-date`. Canonical-request hash
  `7344ae5b7ee6c3e7e6b0fe0640412a37625d1fbfff95c48bbb2dc43964946972`, signature
  `f0e8bdb87c964420e857bd35b5d6ed310bd44f0170aba48dd91039c6036bdb41`.
- S3-shaped encoding cases on the canonical URI: keys with space (`%20`), `+` (`%2B`), `%` (`%25`), `~` (kept),
  `//` (kept as an empty segment), UTF-8 (`é` -> `%C3%A9`), and CR/LF (`%0D%0A`: this encoding is what keeps the
  verbatim `Raw-Request-URI` free of header injection).
- Host cases (design D5): uppercase endpoint host, `:443`, `:9443`; the signed `host` equals what Pekko sends, asserted
  against LITERAL expected strings (`minio.example.com`, `r2.example.com`, `minio.example.com:9443`), never against a
  recomputed `Uri(url).authority`. Optional: one stub case with a mixed-case hostname resolved to 127.0.0.1 via
  `resolveHost`. Task 4.5/4.6 tests pin every curated message string exactly.
- Mutations shown red: encode `+` as `+`; drop `x-amz-content-sha256` from the canonical headers while keeping it
  signed; swap the payload hash on the last line for `UNSIGNED-PAYLOAD`.

## P2 Wire target equals signed target (D5, C8)

A loopback stub (test-only, `raw-request-uri-header = on`) recomputes SigV4 from the received raw request target, the
received `Host` header (with its non-default port) and the known test secret; on a mismatch it answers 403.
The stub answers 412 unless `If-Match` byte-equals the ETag it served, quotes included.
End-to-end through the real `S3ObjectStoreClient` + `GuardedObjectFetch` for keys with a space, `+`, `%`, UTF-8,
`//`, `~` and CR/LF: each read succeeds (the stub verified the signature) and the recorded raw target equals the canonical
URI. Keys with a `.` or `..` segment are refused at validation (400, no request). Mutation shown red: send without
the `Raw-Request-URI` header (the `+` key then fails the stub's check).

## P3 Ambient credentials (D8, C3, C8)

Setup: a copy of the env-mutation helper (private to `GcsNoAmbientCredentialsSpec` :48-63; copied into the S3 spec,
not extracted, so the GCS spec stays unedited) sets `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`;
`AWS_SHARED_CREDENTIALS_FILE`/`AWS_CONFIG_FILE` name a test temp file (GCS's `newTempFile` style) with a DIFFERENT key;
`AWS_EC2_METADATA_SERVICE_ENDPOINT`/`AWS_CONTAINER_CREDENTIALS_FULL_URI` name the recording stub. Real
`ConnectorCredentialRepository` over embedded Postgres, as `GcsNoAmbientCredentialsSpec` does.

- Refusal: stored keys missing, undecryptable, malformed -> curated refusal, stub records zero requests.
- Positive: valid stored keys -> every recorded `Credential=` carries the stored id, never the env or file id.
- One mutation per leg, each in the real key-load path, each run red and committed, naming the assertion that fails:
  (i) env: build a key from `AWS_ACCESS_KEY_ID`/`AWS_SECRET_ACCESS_KEY` when the stored one is missing -> the stub
  records a request whose `Credential=` is the ambient id; (ii) file: parse the file named by
  `AWS_SHARED_CREDENTIALS_FILE` -> a request signed with the file's id; (iii) metadata: GET the endpoint named by
  `AWS_CONTAINER_CREDENTIALS_FULL_URI` -> the stub records that GET (the mutation must bypass or be allowed past
  the loopback egress block, e.g. a direct HTTP call or the test's `isBlocked` hook, or it records nothing and the
  red run is vacuous; the executor shows the stub's recorded GET in the red output).
- No positive control (unlike GCS's ADC test): no code path that honours ambient AWS credentials exists.
- Source-scan guard (red under a mutation that adds one name):
  - `backend/build.sbt` scanned ONLY for `software.amazon` and `awssdk` (it has `sys.env` legitimately).
  - Explicit file list: `AwsSigV4`, `S3AccessKey`, `S3ObjectStoreClient`, `S3ConnectorDriver`, `SourceS3Ops`, the
    extracted shared object-storage driver helper, `GuardedObjectFetch`, `ObjectStorageRead`. Forbidden names:
    `software.amazon`, `awssdk`, `AWS_ACCESS_KEY_ID`, `AWS_SECRET_ACCESS_KEY`, `AWS_SESSION_TOKEN`,
    `AWS_SHARED_CREDENTIALS_FILE`, `AWS_CONFIG_FILE`, `AWS_CONTAINER_CREDENTIALS`, `AWS_WEB_IDENTITY_TOKEN_FILE`,
    `AWS_EC2_METADATA`, `169.254.169.254`, `sys.env`, `System.getenv`, `System.getProperty`, `user.home`, `.aws/`,
    `infrastructure.storage`.
  - The extracted helper is also added to `GcsNoAmbientCredentialsSpec`'s file list (additive), so the GCS guard does
    not shrink.

## P4 Secret-leak proof (D4)

Across every D10 failure case and a successful read, with all loggers at DEBUG (`org.apache.pekko` included,
captured with the existing logback `ListAppender` pattern, e.g. `ApiRoutesDataSourcesSpec.scala`): the secret, the
signing key (hex), the signature, the full `Authorization` value and the string to sign are absent from every
captured line, from every `Left` message, and from the `toString` of `S3AccessKey`, the signer's result type and the
client session. The spec's ActorSystem sets `pekko.loglevel = DEBUG`, and the test asserts at least one Pekko DEBUG
line was captured (positive control, so the absence check is not vacuous). Mutation shown red: log the
`Authorization` header at DEBUG.

## P5 Footprint the executor must touch (skeptic-design-1 CR7)

- Kind arms next to `gcs`: `SourcePreviewRoutes.scala` (:66, :104), `SchemaShells.scala` (:67), `SourceRoutes.scala`,
  `DataSourceWriteOps.scala` (:54), `DataSourceRepository.scala` (:96, :153), `ApiRoutesPipelineWiring.scala` (:102),
  `SourceConfigEditService.scala`, `SourceRefreshPreviewOps.scala`, `SourceSampleService.scala`, engine files of D10,
  `WorkspaceTeardownRepository.scala`, `SourceCredentialLinks.scala`, `PatchSetPreviewSourceProjection.scala`;
  frontend `dataSourceServiceCreate.ts` (:251-252), `AddSourceModalTypes.ts` (:10), `dataSourceService.ts` (:83).
  The executor re-runs `git grep -n "Gcs\|gcs"` over `backend/src/main`, `frontend/src`, `schemas`, `e2e` and gives
  every hit an `s3` decision.
- Exact-equality flag-map consumers that must gain `s3Source`: `e2e/hel2216-feature-flag-sheets-tile.spec.ts`
  (:49, :58), `FeatureFlagPayloadConsistencySpec.scala` (:45), `FeatureFlagSheetsRoutesSpec.scala` (:57-66),
  `FeatureFlagTestSupport.scala`, `shared-test-fixtures/feature-flags/me-*.json` (6 files).

## P6 One aborting deadline per request (design D3a, C9)

Against a real loopback socket server (not a Pekko stub), red first on the code of 45615bcc5, raw output committed:

- (a) accepts and never sends a byte: `get` and `head` each end within the deadline plus a small margin.
- (b) sends headers just before the deadline, then trickles body bytes: `get` ends at the one deadline, not at
  headers + timeout. A `head` answer has no body; its case is headers trickled one byte at a time.
- In each case: the typed failure is returned, the server sees the connection close (EOF or reset on its socket)
  within a bounded wait, and, through `ObjectStorageRead` with a real one-permit `LargeReadGate`, the permit can be
  taken again. Asserted on events with bounded waits, never on a bare sleep.
- Mutation shown red: the deadline replaced by a timer raced against the future with no connection teardown (the
  "server sees the close" assertion must go red).
