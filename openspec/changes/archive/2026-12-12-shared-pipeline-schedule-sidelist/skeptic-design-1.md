## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 038ca557df1bab7aaf1e8687f13529ebff10c2d9 (main; change dir untracked).

### What I verified (with evidence)

- **Side list reads schedules only from `/api/pipeline-schedules`.** `frontend/src/app/shell/ResourceContextList.tsx:69,86,97-111`
  builds row meta from `state.scheduledItems` (`items` for pipelines, `sources` for sources). Confirmed.
- **No other client reader of `/api/pipeline-schedules`.** A repo grep finds only `pipelineScheduleListService.ts`,
  `scheduledItemsSlice.ts`, `ResourceContextList.tsx`, the type file and test mocks. `state.scheduledItems` is selected
  only in `ResourceContextList.tsx:69`. helio-mcp has no hit for it. Confirmed.
- **Sources branch unaffected.** The sources list reads `scheduled.sources` (`ResourceContextList.tsx:104`), and the
  design keeps `sources` owner-scoped and byte-identical. Confirmed.
- **The owner-only read.** `PipelineScheduleRepository.listEnabledWithSources` (lines 79-105) runs two statements, both
  `p.owner_id = $owner`, zipped in one `withUserContext`. Confirmed.
- **V62 schedule policy is owner-only.** `V62__pipeline_schedules.sql:46-53` has `pipeline_schedules_owner` with
  `p.owner_id = current_setting(...)`. No later migration adds a policy on `pipeline_schedules`. So the system-pool
  read in D3 is needed, the same as HEL-1837's `findByPipelineIdInternal` (`PipelineScheduleRepository.scala:72-73`,
  called after `findByIdShared` at `PipelineScheduleService.scala:41-48`). Confirmed.
- **HEL-2077 step 1 is reusable.** `PipelineRepository.listVisibleSummaries` makes one left join on the caller's
  `resource_permissions` rows (roles editor and viewer) under `withUserContext`, with the explicit
  `ownerId === uid || grant.isDefined` predicate. It then reads on the system pool for exactly `roleById.keySet`.
  `listRole` maps an owner who also holds a grant row to `owner`, so D3's editor/viewer filter cannot duplicate an
  owned item. The policies `pipelines_select` and `resource_permissions_pipeline_select` exist
  (`V39__pipeline_sharing_grants.sql:79,104`). Grants have no expiry column, and revocation deletes the row. Confirmed.
- **Statement-count harness exists.** `TwoUserRlsApiFixture` (NOSUPERUSER NOBYPASSRLS `helio_app_test` app pool plus a
  `helio_privileged` pool) and `CountingDataSource`, wired per pool in `DashboardListStatementCountSpec.scala:27-28`.
  Confirmed.
- **The `include` check style.** `PipelineRoutes.scala:34` returns `ErrorResponse("include must be 'shared'")`.
  Confirmed.
- **The schema** has `additionalProperties: false`, so D4's added optional `accessRole` is a required schema delta. It
  is planned (task 2.5).
- **AC coverage.** AC1 is covered by D5, task 3.3 and the e2e. AC2 (write controls owner-only) is covered by D5:
  `ResourceContextList` has no schedule write today and the detail chip is read-only per HEL-1837. AC3 (statement
  count) is covered by D3 and task 1.4. AC4 (revocation on an RLS harness) is covered by D6 and task 1.3, but the
  harness it names is wrong; see Change Request 1.
- **Is the side list rendered at 390 px? No.** `frontend/src/app/App.tsx:103-104` sets `showRail = !isPhoneShell` and
  `showList = showRail && ...`. `useIsPhoneShell.ts:6` defines the phone shell as `(max-width: 768px)`. The context
  list is not mounted at 390 px.
- **The RLS spec D6 names.** `PipelineSharedListBypassRlsSpec.scala:15-17` documents itself as "the shared pipeline list
  on a superuser (BYPASSRLS) pool, where the database policy does nothing". It extends `HelioRouteTest`, not the RLS
  fixture. The RLS-enforcing spec is `PipelineSharedListRlsRoutesSpec.scala`, which extends `TwoUserRlsApiFixture` and
  asserts `rolsuper = false` and `rolbypassrls = false` (lines 9-13 and 33-39).

### Verdict: REFUTE

### Change Requests

1. **The RLS proof points at the BYPASSRLS harness.** In design.md, Context bullet 4 says "Its RLS proof is
   `PipelineSharedListBypassRlsSpec`". D6 says "RLS harness (non-BYPASSRLS, FORCE RLS, role flags asserted), new spec
   on the `PipelineSharedListBypassRlsSpec` pattern". tasks.md 1.3 says "pattern of `PipelineSharedListBypassRlsSpec`,
   role flags asserted".
   - **Why it matters.** That spec is the superuser (BYPASSRLS) harness on `HelioRouteTest`. An implementer who copies
     the named pattern gets a revocation test that passes on the explicit predicate alone. That is exactly the
     dev/CI-masks-RLS trap AC4 forbids, and the parenthetical ("non-BYPASSRLS ... role flags asserted") contradicts the
     file it names.
   - **Required fix.** Name `PipelineSharedListRlsRoutesSpec` / `TwoUserRlsApiFixture` (the `helio_app_test`
     NOSUPERUSER NOBYPASSRLS app pool, with the role-flag assertion) as the pattern for the owner, viewer, editor,
     revoked and stranger cases and the `sources` non-leak case, in Context, D6 and tasks 1.3.
   - Keep `PipelineSharedListBypassRlsSpec` named only as the harness for mutation (a), the dropped predicate. In D6,
     name which concrete spec catches each mutation (a)-(d).
2. **The 390 px decision is left open, but the code already answers it.** D6 says "if the side list renders at
   390 px", and tasks 4.1 says "390 px where the side list renders (state which)".
   - The side list is not mounted at or below 768 px (`App.tsx:103-104`, `useIsPhoneShell.ts:6`).
   - State this in design D6 and tasks 4.1. Set the e2e matrix to desktop widths only (light and dark) for the side
     list.
   - Either drop the 390 px side-list step, or turn it into an explicit assertion that the context list is absent at
     390 px and a pointer to where a phone grantee sees the schedule (the detail page's read-only chip). An implementer
     should not have to rediscover this or pad the evidence with a vacuous 390 px screenshot.

### Non-blocking notes

- **The client-side revoke check does not prove the meta is gone.** Row meta is attached only to rows in
  `collection.items` (`ResourceContextList.tsx:118-124`). Once the pipeline list drops a revoked pipeline, its meta
  disappears whatever `/api/pipeline-schedules` returns. So the e2e "revoke → row and meta gone" step cannot show that
  the schedule read dropped it. The backend RLS spec is the real proof, and the design should not claim more for the
  e2e step.
- **The client cache can mask the revoke.** `scheduledItemsSlice` reuses a fetch for 60 s (`SCHEDULED_ITEMS_MAX_AGE_MS`).
  The e2e revoke step must do a full reload, or it can pass or fail on cache age.
- **Two docs to update.** The schema `description` and the `pipelineScheduleListService.ts` doc comment both say "the
  caller's enabled schedules". Update them for `include=shared` in the same change.
- **A test assertion D3's sort implies.** Merged items are re-sorted, so an owned item and a shared item with
  interleaved `nextRunAt` should be asserted in order in the route spec.
