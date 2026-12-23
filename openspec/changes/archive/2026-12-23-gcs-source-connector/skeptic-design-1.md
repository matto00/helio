## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: `c7a0af5c916a3242480075663b67e55d9300f3de` (HEAD = origin/main; the change dir is untracked planning output).
Inputs: ticket.md, proposal.md, design.md, tasks.md, brand-check.md, specs/{gcs-source-connector,connector-registry,connector-brands}/spec.md,
`.concertino/runs/HEL-564/evidence/premise-validation.md`, driver brief p564.txt, lane preamble.

### What I verified (with evidence)

- **Spawn cwd**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/gcs-source-connector/HEL-564`.
- **openspec**: `openspec validate gcs-source-connector --strict` printed `Change 'gcs-source-connector' is valid`.
- **V168 premise**: `git ls-tree origin/main backend/src/main/resources/db/migration/` tops out at V167
  (`V167__add_bigquery_source_type.sql`, CHECK list `('rest_api','csv','dataset','sql','text','pdf','image','bigquery')`).
  The design's V168 list is that list plus `'gcs'`, so C1 (CHECK widening only) holds.
- **BigQuery precedent (D4/D5)**: `BigQueryConnectorDriver.scopedCredentials` (line 59, pinned `TokenUri`, explicit
  key fields, `HttpTransportFactory` seam), `accessToken` (line 130, protected), `loadKey` via `decryptForUse`
  (line 118). `DataSourceWriteOps.insertWithCredential` hard-codes the `s"bigquery:${sourceId.value}"` prefix (line 113),
  `deleteBigQueryCredential` keys on `DataSourceKind.BigQuery` (line 97), and `WorkspaceTeardownRepository:168-174`
  is the same. D5's generalisation targets the right sites.
- **Parse layer (D2/D9)**: `ObjectFormatParser.parse(bytes, explicit, objectKey, caps)` and `ObjectFormat.resolve`
  exist with CSV/JSON/NDJSON/Parquet. No production caller yet. README "Parsing object bytes" states the caller
  contract (size refusal, `withPermit(caps.maxBytes, default)`, blocking call, `isLimitError` registration). D2
  follows it. Formats beyond CSV need no parse code, so C2 is satisfiable as the design says.
- **Egress guard (D3)**: `ContentSourceEgressOps.validateAndResolve` and `ContentSourceSupport.pinnedPoolSettings`
  exist. `fetchUrl` has no headers, as the design says. The 2xx check and `toStrict(timeout, maxBytes)` pattern is
  in `fetchUrl` (lines 184-226). A domain→services import has precedent (`BigQueryConnectorDriver` imports
  `services.sources.ContentSourceSupport`).
- **Flag pattern (D7)**: `FeatureFlags.all = Vector(GoogleSheets)`. `FeatureGate.decide/require` exist and fail
  closed. Sheets gates reads in `GatedGoogleSheetsTokenSource` (one seam). Create is gated in `SourceService:277` and
  `ConnectorEntityService:63`. The brand is gated through `ConnectorBrandRegistry` `feature = Some(...)` and
  `visible`. The frontend gates through `useFeatureGatedBrands`, which reads `BRAND_FORMS[id].feature`. So putting
  `gcs` into `BRAND_FORMS` with `feature: "gcsSource"` is the right client gate. `FALLBACK_CONNECTOR_BRANDS` is pinned
  equal to `brands-off.json` (`connectorBrands.test.ts:10`).
- **Wiring**: the only production `BigQueryConnectorDriver` construction is `ApiRoutesPipelineWiring.scala:97`, which
  feeds the sample service, source service and engine. `core.featureGate` is in scope there, so one gated GCS driver
  construction covers the run and scheduled paths.
- **BigQuery-specific sites**: `git grep` counts 23 files with a `BigQuerySource`/`DataSourceKind.BigQuery`/`"bigquery"`
  arm. Design D6, tasks 2.8-2.10 and the Risks entry ("executor greps every ... use") cover them.
- **Frontend sizes**: `dataSource.ts` 399, `AddSourceModal.tsx` 386, `sourcesSlice.ts` 350. These match D11.
  `SourceReadLimits.scala` is 386 and gains arms (6.1's check covers it).
- **Brand check**: brand-check.md quotes the Partner Marketing Hub approval-form rule. `ConnectorBrandRegistry`'s Sheets
  comment records the same finding for HEL-514. A generic `cloud` icon with `NoThirdPartyMark` follows C5 and the owner
  ruling.
- **Coverage**: every restated AC (1-10) maps to at least one task (AC2→4.1, AC3→4.4, AC4→4.2, AC5→4.3, AC6→4.5,
  AC7→4.6/5.1/5.2, AC8→3.3 + brand-check.md, AC10→4.7). I found no scope beyond the ticket.

### Verdict: REFUTE

The design is sound in shape: the seam, the credential plumbing, the flag gates, the parse-layer use and the brand
decision all trace to the live tree. Four defects need revising before execution. Two are contract gaps. One is a
proof that cannot fail as written: it touches the owner's binding auth ruling. One is a spec promise that the design's
own numbers contradict.

### Change Requests

1. **Missing contract deltas for the new `object_storage` transport and the ninth kind.** The plan changes vocabulary
   that three live requirements and one schema pin. None of them is in the change:
   - `openspec/specs/connector-registry/spec.md:109-131` ("GET /api/connector-types returns the registry") says
     `transport` SHALL be one of `http`, `sql`, `file`, `manual` and lists each kind's transport. Its scenario
     expects "a JSON array of 8 entries". It needs `object_storage` (`gcs`) and 9 entries.
   - `openspec/specs/connector-registry/spec.md:133-145` ("list_connector_types MCP tool") says "the same 8-entry
     registry payload". That becomes 9.
   - `openspec/specs/connector-spi/spec.md:110-115` ("ConnectorDriver capability metadata") says `transport` is one
     of `http`, `sql`, `file`, `manual`. Add `object_storage`.
   - `schemas/sources/connector-brand-response.schema.json:17` has `"transport": {"enum": ["http","sql","file","manual"]}`.
     The `gcs` brand would put `object_storage` on the wire, outside the schema. No test validates brands.json against
     this schema (grep finds no validator), so the drift would be silent. Add the enum value. Name the file in the
     proposal Impact and in task 2.8.
   Add MODIFIED deltas for the three requirements (the connector-registry delta already exists, so extend it). Add
   the schema edit to the tasks.

2. **The ambient-credential proof (D4 a, task 4.1) cannot fail under the defect it guards.** As written, the test
   sets `GOOGLE_APPLICATION_CREDENTIALS` to "a valid fake key file" and asserts that "the recording token transport and
   HTTP stub see zero requests". The mutation that matters is a fallback such as
   `GoogleCredentials.getApplicationDefault()` when the stored key is missing. Under that mutation:
   - ADC credentials use google-auth's default transport, not the injected recording `HttpTransportFactory`, so the
     recording transport never sees the call.
   - If the fake key's `token_uri` is Google's, the mutated code makes a real network call. That breaks the "never a
     real cloud endpoint" rule. The exchange then fails, the read is "refused" anyway, and the test stays green.
   - A `ComputeEngineCredentials` fallback goes to the metadata server and nothing records it.
   Revise D4(a) and task 4.1 so a fallback can be observed offline:
   - The ambient key file's `token_uri` points at a local recording token stub that issues a token, so a fallback
     reaches the storage stub with the ambient token.
   - `GCE_METADATA_HOST` (or the google-auth equivalent) points at a local recording stub.
   - The test asserts both stubs record zero requests.
   - The named mutation (fall back to ADC when the stored key is missing) must be run and shown red against this setup.
   Also add the positive half of AC2: with a valid stored user key and ambient credentials present, the token request's
   JWT `iss` is the user key's `client_email`, never the ambient one.

3. **The spec promises a curated timeout that the design's numbers rule out on create.** The `gcs-source-connector`
   spec ("Failures use the fetch-error envelope") says a timeout on create yields the fetch-error envelope, never a
   `500`, and AC3 says the same. D6 sets one 30 s deadline. Pekko's general `request-timeout` is the 20 s default
   (`application.conf:13`, "The general `request-timeout` stays at Pekko's 20 s default"). The HEL-578 README says a
   Parquet parse can take 45 s. So a slow create gets Pekko's own 503 at 20 s, before the curated timeout can fire.
   The Risks entry ("create answers the fetch-error envelope") is wrong. A service-level test would pass while the
   HTTP behaviour differs. Pick one of these and make the spec, design and a route-level test agree:
   - a create/infer/test deadline under 20 s;
   - a `withRequestTimeout` on the GCS create route (precedent: `AssistantConversationRoutes.scala:300`) above the
     deadline;
   - narrow the spec and AC3 to what is true, and correct the Risks text.

4. **The readiness decision (D7) rests on a false premise.** D7 says "the feature needs no server setting (the key is
   per source)". Storing the key needs `CONNECTOR_MASTER_KEY`/`_ID`. Without them, create answers
   `InternalError("Secret storage is not configured on this server")`, a 500 (`SourceBigQueryOps.scala:52`). The owner
   ruling says the flag "has a readiness check if it needs setup". Either:
   - add `CONNECTOR_MASTER_KEY` and `CONNECTOR_MASTER_KEY_ID` as `gcsSource` readiness settings in `FeatureFlagWiring`,
     so the flag resolves off without them; or
   - record the explicit reason not to (a platform-wide secret set in every deployed environment, Sheets precedent),
     and state in docs/feature-flags.md what create answers without it.
   Either is acceptable. The design must not claim that no setting is needed.

### Non-blocking notes

- D12's conditional resolves to "nothing to add". `helio-mcp/src/tools/credentialDenylist.ts` only rejects named
  *input* fields on create tools and scrubs no output. With no GCS create tool, MCP redaction rests on the backend
  response (`HasSecrets` projection), and the red-first proof belongs there. `CredentialSurfaceEnumerationSpec`
  enumerates input surfaces (the BigQuery entry is `bigQuerySource.ts`), so it needs no entry unless a tool is added.
- Name the shared instances: `LargeReadGate.shared` (as `RestApiConnectorDriver:59` does) and `SourceRowsPool.shared`.
  A private gate would double the measured large-read heap budget.
- "The blocking dispatcher" (D2): there is no named blocking dispatcher in `application.conf`. Use `blocking {}` like
  BigQuery's `accessToken`, or Pekko's `default-blocking-io-dispatcher`, and say which.
- `BrandFormProps` is `GoogleSheetsSourceFormProps` (`brandForms.ts:13`). The GCS form needs that type widened or
  shared, and its `ownsFooter` should be stated as `true`, or the modal shows the REST "Preview schema" footer
  (`AddSourceModal.tsx:142-150`). The brand-branch name field placeholder is "e.g. Budget sheet"
  (`AddSourceModal.tsx:224-227`), which reads oddly on a GCS form; make it brand-aware.
- GCS bucket names that contain dots may be up to 222 characters. The spec's "3 to 63" refuses valid dotted names.
  Either accept them or state that they are refused on purpose.
- Get one token per read (D4) and share it between stat and media. `ObjectStoreClient.stat(owner, ...)` and
  `read(owner, ...)` each taking `owner` invites two key decrypts and two token exchanges per read.
- The JSON API returns `size` as a JSON string. Parse it strictly, and treat a missing or non-numeric size as a refusal
  rather than "unknown, read anyway".
- Say what "Test connection" (`testGcs`) does: a metadata GET only, or a full bounded read.
- D4 extraction: keep `accessToken`/`tokenTransport` as overridable seams on the BigQuery driver (its specs override
  them), and keep `BigQueryConnectorDriver.scopedCredentials` as a delegate.
- Update `ConnectorBrandRegistry`'s header comment ("The eight shipped kind brands ... brands built on a kind follow
  them"), because a flagged kind brand now sits between them.
