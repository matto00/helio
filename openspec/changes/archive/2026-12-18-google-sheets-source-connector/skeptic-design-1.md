## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD `1a3b2c4459c97b7194f62723ac355a70f4694ac4` (main tip; the change dir is untracked). Artifact sha256 at review:
proposal.md 65da560f…, design.md 92fafbcd…, tasks.md 3c145809…, specs/google-sheets-source/spec.md 149fec55….
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=feature/google-sheets-source-connector/hel-504`.

### What I verified (with evidence)

**Q1. `rest_api` + `oauth2`/`google_sheets` instead of a new kind. Sound, and it reaches the run path.**
- `domain/connectors/README.md` "Worked example: Google Sheets" puts Sheets on kind `rest_api`, transport `Http`, auth
  `OAuth2`, and says row shaping is a REST config option applied in `RestRootSelector.rows`. The driver brief makes the
  README binding. D1 follows it.
- Run path: `EngineSourceLoadOps.scala:105` calls `connector.fetchInUnit(r.config, cap, ConnectorResolveContext.Internal, …)`,
  which goes to `fetchWithRetry` → `buildResolvedRequest` → `credentialFor` (`RestApiConnectorDriver.scala:277,289,120`) or
  to `fetchPaged` → `credentialFor` (`:306-313`). A resolver-level `oauth2` branch is therefore reached by a pipeline run,
  and using `connector.ownerId` works under `Internal`.
- The ACs map as follows. Create/infer goes through `CreateSourceEnvelope.build` → `inferSchema`, which uses the HEL-473
  facade `SchemaInferenceEngine.inferSchemaFromRows` (`RestApiConnectorDriver.scala:205-211`). The token comes from
  `GoogleSheetsTokenProvider` through the adapter. A missing grant is a `Left` and lands in `fetchError`
  (`CreateSourceEnvelope.scala` envelope `Left` branch). Scope stays `GoogleSheetsScopes.Readonly`. Redaction is D9.
  Mocks are 5.x. `parseKind` is untouched.
- Exception: the "companion DataType" AC is stale. See CR4.

**Q2. D2 (a brand entry ships a tile) is correct.**
- `useConnectorBrands.ts` swaps `FALLBACK_CONNECTOR_BRANDS` for the full `listConnectorBrands()` result whenever it is
  non-empty. `AddSourceModal.tsx:50,161` passes that list unfiltered to `SourceBrandPicker`, and
  `SourceBrandPicker.tsx:22` maps every brand to a tile option. A backend `ConnectorBrandRegistry` entry would therefore
  render a tile that opens the generic REST form. Nothing in source creation reads a brand (`validateRestCreate` /
  `checkConnectorKind` / `checkConnectorPending` check kind and pendingness only). Leaving the entry out is right.

**Q3. Token seam coverage and host pinning.**
- Every persisted-connector read calls `credentialFor`:
  - `buildResolvedRequest` (`:115-124`), used by create/refresh/infer (`inferSchema` → `firstPageForInference` →
    `fetchFirstPage`), preview (`fetchExtract`), connection test (`testConnection`) and the unpaged run (`fetchWithRetry`).
  - `fetchPaged` (`:306-313`).
  - `inferSchemaForResolvedConnector` (`:234-240`), which is the HEL-1638 dry run for an owned connector
    (`SourceService.scala:237-238`).
- The other callers either have no persisted connector or skip the composer:
  - `inferSchemaForConnector` is only called directly for the implicit Auto connector with `NoAuth`.
  - The ephemeral paths have no connector.
  - The `fetchOverride` paths are test-only and never build a request.
- Other services (`PipelineProposalAnalyze`, `SourceInferTestOps`, `SourceRefreshPreviewOps`, `ConnectionTest`) all go
  through these driver methods (`git grep` of call sites).
- Host pinning: the token goes only into `buildAuthHeaders`, and the URI is always `joinUrl(connector.baseUrl, endpoint)`
  (`RestRequestComposer.scala:47`). If D7 pins `connector.baseUrl` to the Sheets base, a stored endpoint cannot change the
  authority. The issuer does not follow redirects (`RestRequestIssuer.scala:121-123`). Pagination, which can follow
  server-supplied next links, is refused by D7. With D7 as written, no path sends the bearer to another host, sends a
  non-GET, or sends a body. `rejectBodyOnSafeMethod` already refuses a body on GET. The guard must also refuse a method
  string that `getForKey` would silently map to GET; this is an implementation detail.
- "Guard before the token is read" is achievable but contradicts D5 as written. See CR5.

**Q4. D6 is feasible.**
- `Main.scala:133-134` reads `GOOGLE_CLIENT_ID`/`GOOGLE_CLIENT_SECRET` (`requireEnv`).
- `ctx`, `connectorSecretBackend` and `connectorCredentialRepo` are built at `:214-216`, before the driver at `:222`.
- `GoogleSheetsWiring` builds the provider from `GoogleSheetsGrantRepository(dbContext, credentials)`, a
  `GoogleTokenClient(id, secret, redirect)` and `settings.clock`. Main has all of these.
- `GoogleSheetsWiring` is built in `ApiRoutesServiceWiring.scala:312-313` from `GoogleSheetsSettings`, so an optional
  `tokenProvider` field is a clean injection point.
- `GoogleSheetsTokenProvider` holds no in-memory state, so a duplicate instance would not be functionally wrong. The
  shared instance is hygiene, not correctness.

**Q5. D3 (encrypted empty credential): no route misbehaves.**
- `ConnectorEntityService.create:67` needs only `authType != "none"` widened.
- `ConnectorRepository.create` always mints a credential row, so `isPending` (`credentialId.isEmpty`, `Connector.scala:46`)
  stays false. The guards in `RestConnectorResolver.scala:40`, `SourceService.scala:288` and the completion service are
  untouched.
- No credentials-list route exists: `ConnectorCredentialRepository.list` has no caller in `backend/src/main`.
- `ConnectorPendingRoutes` (`ConnectorCompletionRoutes.scala:118-128`) accepts any `authType` string today, so D3's
  explicit refusal of `oauth2` there is needed and correct.
- `ConnectorEntityService.create`/`update` store the client's raw config object, not `ConnectorAuthShape.encode`. The
  frontend `EditConnectorModal` spreads every stored key, so `oauthProvider` survives both. Adding it to the shape (2.1)
  is still needed, for the resolver and the completion-service `encode`.

**Q6. D4 covers every caller of `toRowsEither`/`RestRootSelector`.**
- `git grep` finds:
  - `RestRootSelector.rows`: the single caller is `toRowsEither` (`:164`).
  - `toRowsEither`: `inferFromPage` (`:206`), `fetchInUnit` (`:277`), the `fetchPaged` closure (`:320`), the ephemeral
    infer (`:377`) and `SourceRefreshPreviewOps.scala:96` (preview; the design calls this "previewRest").
  - `toRows`: no main-code caller.
- D4 lists all of them. The 18 test call sites compile if the new parameter is defaulted.

**Q7. Red-first, mutations, file sizes.** See CR1 and CR6. Current sizes:

| File | Lines |
| --- | --- |
| `RestApiConnectorDriver.scala` | 392 |
| `Main.scala` | 361 |
| `SourceService.scala` | 326 |
| `ApiRoutesServiceWiring.scala` | 326 |
| `PipelineProposalProtocol.scala` | 290 |
| `SourceConfigPayloads.scala` | 244 |
| `ConnectorEntityService.scala` | 204 |
| `RestRequestComposer.scala` | 185 |
| `SourceConfigEditService.scala` | 164 |

**Other checks.**
- `ConnectorAuthType.implemented` has no reader outside `ConnectorAuthTypeSpec`, so D10's flip is safe and contained.
- `connector.config` is returned raw on `ConnectorMeta`, so the spec's "GET returns its oauthProvider" holds with no
  protocol change.

### Verdict: REFUTE

The architecture is sound and every brief question checks out against the code (Q1-Q6). The plan has two data-shape
defects against the real Sheets API, a red-first plan that would produce compile-failure non-evidence, a stale AC
mapping, one internal contradiction, and an unplanned file-length breach. All six are cheap to fix in the artifacts.

### Change Requests

1. **The red-first plan yields non-evidence (tasks 1.1, 5.x).**
   - Problem: Task 1.1 runs "the specs of group 5" against unchanged code. Most of them name types that do not exist
     yet (`ConnectorTokenSource`, `RowShape`, `GoogleSheetsRequestGuard`, the driver's new params, the
     `GoogleSheetsSettings.tokenProvider` field). In Scala, one non-compiling spec fails `Test/compile` for the whole
     module, so the committed "red" would be a compile error. That proves nothing about any behaviour.
   - Revise 1.1 to state how each spec goes red for the right reason. Either:
     - drive it through the HTTP/JSON surface, which compiles today (connector-route 400s/acceptance, create envelope,
       redaction with an existing `bearer` connector whose stub upstream echoes its token in a 401 body), or
     - add a signature-only compiling stub first and record its red.
   - Add a named mutation for each guard that lacks one:
     - 5.3: use the caller instead of `connector.ownerId`, or drop the refresh.
     - 5.5: drop the `null` padding or the duplicate-header check.
     - 5.7: bypass the `oauth2` branch on the `fetchInUnit` path.
     - 5.8: remove the `RestResponseReads` redaction.

2. **An empty range never returns an empty array (spec "Header-row row shape", D4, 5.5).**
   - Problem: the Sheets `values.get` response omits the `values` key entirely when the range has no data. The body is
     `{"range":"…","majorDimension":"ROWS"}`. With D8's `rootSelector: "values"`, that becomes the curated
     `rootSelector 'values' not found: no field 'values'` error (`RestRootSelector.scala:19-21`), not the zero rows the
     spec promises. That is the common case of a new or empty tab, and it would surface as a confusing `fetchError` on
     create.
   - Specify the behaviour for the absent key: either zero rows, or a curated "the range is empty" message. Implement it
     in the `header_row` shaping or the Sheets normalisation, and add a 5.5/5.6 scenario using the real response shape.
   - The "empty array" scenario can stay, but it is not the case Google produces.

3. **`UNFORMATTED_VALUE` turns dates into serial numbers (spec "Sheets source creation from a range", D8).**
   - Problem: with `valueRenderOption=UNFORMATTED_VALUE` and no `dateTimeRenderOption`, Google's default is
     `SERIAL_NUMBER`. A date column comes back as `45291` and `SchemaInferenceEngine` infers it as a number. That misses
     the AC's intent ("infers columns from the header row" with real types) for one of the most common spreadsheet
     column types.
   - Add `dateTimeRenderOption=FORMATTED_STRING` to the derived query, or state and justify serial numbers explicitly.
     Pin the choice in the 5.6 request-path assertion.
   - This is a query-parameter choice in D8, not HEL-518's mixed-type hardening.

4. **The "companion DataType" AC is stale and untestable as written (spec "Create reads the range and makes the
   DataType", task 5.6).**
   - Problem: HEL-904 retired the companion DataType. `CreateSourceEnvelope.build` writes the schema onto the source's
     own `inferred_schema` via `DataSourceRepository.upsertInferredSchema` ("no companion `DataType` row anymore",
     `CreateSourceEnvelope.scala` scaladoc). `WorkspaceResourceType.scala:11` says the same.
   - State in proposal.md, under the ticket deviations, that this AC is met by `inferredSchema` in the create envelope
     and `data_sources.inferred_schema`.
   - Reword the spec scenario and 5.6 to assert that, so the executor does not hunt for a DataType row.

5. **D5 and D7 contradict each other on where the guard runs before the token read.**
   - Problem: D5 keeps `RestConnectorResolver.credentialFor(connector)` with its current single-argument signature ("All
     three callers inherit it"). D7 requires the guard, which checks the config's method, body and pagination, to run
     "in `credentialFor`'s `oauth2` branch first". `credentialFor` has no config today (`RestConnectorResolver.scala:50`).
     It also needs the driver's pinned Sheets base, which is a driver parameter, and `composeRequest` is a pure object
     function.
   - An implementer could reasonably put only the `baseUrl` check in `credentialFor`. A POST config would then refresh
     a token before `composeRequest` refuses it, which violates the spec's "fail before any token is read".
   - State the signatures explicitly. For example: `credentialFor(connector, config)`, called from `buildResolvedRequest`,
     `fetchPaged` and `inferSchemaForResolvedConnector`, all of which hold `config`. The resolver is constructed with
     `tokenSource` and `sheetsBase`. `composeRequest` gains the `sheetsBase` argument.
   - Also say what the `oauth2` branch does for a stored `oauth2` row whose `oauthProvider` is absent or not
     `google_sheets`. Such rows can exist today, because the pending route and connector create accept any `authType`.
     The answer should be a curated `Left` with no token read.

6. **`RestApiConnectorDriver.scala` will grow past ~400 lines with no split planned (driver Fix-in-PR rule).**
   - Problem: the file is 392 lines. D5 and D7 add at least two constructor parameters (this file comments each one), a
     pass-through to the resolver, and the `rowShape` threading at four call sites. Crossing 400 is likely. The design
     says only that "new logic goes in new files".
   - Add a task: after the edits, check `wc -l` on the driver. If it is over ~400, extract a behaviour-preserving unit
     in this PR and name it now. The ephemeral trio `fetchEphemeral`/`testConnectionEphemeral`/`inferSchemaEphemeral`
     (`:334-391`) is a natural candidate.

### Non-blocking notes

- D8 on `SourceConfigEditService`: `plan` is synchronous, and the service has no `ConnectorRepository`. Its constructor
  takes `dataSourceRepo, connector, auditService, sql*`, and it is built at `SourceService.scala:66`. Detecting "the
  resolved connector is Sheets" means a new dependency and an async plan. Worth one sentence in the design.
- Task 4.1 omits `schemas/sources/patch-data-source-request.schema.json`. It lists `rootSelector`, and `rowShape`
  becomes editable through D4's allow-list change. Also, no connector entity create/response schema exists (only
  `connector-brand-response` and the pending ones), so "the connector schemas" in 4.1 has nothing to extend. Say so
  rather than leaving it implied.
- `ConnectorEntityService.update`: validate the merged result, meaning the stored config plus a PATCH that carries only
  `baseUrl`, not just `req.config`. Otherwise a baseUrl-only PATCH skips the Sheets rules. D7 still protects the read,
  but the write-time `400` promised by the spec would be missed.
- Credential rotation on an `oauth2` connector is accepted today. `EditConnectorModal` shows Rotate for any non-`none`
  type, and the rotated value would be silently ignored. Consider refusing rotation for `oauth2` (the spec says such a
  connector "MUST take no credential").
- `rowShape: header_row` combined with `pagination` on a generic REST source would treat each page's first row as a
  header through the `fetchPaged` closure. Consider refusing that combination at write time.
- Retries (`RestRetry`) reuse the composed request, so a long throttle wait could outlive a token issued with about 60 s
  of life left. This is an edge case; it is acceptable for this ticket.

### Gate-defect disclosure

None. No mtime-ordered evidence was used. Every claim above cites file:line on the reviewed HEAD.
