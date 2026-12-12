## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `0658e5a85485ed60d5205dcfc232fdb033000aab` (commits 7c0b0136b..0658e5a85), base `f9aafc47f` resolved live by
`resolve-review-base.sh`. Scope: shared pipelines only (sources are HEL-2092). Every result below is from my own fresh run;
none is taken from the executor's report.

### Phase 1: Spec Review — PASS
Issues: none.

- AC "grantee sees shared pipelines on the list pages and side lists, marked shared, Move to and drag": met for pipelines
  (sources split to HEL-2092 by owner ruling, recorded in proposal.md and C1). Verified live and by e2e (below).
- AC "filing affects only the grantee's own folders": verified live (owner's `OwnerSecretFinance` filing unchanged after
  the grantee filed the same pipeline into `Grantee work`), on the RLS harness (`PipelineSharedListRlsRoutesSpec`, pipeline
  row `name/owner_id/updated_at/tag` unchanged) and in e2e.
- AC "access re-checked every request, revoke removes it, proven on an RLS harness": met (see Phase 2, D2/C3/C4).
- AC "schema and seam fixtures in the same change": `schemas/pipelines/pipeline-summary.schema.json` gains `accessRole`
  enum; `shared-test-fixtures/pipeline-list/shared-list-response.json` written by `PipelineSharedListSeamSpec` from the real
  route and read by `pipelineService.sharedList.test.ts` through `normalizePipelineSummary`. `check:schemas` green.
- All tasks.md items ticked and match the diff. No scope creep (no `data_sources` policy, no migration, no source-list
  change: C1 honoured).
- C2: `GET /api/pipelines` without `include` is still owner-only (verified live: grantee default list `[]` while the
  shared list returns both grants) and gains only `accessRole: "owner"`. `PipelineRepository.listSummaries` and its server
  callers are untouched (the new read is the sibling `listVisibleSummaries`; `listForCaller` is used only by the route).
- C3/C4: see Phase 2.
- Spec deltas (`pipeline-grantee-list`, `resource-folders`) describe the implemented behaviour.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates (all run by me in WORKTREE_PATH):
- `npm run lint` exit 0; `npm run format:check` clean; `npm run typecheck` clean; `npm run check:schemas`,
  `check:scala-quality`, `check:openspec`, `check:tokens`, `check:e2e-types`, `check:e2e-user-cleanup` all green.
- `npm test`: root 130 suites / 1339 tests passed; frontend 1174 suites / 11968 tests passed.
- `npm --prefix frontend run build`: succeeded.
- Backend (`nice -n 19 sbt -J-Xmx3g testOnly ...`), split into shards, all green, 0 failed / 0 aborted:
  - `routes.pipelines.PipelineShared*` + `routes.folders.*`: 5 suites, 50 tests
  - `routes.pipelines.*`: 112 suites, 1155 tests
  - `routes.{admin,agents,alerts,ask,assistant,audit,auth,firstrun,home,hooks,mcp,telemetry}` + the three top-level
    routes specs: 40 suites, 353 tests
  - `routes.dashboards.*`: 39 suites, 310 tests
  - `routes.panels.*` + `routes.patchsets.*`: 37 suites, 408 tests
  - `routes.proposals.*` + `routes.sources.*`: 38 suites, 334 tests
  - `services.sources.*`: 50 suites, 499 tests (3 canceled: `DatasetWriteSubmitLatencySpec` HELIO_MEASURE opt-in)
  - `services.auth.*` + `services.sharing.*` + `infrastructure.persistence.pipelines.*`: 49 suites, 463 tests
    (1 canceled: `LoginTimingMeasurementSpec` HELIO_LOGIN_TIMING opt-in)
  - `services.pipelines.Pipeline*`: 48 suites, 390 tests
  - rest of `services.pipelines` (incl. `draft`, `draftpreview`): 88 suites, 598 tests (2 canceled: HELIO_MEASURE opt-ins)
  Logs: `/home/matt/Development/helio/.concertino/scratch/HEL-2077/eval1-*.log`.
- e2e (`DEV_PORT=7509 BACKEND_PORT=10416`, lane `DATABASE_URL`, 2 workers): `e2e/hel2077-shared-pipeline-lists.spec.ts` +
  `e2e/hel2035-resource-folders.spec.ts`: 17/17 passed; teardown deleted all 22 recorded throwaway users.

Design D2 (verified in `PipelineRepository.listVisibleSummaries`, PipelineRepository.scala:183-211):
- Step 1 runs on `ctx.withUserContext` (app pool, RLS) with the explicit `p.ownerId === uid || grant.isDefined` predicate,
  the left join filtered to `resource_type='pipeline' AND grantee_id = caller AND role IN (editor, viewer)`; no join to
  `data_sources`.
- Step 2 runs on `ctx.withSystemContext` over `pipelinesTable.filter(_.id.inSet(roleById.keySet))` only; an empty set skips
  it.
- Harness: `TwoUserRlsApiFixture` runs the app pool as `helio_app_test` (created `NOSUPERUSER NOBYPASSRLS`, tables owned
  by the superuser, so RLS applies to it without FORCE); `PipelineSharedListRlsRoutesSpec` asserts
  `rolsuper = false AND rolbypassrls = false` for `current_user` inside `withUserContext`. Owner, viewer, editor, revoked,
  stranger (user C), public-only grant, self-grant dedupe, tag filter, `400` on unknown `include`, owner-folder privacy
  and revoked filing are each asserted there.
- Mutations: spot-reproduced two of the four from `.concertino/runs/HEL-2077/evidence/mutations.txt` in a throwaway
  detached worktree at HEAD (removed afterwards; the delivery worktree was never modified):
  - (a) predicate dropped (`|| true`): 11 passed / 2 failed, red ONLY on `PipelineSharedListBypassRlsSpec` (stranger and
    revoked cases), RLS spec green, as the executor recorded and as C4 requires.
  - (b) predicate dropped AND step 1 on the system pool: 8 passed / 5 failed, red on BOTH specs (RLS spec: five-role case,
    public-only, owner-folders/revoked), matching the record.

Field exposure: live, the grantee's `?include=shared` item has keys `accessRole, createdAt, id, name, ownerId, roots,
updatedAt`; the grantee's `GET /api/pipelines/:id` for the same pipeline has the same keys plus `fingerprint`. Both go
through `toSummaryResponse`, so no field reaches a grantee beyond the single read. The owner's folder id and name
(`OwnerSecretFinance`) appeared in no grantee response (`/api/pipeline-folders` returned `{folders:[],assignments:[]}`
before the grantee filed).

Client: `pipelineListRole` is fail-closed (server `accessRole` first, else owner only on an exact `ownerId` match; a
missing owner or user is `viewer`); `PipelineListTable` derives `isOwner = !isShared` from it (no optional `isOwner`
prop). Readers of `state.pipelines.items` re-enumerated by grep: the seven non-list readers use `selectOwnedPipelines`;
`usePickerSelection` keeps all items with a "Shared" subtitle; `usePipelineOwnership` (id lookup comparing `ownerId` to the
caller) stays correct for shared items; App.tsx / `usePipelineOwnPipeline` read no items. A pipeline created in-session is
pushed from the POST response, which carries `ownerId` (checked live), so it is classified `owner` and not marked shared.

File length: nothing created or grown past ~400 lines (largest grown: PipelineService.scala 371 -> 380,
ResourceContextList.tsx 301 -> 323, PipelineRepository.scala 275 -> 322).

### Phase 3: UI Review — PASS
Checked against the running app on port 7509 (lane servers via `start-servers.sh`; page confirmed on 7509, no open
dialog before each result), as a real grantee with a viewer and an editor grant and as the owner:
- Grantee `/pipelines`, cold load, dark and light, 1440 / 1100 / 768 / 390: both shared rows marked "SHARED" in the table
  and the side list; accessible names "<name> (Shared)"; no Share or Delete on shared rows; "Move to" present once the
  grantee has a folder. The side-list badge is styled on a cold load of `/pipelines` (computed background, colour, 10px
  type and 2px 8px padding identical to the table badge): `ResourceContextList.tsx` imports `DashboardList.css`, which
  `@import`s `DashboardList.rows.css`, so the lazy-chunk concern does not hold. No horizontal page overflow at 1100.
- Keyboard: Tab from "Move to" focuses "Grantee work", Enter files it; the filing survives a reload and the API shows only
  the grantee's folder. Drag in the side list is covered by the e2e (green).
- Desktop breadcrumb on a cold load of the shared pipeline's detail route shows its name; the phone picker sheet lists both
  shared pipelines subtitled "Shared".
- Owner `/pipelines`: no badge; Move to, Share and Delete on every row; the owner's folder filing intact.
- Revoke: the grantee's next `?include=shared` drops the pipeline.
- Console: only a pre-login `401 /api/auth/me` and a `404 .../schedule` on the shared pipeline's detail page (no
  schedule exists; detail-page behaviour this change does not touch).
Screenshots: `/home/matt/Development/helio/.concertino/scratch/HEL-2077/eval1/` (`grantee-overview-dark-1440.png`,
`grantee-overview-light-1440.png`, `grantee-overview-dark-768.png`, `grantee-overview-light-390.png`,
`grantee-phone-sheet-light-390.png`). Visual cohesion judgement is left to the skeptic.

### Overall: PASS

### Change Requests
None.

### Non-blocking Suggestions
- `frontend/src/features/pipelines/ui/PipelineListTable.css:123-138 (rule at :125)` adds a fourth copy of the "Shared" pill
  (`.pipeline-list-table__shared-badge`) with a "keep equal" comment, but the HEL-1782 parity test
  (`frontend/src/features/dashboards/ui/DashboardChipRow.css.test.ts:70-74`) compares only the chip, sidebar and Home
  copies. Either add `PipelineListTable.css` `.pipeline-list-table__shared-badge` to that parity assertion (comparing the
  shared declarations) or reuse `.dashboard-list__shared-badge` as `ResourceContextList.tsx` already does. Today the values
  match; nothing stops them drifting.
- `backend/src/test/scala/com/helio/testsupport/SharedPipelineSeeds.scala:24` seeds each root with `id = pipeline id`, so
  the seam fixture's `roots[].id` reads `{{PIPELINE_*}}`. A distinct root UUID would let the fixture catch a client that
  confuses a root id with a pipeline id.
- In dev/CI (BYPASSRLS) a revoked grantee's stale folder assignment is still returned by `GET /api/pipeline-folders`
  (observed live); this is the documented D6 trade-off, enforced only by RLS in prod and proven on the RLS harness.
- `frontend/src/features/pipelines/services/pipelineService.ts:45` `fetchPipelines` is noted as inert with no non-test
  importer; deleting it would be simpler than documenting it.
