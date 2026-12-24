## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: `cb5ad311503ffcb6d87c70278e95d960a504fad0`. HEAD is the same as origin/main after a fresh `git fetch`. The change dir is untracked planning output.
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/s3-source-connector/HEL-568`.

Read in full:
- the driver brief p568.txt; its OWNER rulings are binding;
- ticket.md, proposal.md, design.md, proofs.md, tasks.md and brand-check.md;
- the three spec deltas;
- skeptic-design-1.md, read as a set of claims.

The Pekko checks below come from my own extraction of `pekko-http-core_2.13-1.1.0-sources.jar` (coursier cache) into
`.concertino/scratch/HEL-568/skeptic-d2/src/`. I did not reuse round 1's partial copy.

### What I verified (with evidence)

**Round-1 CRs: closed, not just re-worded**

| CR | Status | Evidence |
| --- | --- | --- |
| CR1 | Closed | D3 (design.md:32-41), spec "absent, zero or malformed size" (spec.md:133-135) and task 4.5 all specify the size rule: `declaredSize` comes only from `HttpEntity.Default(_, n, _)`, and anything else is refused. This is sound against `HttpResponseParser.scala:182-193`. For HEAD, `Content-Length > 0` gives `Default(ct, n, Source.empty)`, and every other case gives `finishEmptyResponse()`. A 204 or 304 never reaches the HEAD arm (`statusCode.allowsEntity`), so it also gives `None` and is refused. Refusing a zero-byte object is stated honestly as a consequence in D3, the spec Requirement text and Risks. This is stricter than GCS, which accepts size 0, but it fits within `ObjectStoreSession.stat`'s contract (ObjectStoreClient.scala:18). See the note on message wording below. |
| CR2 | Closed | D5 and P2. I confirmed the mechanism in Pekko 1.1.0. (a) `HttpRequestRendererFactory.scala:49-56` writes a `Raw-Request-URI` value verbatim as the request target, and `:98` never renders that header. (b) `PoolInterface.scala:172-177` replaces the uri with `toHttpRequestTargetOriginForm` but keeps the headers, so the raw header survives the pool. (c) `reference.conf:113` has the server-side `raw-request-uri-header` setting the stub needs. (d) The egress guard still sees the real host: `GuardedObjectFetch.get` passes the full `url` to `validateAndResolve` (`new URI(url)`, ContentSourceEgressOps.scala:75). `singleRequest` keys the pool on `request.uri.authority.host` (Http.scala:686). `pinnedTransport` changes only the TCP address (ContentSourceSupport.scala:121-151). P2's mutation, sending without the raw header, lands on a real path: Pekko re-renders `%2B` as `+` (round 1, `Uri.scala:1020-1028`), so the stub's recomputed signature differs and it answers 403. |
| CR3 | Closed | I re-ran `skeptic-d1/sigv4.cjs`. get-vanilla with `host;x-amz-date` gives `bb579772…7e63` / `5fa00fa3…fbf31`. The S3 GetObject example gives `7344ae5b…6972` / `f0e8bdb8…db41`, which matches AWS's published value. P1 now uses the right signed-header set for each vector, and D4 takes the list as a signer input. The `Authorization` header is specified byte-exact as a raw header. |
| CR4 | Closed | P3 scans `build.sbt` only for `software.amazon`/`awssdk`. It has an explicit file list and the widened forbidden names. The helper is added to `GcsNoAmbientCredentialsSpec`'s list (that spec's lines 160-168 hold today's 7-file list). But see CR2 below on the "unedited" wording. |
| CR5 | Closed | P3 has one mutation per leg (env, file, metadata), each in the key-load path, each with the assertion that turns red. It states why there is no positive control. The legs are failable: (i) and (ii) produce a recorded request (the zero-request assertion fails) or a foreign `Credential=` (the positive test fails). (iii) produces a recorded GET. One caveat for the executor, not a revision: the (iii) mutation has to reach the stub. A GET routed through `GuardedObjectFetch` with the production `isBlocked` would be blocked on loopback, record nothing and stay green. The "each run red and committed" rule makes that visible. |
| CR6 | Closed | P4 widens what must be absent: secret, signing key, signature, full `Authorization` and string to sign. It covers DEBUG log lines, every `Left` and the three `toString`s. The mutation (log the `Authorization` header at DEBUG) is failable. See the note on `pekko.loglevel`. |
| CR7 | Closed | Risks now lists `DataSourceRepository.scala` and `FeatureFlagSheetsRoutesSpec.scala`. P5 lists the named arms and the exact-equality flag consumers. It also tells the executor to re-run `git grep gcs` and give every hit an `s3` decision. My own `git grep -il gcs` also finds `InProcessPipelineEngine.scala`, `PipelineRunService.scala`, `DataSourceService.scala`, `Main.scala`, `DataSourceProtocol.scala` and `DataSourceResponses.scala`. The grep instruction covers them. |
| CR8 | Closed | spec.md:72-73: access key is 3 to 128 printable ASCII characters, with no whitespace, `/`, `,` or `=`. `minioadmin` fits. |

**Other checks**

- **Host signed vs Host sent (review ask 1). This is a NEW defect, CR1 below.** Pekko sets the request's Host as a default header,
  `Host(hcps.host, Uri.normalizePort(port, scheme))` (PoolInterface.scala:172). `hcps.host` is `request.uri.authority.host.toString`
  (Http.scala:686), and Pekko's URI parser lowercases a reg-name host (`UriParser.scala:241-245`, `UPPER_ALPHA ~ appendLowered()`).
  `normalizePort` drops `:443` for https.
  - D4 says only "host (with the port when it is not the scheme default)". It does not say where that value comes from.
  - The spec's endpoint rule (spec.md:71) does not require a lowercase host, and the egress host charset (`ContentSourceSupport.scala:118`) allows
    uppercase.
  - So `endpoint = https://MinIO.Example.com` would be signed as `MinIO.Example.com` and sent as `minio.example.com`, and the store would answer
    403 "access refused".
  - P2 cannot catch this, because the loopback stub base (`127.0.0.1:<port>`) bypasses the URL builder (D5).
  - The fix: a client-supplied `Host` header wins over the default. `withDefaultHeaders` skips a header that is already present
    (HttpMessage.scala:111-115), and the renderer renders an explicit `Host` (HttpRequestRendererFactory.scala:86-88, 107-109).
- **Canonical encoding (review ask 1).** D4/P1 cover space → `%20`, `+` → `%2B`, `%` → `%25`, `~` kept, `//` kept as an empty segment, and
  UTF-8 `é` → `%C3%A9` (uppercase hex), with one-pass S3 encoding (no double encoding). `.`/`..` segments are refused at validation, so Pekko's
  `collapseDotSegments` on the parsed `uri` never matters.
  - The payload hash is in both places: D4, and the P1 mutation that swaps the last line for `UNSIGNED-PAYLOAD`.
  - Secret reach: P4 covers logs, `Left`s and `toString`s.
  - I checked whether Pekko's own DEBUG output could leak. `debugString` is `method + uri.path` only (`impl/util/package.scala:94-97`). So
    Pekko's pool DEBUG lines carry no headers.
- **Ambient-credential owner ruling (ask 2).** The refusal cases (missing, undecryptable, malformed) run over the real
  `ConnectorCredentialRepository`, and the positive test checks the stored id against the env and file ids. With no SDK on the class path and
  the scan guard in place, the owner's "refused with ambient present" is provable, and each mutation is failable on the real key-load path.
- **Extraction and the GCS guard (ask 4).**
  - `GcsConnectorDriver` (:78-219) keeps `loadKey`/`accessToken`/`tokenTransport`/`storageBase` as GCS-specific protected hooks. The
    vendor-neutral parts are `withClient` (deadline, owner gate, recover), `readRows`, `RowsUnit.run` and `ownerOf`, with GCS-specific messages.
    An extraction that keeps the protected hooks and the constructor can leave `GcsConnectorDriverSpec`/`GcsNoAmbientCredentialsSpec` behaviour
    unedited.
  - The additive file-list entry keeps the GCS guard from shrinking, and with it the plan is enough.
  - But "GCS specs unedited" is no longer literally true, and three places in the plan still say it is (CR2).
- **Migration.** `git ls-tree origin/main …/db/migration/` after a fetch: the highest version is V168. V169 is still free.
- **Brand.** The registry order today is `gcs` (:37) then `google_sheets` (:50). The spec places `s3` between them. The brand-check reasoning
  is unchanged from round 1 and still conservative and correct.

### Verdict: REFUTE

Every round-1 CR is genuinely closed, and the Raw-Request-URI mechanism holds in Pekko 1.1.0. Two narrow items remain:
- an unspecified Host source in the security-sensitive signer, which the planned stub structurally cannot catch;
- an internal contradiction that a downstream gate would trip over.

Both are wording-level fixes to design.md, proofs.md and tasks.md.

### Change Requests

1. **D4/D5 and P2: specify that the signed `host` value is the `Host` Pekko sends, and prove it outside the loopback base.** Pick one
   mechanism and state it:
   - (a) The client sends an explicit `Host` header built from the same value it signs. Pekko then does not add its default
     (HttpMessage.scala:111-115) and renders it as given (HttpRequestRendererFactory.scala:86-88, 107-109).
   - (b) Lowercase the endpoint host at validation, and derive the signed host from Pekko's own parse, `Uri(url).authority` with
     `Uri.normalizePort`. That parse lowercases (UriParser.scala:241-245) and drops a default `:443`, the same way PoolInterface.scala:172 does.

   Then add unit cases to the URL-builder/signer tests (D5 already tests the builder on its own):
   - `https://MinIO.Example.com` (an uppercase host);
   - `https://r2.example.com:443` (an explicit default port);
   - `https://minio.example.com:9443` (a non-default port).

   Each must assert that the signed `host:` line equals the Host value on the request that `GuardedObjectFetch` passes to Pekko. Also add a
   mutation shown red: sign the user-typed host verbatim.
2. **C6, task 2.6 and D2 contradict P3 and Risks on "GCS specs unedited".**
   - tasks.md:8 (C6) says "GCS specs unedited", task 2.6 (tasks.md:23) says "GCS specs unedited", and design.md:28 says "every GCS spec passing
     UNEDITED".
   - But proofs.md P3 (:205-206) and Risks (design.md:125-126) require one additive entry in `GcsNoAmbientCredentialsSpec`'s scanned file list.
   - Make all five places say the same thing: GCS specs are unedited except that one additive file-list entry in `GcsNoAmbientCredentialsSpec`,
     which only adds a file to the scan and changes no assertion.

   Without this, an evaluator reading C6 literally either fails a correct implementation or waves through a wider GCS spec edit.

### Non-blocking notes

- **Zero-byte wording.** For a genuinely empty object, `BadSizeMessage` ("size could not be read") is technically true but unhelpful. If the
  S3 client keeps its own text, consider "The object is empty or its size could not be read". `ObjectStorageRead.BadSizeMessage` itself must
  stay unedited (C6).
- **P4 and Pekko logging.** `application.conf` sets `pekko.loglevel = INFO` with `Slf4jLoggingFilter`. A logback-only DEBUG level does not make
  Pekko emit DEBUG. For "org.apache.pekko included" to be non-vacuous, the spec's ActorSystem must set `pekko.loglevel = DEBUG`, and the test
  must assert that at least one Pekko DEBUG line (for example "Dispatching request") was captured, as a positive control.
- **Wrong region.** For a region mismatch on a virtual-hosted request, S3 usually answers `400` (AuthorizationHeaderMalformed), not 3xx, and a
  HEAD carries no body. Consider mapping 400 to the same "check the bucket's region" hint. D10 lists no 400 or 5xx text today, so state what
  they map to.
- **CR/LF in object keys.** S3 keys may contain CR/LF. The canonical encoder percent-encodes them, and that is what keeps the verbatim
  `Raw-Request-URI` (no validation in Pekko) free of header injection. Add a key with `\r\n` to the P1/P2 cases.
- **If-Match.** Have the stub answer 412 unless `If-Match` byte-equals the `ETag` it served, quotes included, so a dropped-quote bug shows
  up on the success path.
- **Env helper.** P3 says "the env-mutation helper HEL-564 added". That helper is private to `GcsNoAmbientCredentialsSpec` (:48-63). Copy it
  into the S3 spec, or extracting it becomes another GCS spec edit.
- **Temp files.** The P3 shared-credentials temp file should be a test temp file (as GCS's `newTempFile`), not "the scratch area".
- **`head` vs `get` shape.** `head` takes `rawTarget` as a parameter, while `get` stays unchanged and gets the raw target as a
  `Raw-Request-URI` entry in `headers`. That works, but name it in task 2.5 so the GET is not sent without it. P2 would catch that.
- **Stale scenario title (carried from round 1, still unfixed).** The connector-registry scenario title "Registry contains all seven kinds"
  (connector-registry spec:216) lists 10 kinds.
