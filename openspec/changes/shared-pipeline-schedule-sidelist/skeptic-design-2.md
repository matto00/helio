## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 038ca557df1bab7aaf1e8687f13529ebff10c2d9 (main; the change dir is untracked). I started cold: every
design.md claim below was re-checked against the live tree.

### What I verified (with evidence)

- **Round-1 CR1 (the RLS proof named the BYPASSRLS harness) is fixed.** The Context section, D6 and task 1.3 now name
  `PipelineSharedListRlsRoutesSpec` / `TwoUserRlsApiFixture` as the AC4 proof.
  - That fixture builds `helio_app_test` as `NOSUPERUSER NOBYPASSRLS` and wires `DbContext(appDb, privilegedDb)`
    (`TwoUserRlsApiFixture.scala`, beforeAll).
  - The spec asserts `rolsuper`/`rolbypassrls` are false (`PipelineSharedListRlsRoutesSpec.scala`, "the role harness").
  - `PipelineSharedListBypassRlsSpec` is now named only as the superuser twin.
  - Each of mutations (a)-(d) is mapped to a concrete spec.
- **Round-1 CR2 (390 px left open) is fixed.** D6 and task 4.1 now state that the side list is not mounted at 390 px,
  set the side-list matrix to desktop in light and dark, and assert at 390 px that the list is absent and the detail
  chip is read-only. Ground truth agrees: `App.tsx:103-104` (`showRail = !isPhoneShell`) and
  `useIsPhoneShell.ts` (`(max-width: 768px)`).
- **The system pool really bypasses RLS on the test harness.** `privilegedDb` runs `SET ROLE helio_privileged`, and
  `V34__rls_privileged_role.sql:18` creates it `BYPASSRLS`. So D3's internal schedule read returns rows on the RLS
  harness (V62's `pipeline_schedules` policy is owner-only), and the RLS spec can see a grantee's shared schedule
  rather than a vacuous empty list.
- **The mutations would actually go red.**
  - **(a): checked against `listRole`.** `PipelineRepository.listRole` maps a row with no grant to `viewer`
    (`grantRole.getOrElse("viewer")`, PipelineRepository.scala ~225). If the predicate is dropped on the superuser
    pool, a stranger's candidate row comes back as `viewer`. It passes D3's editor/viewer filter and is fed to the
    internal read, so the stranger case goes red.
  - **(c):** an all-enabled internal read leaks P to stranger C on either harness.
  - **(b) and (d):** sound as described.
- **Step 1 is reusable as described.** `listVisibleSummaries` (PipelineRepository.scala:189-220) joins on
  `granteeId === uid` for the editor and viewer roles. It keeps `ownerId === uid || grant`, runs under
  `withUserContext`, then reads on the system pool for exactly `roleById.keySet`. The D2 extraction of
  `visibleRoles` is a pure lift.
- **The current read is owner-only.** `listEnabledWithSources` runs two statements, both filtered
  `p.owner_id = $owner`, under one `withUserContext` (PipelineScheduleRepository.scala:79-105). Sources stay
  owner-scoped, as D3 claims.
- **One client reader of `/api/pipeline-schedules`.** A frontend grep finds only `pipelineScheduleListService.ts`,
  `scheduledItemsSlice.ts`, the type file and `ResourceContextList.tsx`. helio-mcp has no hit.
- **How row meta is built.** Meta is keyed by `pipelineId` over `scheduled.items` (ResourceContextList.tsx ~96-100),
  so D5's "no new branch" holds. The pipelines collection is already fetched with `include: "shared"`
  (`pipelineService.ts:39`).
- **The detail chip is read-only by default.** `SpineScheduleChip.tsx:15` sets `readOnly = true`, so it fails closed
  for a grantee (HEL-1837). The schedule response schema has `additionalProperties: false`, and task 2.5 plans the
  `accessRole` delta.
- **The statement-count harness exists.** `CountingDataSource` and the `wrapPool` hook are in
  `TwoUserRlsApiFixture`, used as in `DashboardListStatementCountSpec`. D3's constant-count argument holds: shared
  mode adds one statement on each of two contexts, independent of N.
- **AC trace.**

  | AC | Where it is covered |
  | --- | --- |
  | AC1 (side list shows the schedule) | D5, tasks 1.5, 3.3, 4.1 |
  | AC2 (write controls owner-only) | D5, tasks 3.3, 4.1: no side-list write exists, the chip is read-only, and the test asserts no PUT/DELETE |
  | AC3 (statement count) | D3, task 1.4: 1 vs 50, equality asserted, before/after recorded |
  | AC4 (revocation on an RLS harness) | D6, task 1.3 on the NOBYPASSRLS harness, revoked after a first read that saw the grant |

  No placeholders, no contradictions with the proposal or specs, and no scope drift.

### Verdict: CONFIRM

### Non-blocking notes

- **Add a public-only grant case.** Add one to the RLS spec (a grant with `grantee_id IS NULL` must not surface the
  schedule). `PipelineSharedListRlsRoutesSpec` already has this case for the list. Step 1's `granteeId === uid` join
  excludes it today, but nothing in the planned schedule specs pins it.
- **The sort order can differ between modes.** The merged re-sort in Scala ("then name") can order names differently
  from Postgres collation in the default-mode SQL `ORDER BY p.name` (case, accents). Either sort with one comparator
  in both modes, or make the interleaved-order test use names whose order does not depend on collation.
- **Owners pay for shared mode too.** The side list now always sends `include=shared`, so every user pays the two
  added statements, owners with no grants included. The empty-set skip saves only the internal read. That is
  acceptable, but the statement-count table should say so.
- **The domain model needs the role.** `ScheduledPipelineItem` (domain) has no `accessRole`, so the service merge needs
  a domain field or a response-level wrapper. That is the executor's choice, but keep `PipelineScheduleListResponse`
  emitting nothing in default mode (spray omits `None`).
- **Task order.** tasks.md lists 4.3 before 4.2. This is cosmetic.
