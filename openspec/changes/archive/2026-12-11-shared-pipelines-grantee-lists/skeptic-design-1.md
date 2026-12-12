## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD f9aafc47f890c1d615fb92e3d31f62ce626b7114. The change dir is untracked, so there is no committed planning diff to review.

### What I verified (with evidence)

- **Scope.** The ticket AC covers pipelines and sources. The owner ruling (workflow-state.md comment, escalation e4a81c `split-pipelines-first`) moves sources to HEL-2092. C1 records this. I did not count missing source sharing against the change.
- **D1 holds.** `PipelineRepository.listSummaries` (:155) has 7 server callers: `PipelineService:99/241`, `WorkspaceSearchService:83`, `WorkspaceContextService:122`, `PipelineContextAnalyzeReads:34`, and `PipelineRoutes:32` through the service. Adding a separate read is the right call, and C2 holds.
- **D2 step 1 RLS facts.**
  - `pipelines_select` (V39) is `helio_can_access_pipeline`. It admits the owner, or any named grant row where `resource_type='pipeline'` and `grantee_id = caller`. It does not check the role.
  - `resource_permissions_pipeline_select` shows the grantee their own row and shows the owner every row on their pipelines.
  - V16 constrains `role IN ('viewer','editor')` and `UNIQUE (resource_type, resource_id, grantee_id)`. So the planned LEFT JOIN, filtered on `grantee_id = caller`, returns at most one row per pipeline.
  - V40 re-owns the helper to `helio_privileged`.
- **D2 step 2 leaks nothing new.** `findSummaryByIdShared` (:108) already returns the same `summaryQuery` plus `rootsByPipelineId` on `withSystemContext` to any named grantee. `PipelineService.findSummaryById` (:102) serves it on `GET /api/pipelines/:id`, and `toSummaryResponse` is the same mapper. The list adds no field a grantee cannot already read one pipeline at a time, and it carries nothing about other grantees.
- **Scoped PATs.** `AuthDirectives.confineScopedToken` (:159) refuses a scoped PAT on any non-`hooks` path, so `include=shared` cannot be reached with a scoped token.
- **Folder assignments.** `ResourceFolderRepository.list` (:25-38) filters `a.owner_id = caller` and JOINs `pipelines` on `withUserContext`. A revoked grant therefore drops the filing only where RLS is enforced. The owner's folders never reach the grantee because of the `owner_id` predicate. Pipeline moves go through `accessChecker.requireAccess("pipeline", ...)` (`ResourceFolderService:83`).
- **RLS harness.** `ResourceFolderRlsSpec` builds `DbContext(appDb as rls_app NOBYPASSRLS, privDb as helio_privileged)`, so step 2's `withSystemContext` works there. Its pipelines have no roots or sources. The new spec has to seed both for step 2's INNER joins, which is implied but not stated.
- **Schema.** `pipeline-summary.schema.json` has root `additionalProperties: false`, so task 2.4 is required, and it is planned.
- **Client readers.** I ran my own grep of `state.pipelines`.
  - D4 lists 8 readers. The grep also finds `usePipelineOwnership.ts:43` (looks up `ownerId` by id; shared items make it more accurate, so keeping all items is fine), `useResourceIndexing.ts:30` (status only), `App.tsx:82` (`createModalOpen` only) and `usePickerSelection.ts:141`. See CR2 for the last one.
  - `getPipelines()` (`pipelineService.ts:36`) has exactly one caller: the thunk `pipelinesThunks.ts:66`. Sending `include=shared` there reaches no other direct caller.
- **Fail-closed role.** `dashboardAccessRole`/`isSharedDashboard`/`selectOwnedDashboards` (`dashboardAccess.ts`) is the precedent D4 mirrors. `features/pipelines/failClosedRoleGuard.test.ts` exists. `PipelineListTable.tsx:184` already derives `isOwner` from `ownerId` for Share. Delete is offered unconditionally (:255), as D5 states.
- **File lengths** (soft budget ~400, CONTRIBUTING.md:24):

  | File | Lines now |
  |---|---|
  | `PipelineRepository.scala` | 275 |
  | `PipelineService.scala` | 371 |
  | `PipelineRoutes.scala` | 133 |
  | `PipelineProtocol.scala` | 256 |
  | `PipelineListTable.tsx` | 289 |
  | `ResourceContextList.tsx` | 301 |
  | `pipelinesSlice.ts` | 353 |
  | `pipelinesThunks.ts` | 241 |
  | `usePickerSelection.ts` | 197 |

  Only `PipelineService` is close. A service method of about 10 lines keeps it under 400, but the executor should check.

### Verdict: REFUTE

### Change Requests

1. **The D6 mutation plan names two mutations that cannot go red, and D2 overstates who makes the access decision.**
   - Step 1 has two independent guards:
     - the explicit predicate (`owner_id = caller OR caller's viewer/editor grant`);
     - the `pipelines_select` RLS policy (owner OR any named grant; V16 allows only viewer/editor).
   - Each guard on its own produces exactly the same row set. So on the NOBYPASSRLS harness:
     - "drop the owner/grant filter in step 1" changes nothing, because RLS still filters. The mutation survives.
     - "run step 1 on the system pool" also changes nothing, because the explicit predicate still filters. The mutation survives.
   - The executor is told to record both as red. That is either impossible or invites a mislabelled run.
   - Revise D2 and D6 to say that the two layers are redundant on purpose. The explicit predicate is the only guard in dev and CI, where the test and app DB role bypasses RLS (see the `ResourceFolderRlsSpec` header and MISTAKES.md). RLS is the guard in prod. The explicit predicate is mandatory.
   - Then plan mutations that can actually go red, and name the spec that catches each:
     - (a) drop the explicit predicate: red on the superuser route spec (a stranger's pipeline is listed);
     - (b) drop the explicit predicate AND move step 1 to `withSystemContext`: red on the RLS harness;
     - (c) swap the role mapping: red;
     - (d) step 2 reading ids not taken from step 1 (for example, every pipeline): red.

2. **`usePickerSelection` (pipelines case) should not be an owned-only reader.**
   - `shared/chrome/usePickerSelection.ts:139-153` drives the phone picker sheet and the desktop breadcrumb (`activeItemName`). The HEL-1773 precedent this design follows shows shared dashboards there with a "Shared" subtitle (:94-101).
   - Under D4, a grantee who opens a shared pipeline from the context list sees it highlighted (`aria-current`) but gets no breadcrumb name.
   - The phone pipeline sheet would leave out shared pipelines, while the phone dashboard sheet includes them. That is inconsistent with the AC "in the side lists, marked as shared".
   - Required:
     - Move `usePickerSelection` out of the owned-only list in D4.
     - Map shared pipelines with `subtitle: "Shared"` through the fail-closed `pipelineAccessRole`.
     - Add a spec scenario in `pipeline-grantee-list` and a jest test for it.
     - Add the phone sheet to the task 3.6/4.4 screenshot evidence.

3. **Make clear where the "assignments drop on revoke" claim is proven.**
   - `ResourceFolderRepository.list` drops a revoked grantee's filing only through the RLS-filtered JOIN. In dev and CI (RLS bypassed), the stale assignment is still returned. The UI hides it only because the pipeline row is gone.
   - State in D6 and task 4.2 that:
     - the assignments half of "Grant changes take effect" is proven only on the NOBYPASSRLS harness;
     - the e2e revoke step asserts the row disappearing from the overview and the context list, and does not assert `GET /api/pipeline-folders` assignments in dev.
   - Without this, an e2e assertion on assignments after revoke will fail in CI. It invites either a weakened assertion or a misdiagnosis.

### Non-blocking notes

- The proposal says MCP callers are "unchanged", but D3 puts `accessRole: "owner"` on every default-mode item. helio-mcp's pipeline list gains that field, which is harmless and additive. Reword it, or check that no helio-mcp byte-budget fixture snapshots the live list shape.
- D7: `normalizePipelineSummary` is module-private (`pipelinesThunks.ts:49`). The contract test needs it exported or tested through the thunk. Say which.
- The new RLS spec must seed `pipeline_roots` (position 0) and `data_sources` for both users. Step 2 INNER-joins them, and `ResourceFolderRlsSpec`'s seed has neither.
- Watch `PipelineService.scala` (371 lines) against the 400-line split rule.
- `GET /api/pipeline-schedules` meta in `ResourceContextList` stays owner-scoped. A shared pipeline shows no "next run" there. That is acceptable, but say it in the PR.
