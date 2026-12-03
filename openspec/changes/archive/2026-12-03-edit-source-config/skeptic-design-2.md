## Skeptic Report — design gate (round 2, skeptic-design-2.md)

I reviewed HEAD a6aaa3a5434628d069f3dea78f8ea367d15b85fa. The planning artifacts are untracked files in the change
dir. I did not reopen the owner rulings C1-C6. B = `backend/src/main/scala/com/helio`.

### What I verified (with evidence)

- **Cwd guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=feature/edit-source-config/HEL-1907`.

#### Round-1 change requests, re-checked against the code

- **CR1 (surface table). Addressed.**
  - D8 has a field-by-surface table, and it names a NEW `RestReadLimitsField` and a SQL row-cap input.
  - The reused components exist: `frontend/src/features/sources/ui/forms/{KeyValueListField,TemplateParametersField,RestPaginationField}.tsx`.
- **CR2 (lossy client diff). Addressed.**
  - D8 uses per-control dirty tracking, not `buildRestSourceConfig`.
  - Task 1.2 has the "untouched save sends nothing" test and the endpoint-only test.
- **CR3 (refinement refusal). Addressed, and the mechanism is sound.**
  - PatchSetProtocol.scala:199 decodes with `convertTo[UpdateDataSourceRequest]`, and `curatedDecodeError` already
    exists in that reader (:180, :189).
  - Stored patch-sets are safe:
    - `AuthoringConversationRepository` stores a `PatchSet` through `_.toJson` (:152).
    - The writer (PatchSetProtocol.scala:152) writes the decoded name-only request.
    - So no persisted patch-set carries an extra dataSource key that would stop decoding after the change.
  - Undo and rollback build `UpdateDataSourceRequest(name = ...)` directly (PatchSetUndoRestorers.scala:78,
    PatchSetApplyRollback.scala:127). They are unaffected.
- **CR4 (paging warning). Addressed, but the spec overclaims.** See CR2 below.
- **CR5 (typed key gives 400, not 500). Addressed.** It is in D2.5, the spec scenario `headers: 5`, and task 1.1.
- **CR6 (file-length plan). Mostly addressed.**
  - Measured with `wc -l`: ApiRoutes 1198, DataSourceRoutes 394, SourceService 511, SourceDetailPanel 346,
    dataSourceService.ts 480, types/dataSource.ts 377. These match the table.
  - The ApiRoutes row is factually wrong. See CR3 below.
- **CR7 (contract). Addressed.**
  - D10 names `schemas/sources/patch-data-source-request.schema.json` and `create-source-response.schema.json`.
    Neither exists today: `ls schemas/sources`.
  - D10 also says what the seam asserts: the client body deep-equals the fixture request, and the client parses the
    fixture response.
- **CR8 (field overrides on re-infer). Addressed, but on a false premise.** Both round 1 and the revision got this
  wrong. See CR1 below.

#### New ground truth checked this round

- **Merge and validate (D2).**
  - `RestApiConfigPayload.toDomain` and `fromDomain` (SourceConfigPayloads.scala:162-212) behave as claimed.
  - REST config has no secret fields: `hasSecrets = HasSecrets(Set.empty)`. So echoing headers is not new exposure.
  - `validateRestCreate` and `validateSqlCreate` (SourceService.scala:83-150) depend on instance state:
    `connectorRepo`, `sqlResolveHost`, `sqlIsBlocked`, `checkConnectorKind` and `checkConnectorPending`.
    `SourceConfigValidation` therefore needs those dependencies. That is feasible.
- **Re-inference (D3).**
  - `CreateSourceEnvelope.build` (CreateSourceEnvelope.scala:35-74) takes `Map[String, FieldOverridePayload]`.
  - `FieldOverridePayload(name, displayName, dataType)` (DataSourceProtocol.scala:191) has a **required** `dataType`.
  - `SchemaInferenceFacade.toSchemaFields` (:22-37) persists only `SchemaField(name, type, nullable)`. There is no
    displayName (SchemaField.scala:27).
  - Every listed source reports `displayName = name`: `InferredFieldResponse.fromDomain`, DataSourceProtocol.scala:219-220.
  - No migration adds a source display-name column. A grep of `db/migration` for `display_name` hits only V6 (users)
    and V94 (outputs).
- **Paging observation timing.**
  - `observedAt` is `Instant.now()` when the read completes (InProcessPipelineEngine.scala:824-825).
  - The repository guard is `paging_observed_at < $at` (DataSourceRepository.scala:118-121).
- **Route wiring.**
  - `DataSourceRoutes(dataSourceService, user, uploadGate)` (DataSourceRoutes.scala:~8-12) is built at
    ApiRoutes.scala:1055.
  - `DataSourceService`'s constructor (DataSourceService.scala:57-71) has no `RestApiConnectorDriver` and no SQL
    resolve or blocked overrides.
  - Those live on `SourceService` (SourceService.scala:33-50; ApiRoutes.scala:453).
  - The existing PATCH (DataSourceRoutes.scala:151-157) unmarshals `UpdateDataSourceRequest`, which is `jsonFormat1`.
    It accepts any body that carries `config` and drops the `config` silently.
- **Spec deltas.**
  - The MODIFIED headers match the live requirements: datasource-edit-delete/spec.md:102 and
    mcp-edit-in-place-tools/spec.md:9.
  - The original scenarios are kept.
  - The MCP bounds come from `helio-mcp/src/tools/restDataSourceSchema.ts:106-107`.

### Verdict: REFUTE

The backend core, access, secrets, contract and UI dirty-tracking plans are sound. Three load-bearing statements
still do not match the code. Each would leave the executor a test that is vacuous, or one that can never go green,
or wiring that does not exist.

### Change Requests

1. **D3's "carry forward the stored displayName" is a no-op on a premise that does not exist. Fix D3, the spec scenario,
   task 1.1 and mutation 6.1.**
   - Source display names are never persisted:
     - `toSchemaFields` writes only `name`/`type`/`nullable`.
     - The list read sets `displayName = name` (DataSourceProtocol.scala:220).
   - So "the stored field's displayName for each field name that still exists" always equals the name. The spec
     scenario "`amount` has the display name 'Amount (USD)'" cannot be set up from any real state.
   - It is also not expressible: `FieldOverridePayload.dataType` is required. An override for a surviving field must
     carry a type, which contradicts "types are re-detected".
   - What create actually persists from user review is the **type** override, via `toSchemaFields`.
   - Replace D3's override clause with an explicit decision about stored types:
     - (a) re-detect every type and deliberately discard create-time type overrides; record the reason, and say how
       the user learns it (the confirm only appears when N > 0 pipelines read the source); or
     - (b) carry forward the stored `type` for surviving fields.
   - Rewrite the "Re-inference keeps display names" scenario to match. Replace the "display names carried forward"
     items in 1.1 and in the 6.1 mutation list with a test that a real stored state can make red.

2. **D5 and the spec claim more than the newer-than guard gives.**
   - The scenario "a run that **started** before the edit records a paging observation after the edit → the warning
     stays cleared" is not what the mechanism does.
   - `PagingObservation.observedAt` is `Instant.now()` when the read completes (InProcessPipelineEngine.scala:824-825),
     not when the run starts.
   - Take a run that started before the edit, read with the old config, and finished that read after the edit. Its
     `observedAt` is later than the edit instant, so the guard (DataSourceRepository.scala:120) lets it restore the
     stale warning.
   - Choose one:
     - restate the scenario and the 1.1 test exactly: an observation whose read finished before the edit, written
       after it, cannot restore the warning. Name the remaining window (a read in flight across the edit) as a known
       limitation; or
     - change what `observedAt` measures, and plan that engine change, its test, and its file-length impact
       (InProcessPipelineEngine).

3. **The ApiRoutes "0 net" wiring rationale is false. Specify the real wiring.**
   - The file-length table says the service "is built inside the new routes object from dependencies DataSourceRoutes
     already gets". DataSourceRoutes gets only `DataSourceService`, `user` and `uploadGate`.
   - The edit service needs `dataSourceRepo`, `RestApiConnectorDriver`, `connectorRepo`, `auditService` and the SQL
     `sqlResolveHost`/`sqlIsBlocked` overrides. None of these is reachable from DataSourceRoutes. They are
     ApiRoutes-level values, passed today to `SourceService` (ApiRoutes.scala:453).
   - Mounting `SourceConfigEditRoutes` as a separate sibling in ApiRoutes does not work either. The existing PATCH at
     DataSourceRoutes.scala:154 matches first and silently drops `config`.
   - State the actual plan:
     - DataSourceRoutes gains a constructor parameter (the edit service, or the edit routes) and delegates its PATCH;
     - ApiRoutes constructs the edit service.
   - State the ApiRoutes line budget. ApiRoutes is at 1198 lines, so CONTRIBUTING.md:24 allows zero net growth
     without a split. Say how construction and the `DataSourceRoutes` argument fit in 0 net lines, for example by
     replacing the existing call at :1055 in place. Otherwise plan the split.
   - Add a route-level test that a PATCH with `config` through the real `ApiRoutes` reaches the edit service, so the
     shadowing fails red.

### Non-blocking notes

- **Pagination prefill.** `restPagination.ts` has `buildRestPagination` (form state to body) but no inverse. The edit
  form needs a body-to-`RestPaginationFormState` parser to prefill. Name it, and add a round-trip test (stored
  pagination, then form, then untouched means not sent; touched means an equal body for each of the five styles,
  `maxRequests` included).
- **Patch-set schema description.** `schemas/patch-sets/patch-set.schema.json:29` says a dataSource update patch is
  "the same type the matching PATCH endpoint already decodes". After this change that is false (the route decodes
  `PatchDataSourceRequest`). Update the wording in this PR. Also note in D1 that an assistant/model patch-set that adds
  any extra dataSource key is now refused as a whole instead of being silently trimmed.
- **N = 0 confirm.** The "column types are re-detected" text appears only in the confirm when N > 0, so an owner with
  no pipelines gets no notice. That is acceptable if CR1 (a) is chosen and stated.
