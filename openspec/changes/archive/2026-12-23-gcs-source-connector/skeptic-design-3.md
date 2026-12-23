## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed tree: `c7a0af5c916a3242480075663b67e55d9300f3de` (HEAD = origin/main after a fresh `git fetch`). The change dir is
untracked planning output. Here are the sha256 prefixes of the artifacts I judged, so this verdict is tied to their content:
- ticket.md `facd5e6763ddb07b`
- proposal.md `73ddd7c0e655a651`
- design.md `8d464b55ff2e5618`
- tasks.md `e756add7949cfcd5`
- brand-check.md `78b182b2836f0cf6`
- specs: connector-brands `27dbc7888694631c`, connector-registry `e7fabf999f9aa12d`, connector-spi `fc75408d29155b99`,
  gcs-source-connector `62c464cab25d6734`

I also read the driver brief p564.txt, the lane preamble and premise-validation.md. skeptic-design-1/2 I read as claims only.
Everything below was re-derived from the live tree.

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/gcs-source-connector/HEL-564`.
- **openspec**: `openspec validate gcs-source-connector --strict` printed `Change 'gcs-source-connector' is valid`.
  - The MODIFIED blocks keep every live scenario of the requirements they replace. I diffed the scenario headers against
    `openspec/specs/connector-registry/spec.md`, `connector-spi/spec.md` and `connector-brands/spec.md`, so no live
    scenario is dropped at archive time.
- **C1 / V168**: The highest migration on origin/main is V167 (`git ls-tree` sorted with `-V`).
  - V167's CHECK list is `('rest_api','csv','dataset','sql','text','pdf','image','bigquery')`. The Migration Plan uses that
    list plus `'gcs'`, so it only widens the CHECK.
  - `connector_credentials` has no name/kind constraint in any migration, so the `gcs:<id>` prefix needs none.
- **Round-2 CR1 is fixed**: tasks.md 2.6 now reads "15 s total deadline with D6 (a)-(c) permit semantics", which agrees
  with D6 and with the spec (shorter than 20 s). `application.conf` confirms the general request-timeout is Pekko's 20 s default.
- **Round-2 CR2 is fixed, and the permit behaviour it depends on is real**:
  - `LargeReadGate.withPermit` releases only when the inner future completes (`LargeReadGate.scala:25-30`). So (a) "the
    permit stays held until the work returns" is how the shared gate actually behaves.
  - The permit is really taken. `CsvLimits.maxBytes` = 15 MiB (`CsvLimits.scala:21`), and the system default is
    `RestResponseReads.maxStrictBytes` = Pekko's `max-to-strict-bytes` (8 MiB; not overridden in `application.conf`). The
    limit passed is above the default, so the gate engages. The (b) "permit granted after the deadline" test therefore
    has something to exercise.
  - `BigQueryReader.scala:63`'s `ended` check is a real precedent for (b).
  - (c) matches BigQuery's `held.close()` at the deadline (`BigQueryConnectorDriver.scala:182-185`).
- **Byte cap is feasible (D3)**: `toStrict(timeout, maxBytes)` with an explicit limit bypasses the 8 MiB config default.
  This is probe-confirmed in `ContentSourceSupport.scala:48-62` and used by `RestRequestIssuer.scala:132` up to the
  16 MiB ceiling, so a 15 MiB cap works.
- **Parse layer (C2)**:
  - `ObjectFormatParser.parse(bytes, explicit, objectKey, caps)` covers CSV/JSON/NDJSON/Parquet. It has no production caller.
  - The README contract ("Parsing object bytes": refuse over `maxBytes`, `withPermit(maxBytes, default)`, blocking,
    register `ObjectFormatLimits.message` in `isLimitError`) is the order D2/D6 follow.
  - Wiring needs no code under `services/sources/formats/`, so all four formats can ship under C2.
- **Auth (C3 / owner ruling)**:
  - `ServiceAccountKey.parse` refuses a foreign `token_uri`/`universe_domain` with input-free messages.
  - `BigQueryConnectorDriver.scopedCredentials` builds credentials from validated fields with the token endpoint pinned
    and an `HttpTransportFactory` seam. `loadKey` decrypts with the owner id, and `accessToken` runs in `Future(blocking{})`.
  - D4's extraction targets those exact members, and the BigQuery specs act as the behaviour-preserving guard.
  - The D4(a) proof can fail:
    - The ambient key's `token_uri` is redirected to a loopback recording stub, and `GCE_METADATA_HOST` too, so an ADC or
      metadata fallback becomes observable offline.
    - The named mutation (`getApplicationDefault()` fallback) must be shown red.
    - The positive `iss` check is there.
  - The env-mutation helper relies on reflective access to `System.getenv()`'s backing map. `build.sbt` forks tests with
    `--add-opens=java.base/java.util`, which that access needs. `GcsFileSystemSpec` already does this, and D4 copies the
    helper rather than editing that spec (keeps AC10 / 4.7 honest).
  - D4 also requires the executor to report, not substitute, if google-auth cannot be redirected.
- **Flag (C4)**:
  - `FeatureFlags.all = Vector(GoogleSheets)`. `FeatureGate.decide/require` exist and fail closed. `AuthRefusal` has
    `FeatureOff`/`FEATURE_OFF`. `ConnectorBrandRegistry.visible` filters on `feature`.
  - `useFeatureGatedBrands` reads `BRAND_FORMS[id].feature`, and `BRAND_FORMS` is keyed by brand id with `feature?: string`.
    `BrandFormProps = GoogleSheetsSourceFormProps` (D7 widens it).
  - Readiness: `FeatureFlagWiring.build(sys.env)` and `EnvMasterKeyProvider(sys.env)` read the same environment. A
    `Readiness.Missing` entry resolves the flag off for every tier with one WARN (`FeatureFlagResolver.scala:30,55`).
    D7's `CONNECTOR_MASTER_KEY`/`_ID` readiness is a one-entry extension that works.
  - `scripts/e2e-backend.sh:73` sets `HELIO_FEATURE_FLAGS=googleSheets=owner`, the line D7 extends.
- **Read gate placement**:
  - Production builds the BigQuery driver once (`ApiRoutesPipelineWiring.scala:97`) and feeds sample, service and engine
    from it. One gated GCS construction there therefore covers preview, refresh, run and scheduled runs.
  - "A driver built without a gate refuses every read" fails closed.
  - Patch-set paths only `createStatic`, rename or delete sources (`PatchSetApplyForward.scala:63-73`), so there is no
    flag-bypassing create path.
- **Credential plumbing (D5)**: the hard-coded sites are real:
  - `DataSourceWriteOps.scala:97-99` and `:113` (`s"bigquery:${...}"`)
  - `WorkspaceTeardownRepository.scala:168-170`
  - `git grep` finds 21 main files with a `BigQuerySource`/`DataSourceKind.BigQuery` arm. D5, D6, tasks 2.7-2.10 and the
    Risks grep cover them, including `SourceRoutes.scala:43` and `SourcePreviewRoutes.scala:61,94` (per-type dispatch),
    `PatchSetPreviewSourceProjection`, `DataSourceService` rename, `EngineSourceLoadOps`, `SourceSampleService.isLive`
    (`:185`), `PipelineCostEstimator.RemoteKinds` (`:57`) and `EnginePreReadOps` (`:71`).
- **Redaction (AC6)**: `BigQuerySourcePayloads` is the pattern D5 copies:
  - a write-only `serviceAccountKey`
  - `HasSecrets` declaring it
  - `fromDomain` emitting `clientEmail` + `hasServiceAccountKey`
  - no `credentialId` on the wire
  A mutation that fills the key in `fromDomain` or skips `SecretRedaction` gives task 4.5 a real red.
- **Contracts**:
  - `schemas/sources/data-source.schema.json` is a `oneOf` with a `bigquery` arm (task 2.8 adds `gcs`).
  - `connector-brand-response.schema.json` is the only schema with a transport enum (D13 adds `object_storage`).
  - The frontend `ConnectorTransport` union is at `connectorBrands.ts:6` (D1).
  - `ajv` (frontend) and `networknt` (backend, Test) exist for the new brands.json-vs-schema test.
  - helio-mcp has no source-type or transport enum that a `gcs` row would break.
- **Brand (C5)**:
  - brand-check.md records the Partner Marketing Hub approval-form rule.
  - `ConnectorBrandRegistry`'s Sheets comment records the same finding (HEL-514).
  - Generic icon + `NoThirdPartyMark` is the owner ruling's "cannot confirm" branch, so the decision is safe whichever way
    the unread product terms go.
- **Frontend sizes**: `dataSource.ts` 399 (D11 splits it), `AddSourceModal.tsx` 386, `sourcesSlice.ts` 350,
  `SourceDetailPanel.tsx` 372, `SourceReadLimits.scala` 386. Task 6.1's ~400-line check covers growth (Fix-in-PR).
- **AC coverage**:

  | AC | Covered by |
  | --- | --- |
  | AC1 | 2.9 / 4.2 / 4.8 |
  | AC2 | 4.1 |
  | AC3 | 4.4 |
  | AC4 | 4.2 |
  | AC5 | 4.3 + D6 |
  | AC6 | 2.8 / 4.5 |
  | AC7 | 2.11 / 2.12 / 4.6 / 5.1 / 5.2 |
  | AC8 | 3.3 + brand-check.md |
  | AC9 | D3/D4 loopback stubs |
  | AC10 | 4.7 + the D4(b) scan for `infrastructure.storage` |

  I found no task beyond the restated scope. Prefix/union and S3 are excluded, and so is new parse code.

### Verdict: CONFIRM

The two round-2 defects are fixed in text, and the live tree supports the fixed text. Separately, I checked the
permit/deadline mechanics, the byte cap, the readiness wiring, the read-gate seam and the absence of a flag-bypassing
create path, and each holds. No placeholders and no internal contradictions block implementation. Every owner ruling
(C3, C4, C5) has a failable proof planned.

### Non-blocking notes

1. **D12 names a route that does not exist.** It says the MCP read tools receive "`GET /api/sources/:id`, list". There
   is no GET-by-id route:
   - `SourceRoutes` only POSTs at `/api/sources`.
   - `DataSourceRoutes.scala:158` serves only `patch`/`delete` at `/api/data-sources/:id`.
   - helio-mcp reads `GET /api/data-sources` (list, `helioApi/sources.ts:31`) and the preview routes.

   Point the 4.5 redaction proof at what really carries a `gcs` config: the create response, the list, and the PATCH
   (rename) response. The spec scenario word "fetched" should mean the list.
2. **D8 lists only 404, 401/403, token failure and timeout.** Give every other upstream status (400 requester-pays, 429,
   5xx) one generic curated message, so the spec's "never a 500, never a raw upstream body" holds for those statuses too.
   Include one of them in 4.4.
3. **D6(a) says the permit stays held "until stat/read/parse return".** By D2's order, stat runs before the permit, so
   the wording should be "read/parse". The behaviour is right; the text is loose.
4. **Add a 4.2/4.3 stub assertion on the raw request path for a nested key** (`a/b c.csv` → `a%2Fb%20c.csv`). How Pekko
   renders a `%2F` inside a path segment is the kind of detail a green end-to-end test can hide.
5. **Update `.claude/skills/helio-env-vars/SKILL.md`.** Its `HELIO_FEATURE_FLAGS` row lists only the Sheets setup
   settings as flag readiness. Add that `gcsSource` stays off without `CONNECTOR_MASTER_KEY`/`_ID`. CLAUDE.md makes that
   skill the env-var reference, and task 6.1 does not name it.
6. **Large reads queue on one permit.** `LargeReadPermits = 1` per instance and the 15 s deadline includes the permit
   wait, so a pipeline with several large GCS roots, or concurrent users, can see later reads time out while the
   permit is busy. This follows the HEL-578 README contract and sits under the accepted Risks entry. Say it plainly in the
   README GCS notes alongside the Parquet note.
7. **Local e2e may not see the flag.** The e2e tile spec needs `CONNECTOR_MASTER_KEY`/`_ID` present in the e2e backend
   for the new readiness to let `gcsSource=owner` through. CI's e2e job sets both (`ci.yml:864-865`, `:1016`). Locally,
   the executor should confirm the lane backend has them by testing the names only, never by reading an env file. If it
   does not, the tile spec fails locally for a setup reason, not a product reason.
8. **A live requirement goes stale.** The live `connector-registry` "SourceTypeToggle renders from the registry"
   requirement still says "exactly 8 tiles". That stays true with every flag off, which is the shipped default, so it is
   not contradicted. It was already stale for Sheets and is outside this change.
