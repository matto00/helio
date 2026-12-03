## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed HEAD a6aaa3a5434628d069f3dea78f8ea367d15b85fa (planning artifacts untracked in the change dir). Owner
rulings C1-C6 not reopened. B = `backend/src/main/scala/com/helio`.

### What I verified (with evidence)

- **Cwd guard:** `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=feature/edit-source-config/HEL-1907`.

#### Round-2 change requests, re-checked against code

- **CR1 (display-name carry-forward on a false premise): addressed.** D3 now re-detects every type with NO overrides
  and gives the reason: `toSchemaFields` persists only name/type/nullable, and reads set `displayName = name`.
  I confirmed that `CreateSourceEnvelope.build` (CreateSourceEnvelope.scala:35-74) takes `overrides` with a default of
  `Map.empty` and writes the schema through `upsertInferredSchema`. Calling it with no overrides is therefore valid and
  persists the new schema. The confirm now appears for EVERY shaping save (N >= 0) and says column types are
  re-detected. The spec scenario "Re-inference re-detects column types" can be set up from real state (a create-time
  type override is stored as the type), and mutation 6.1 ("passing stored types must turn it red") can fail.
- **CR2 (paging-warning overclaim): addressed.** The spec now says "an observation from a read that FINISHED before
  the edit", and it states the in-flight read as a limitation. That matches the guard
  `paging_observed_at IS NULL OR paging_observed_at < $at` (DataSourceRepository.scala:118-121). Setting
  `paging_observed_at` to the edit instant blocks exactly the observations with `observedAt` < the edit instant.
- **CR3 (ApiRoutes wiring): addressed, and the claim holds.** `sourceService` is a `private val` at ApiRoutes.scala:453.
  That is before the route tree at :1055, so a 4th argument `sourceService.configEdit` on the existing line is
  initialised and adds 0 net lines. SourceService's constructor (SourceService.scala:33-49) holds `dataSourceRepo`,
  `connector`, `auditService`, `connectorRepo`, `sqlResolveHost` and `sqlIsBlocked`, as D2 and the table claim. The
  existing PATCH (DataSourceRoutes.scala:151-157) decodes `UpdateDataSourceRequest`. The plan to delegate inside
  DataSourceRoutes, plus the real-ApiRoutes shadowing test (1.1) and its mutation (6.1), closes the silent-drop path.
- **Round-2 non-blocking notes: all taken up.** `parseRestPagination` has a round trip for all five styles and
  `maxRequests`. The patch-set.schema.json:29 wording is updated (task 2.6; I confirmed the sentence "the same type the
  matching PATCH endpoint already decodes" is at :29). D1 states that an extra dataSource key now refuses the whole
  patch-set.

#### Fresh ground truth this round

- **Name validation:** `DataSourceService.validateUpdate` is a companion-object method (DataSourceService.scala:600,
  :1425), so the edit service can call it without a DataSourceService instance.
- **Create validators:** `validateSqlCreate` (SourceService.scala:83) and `validateRestCreate` (:115) take request
  types. Both are pure plus instance dependencies that SourceService already holds. Moving them to
  `SourceConfigValidation` is feasible. A merged REST config from `fromDomain(stored)` carries the stored
  `connectorId`, so the connectorId-xor-url rule passes.
- **Refinement refusal:** PatchSetProtocol.scala:199 decodes `convertTo[UpdateDataSourceRequest]` beside existing
  `curatedDecodeError` calls (:175-189). The mechanism exists.
- **Repository update:** `dataSourceRepo.update` (DataSourceRepository.scala:302-319) writes name, config and
  updatedAt in one statement in user context. D2.7's single write of name and config is real.
- **MCP:** `update_data_source` (helio-mcp/src/tools/writeEdits.ts:124-136) is rename-only, with `name` required and a
  description that says so. Task 4.1/5.2 covers both. writeEdits.ts is 266 lines and helioApi/sources.ts 310, so there
  is room.
- **Contract:** the repo has no OpenAPI file, so the JSON Schemas plus CLAUDE.md are the full contract surface, and
  D10/5.1/5.2 cover them.
- **AC coverage:**
  - "Decision recorded": D2, D3 and C3 cover the three questions.
  - "API + UI with create validation": D2.6, D8 and tasks 2.x/3.x.
  - "No pagination stays absent": spec scenario plus 1.1.
  - HEL-1962 rowCap/maxResponseBytes, null-to-default, 400 never clamped, next run, surfaces, owner-only: all covered
    by the spec scenarios and the D8 table.

### Verdict: CONFIRM

The plan can be implemented as written. Every round-2 objection is resolved in the artifacts and checks out against
the code. I found no placeholders, contradictions between proposal, design, tasks and specs, uncovered ACs or scope
drift.

### Non-blocking notes

1. **D5's "NEW small persistence file" has no DbContext to use.**
   - `DataSourceRepository`'s `ctx` is a plain constructor parameter, not a `val` (DataSourceRepository.scala:28-29),
     and SourceService holds no DbContext. A standalone `SourcePagingWarningWrites.scala` built "from the deps
     SourceService already holds" cannot reach the database.
   - Simplest correct route, with zero new persistence code and the exact semantics D5 wants: call the existing
     `dataSourceRepo.applyPagingObservationsInternal(Seq(PagingObservation(id, name, stop = None, observedAt = editInstant)))`.
     That writes `paging_warning = NULL, paging_observed_at = editInstant` under the same newer-than guard, on the
     privileged pool. `PagingObservation` is defined at PagingSink.scala:9.
   - Alternative: thread a DbContext by editing ApiRoutes.scala:453 in place (still 0 net lines).
   - Either way, the executor should not grow DataSourceRepository.scala.
2. **No transaction across the two writes.** The config write and the paging-warning clear are separate writes. A
   failure between them leaves a stale warning until the next run, which is harmless. Put this in the PR alongside
   "last writer wins".
3. **SQL egress check on a query-only edit.** A SQL query-only edit reruns `checkConfigEgress` against the stored host
   (create parity). If DNS has since changed, an Unresolvable host is tolerated
   (`failOnUnresolvable = false`), as it is on create. This is expected; no change needed.
