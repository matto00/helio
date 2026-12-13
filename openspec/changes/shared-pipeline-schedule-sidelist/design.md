## Context

Ground truth on main 038ca557d:

- The pipelines side list is `frontend/src/app/shell/ResourceContextList.tsx`. Its row meta "next <time>" (line ~99)
  comes only from `state.scheduledItems`, filled by `fetchScheduledItems` → `pipelineScheduleListService.ts` →
  one `GET /api/pipeline-schedules`. `formatNextRun` is also used by `SpineScheduleChip` (detail page), which is
  per-pipeline and already grantee-aware (HEL-1837). No other client reader of `/api/pipeline-schedules` exists, and
  helio-mcp does not call it.
- `PipelineScheduleRepository.listEnabledWithSources` (HEL-1574) runs two statements on the caller's user context,
  both filtered `p.owner_id = caller`: `items` and `sources`. Shared pipelines never appear.
- `pipeline_schedules` RLS (V62 `pipeline_schedules_owner`) is owner-only: a grantee's user context cannot read the
  schedule row at all. That is why HEL-1837's `find` authorizes with `PipelineRepository.findByIdShared` and then
  reads with `findByPipelineIdInternal` on the system context.
- HEL-2077's `PipelineRepository.listVisibleSummaries` already makes the shared-access decision in ONE statement on
  the caller's RLS context (`pipelines` LEFT JOIN the caller's `resource_permissions` rows of role viewer/editor,
  kept where `owner_id = caller OR grant present`), then reads detail on the system pool for exactly that id set.
  Its RLS proof is `PipelineSharedListRlsRoutesSpec` (extends `TwoUserRlsApiFixture`: NOSUPERUSER NOBYPASSRLS
  `helio_app_test` app pool, `rolsuper`/`rolbypassrls` asserted false); `PipelineSharedListBypassRlsSpec` is its
  superuser (BYPASSRLS, `HelioRouteTest`) twin where only the explicit predicate guards. Statement counting exists as `CountingDataSource` on
  `TwoUserRlsApiFixture` (`DashboardListStatementCountSpec`).

## Goals / Non-Goals

Goals: the specs in `specs/`. Non-goals: no migration, no change to `GET/PUT/DELETE /api/pipelines/:id/schedule`, no
change to the default `GET /api/pipeline-schedules` response, no shared sources in `sources`, no helio-mcp change, no
change to `GET /api/pipelines` (its response does not carry schedule fields).

## Decisions

### D1. Extend `GET /api/pipeline-schedules`, not the pipeline list
The side list already reads schedules from `/api/pipeline-schedules`; an `include=shared` mode there keeps one source
for row meta (owned and shared rows rendered by the same code, "the same way") and leaves the pipelines list contract
and its seven server callers untouched. Alternative rejected: carry schedule fields on `GET /api/pipelines?include=shared`
items. It widens a hot contract every pipeline reader consumes (palette, pickers, onboarding), splits the side list's
meta across two responses (owned from schedules, shared from summaries) and adds a schedule join to every list read.

### D2. One access decision on the caller's RLS context, reused from HEL-2077
Extract `listVisibleSummaries`' step 1 into `PipelineRepository.visibleRoles(user, tag): Future[Map[String, String]]`
(pipeline id → `owner|editor|viewer`) with no behaviour change, and call it from both `listVisibleSummaries` and the
new schedule read. One statement on the app pool under `withUserContext`; both guards from HEL-2077 D6 stay (the
explicit `owner_id = caller OR grant present` predicate, mandatory because dev/CI bypass RLS, and the
`pipelines_select` / `resource_permissions_pipeline_select` policies).

### D3. Shared schedule read on the system pool, restricted to the step-1 grant ids
New `PipelineScheduleRepository.listEnabledForPipelinesInternal(ids: Set[String]): Future[Vector[ScheduledPipelineItem]]`:
one `withSystemContext` statement, `pipeline_schedules s JOIN pipelines p ON p.id = s.pipeline_id WHERE s.enabled AND
s.pipeline_id IN (ids)`. Called only by the service with the ids step 1 returned with role `editor`/`viewer` in the
same request; an empty set skips it. The system pool is required because V62's schedule policy is owner-only (same
reason as HEL-1837's `findByPipelineIdInternal`); the access decision itself never runs on it. Owned items keep the
existing `listEnabledWithSources` read unchanged (it already covers role `owner`).

`PipelineScheduleService.listEnabled(user, includeShared: Boolean)`: default mode = today's call, verbatim. Shared
mode = `listEnabledWithSources` + `visibleRoles` + (non-empty) the internal read; merge owned items (`accessRole =
owner`) with shared items (role from step 1), re-sort by `nextRunAt` asc nulls last then name. `sources` = the owned
read's `sources`, untouched.

Statement count, as `CountingDataSource` counts (each context's `set_config` counted): default mode unchanged; shared
mode adds exactly the step-1 statement plus one internal statement (each with its context's `set_config`), constant
for 1 or 50 shared pipelines. The spec records the measured before (default mode and today's main) and after numbers
for 1 and 50 shared scheduled pipelines and asserts equality between 1 and 50.

### D4. Wire shape
`ScheduledPipelineItem` response gains `accessRole: Option[String]`: `Some` on every item in shared mode, `None`
(omitted) in default mode. `include` accepts only `shared`; any other value is `400 {"message":"include must be 'shared'"}`
(the `GET /api/pipelines` check style). Schema `pipeline-schedule-list-response.schema.json` item gains optional
`accessRole: enum [owner, editor, viewer]` (`additionalProperties` stays false).

### D5. Client
`fetchPipelineScheduleList()` sends `include=shared` (its only consumer is the side list; the sources branch reads
`sources`, unchanged). `ScheduledPipelineItem` type gains `accessRole?`. `ResourceContextList` needs no new branch:
meta is keyed by `pipelineId`, so a shared row now gets its "next <time>" from the same loop. No write control is
added; the side list has none today. Proof of "no schedule write from the side list": a jest test of the shared row
asserting its controls (link, Move to, drag) and that no PUT/DELETE schedule request is issued, plus the e2e asserting
the opened detail page shows the read-only chip (HEL-1837) and no PUT/DELETE `/schedule` request across the flow.

### D6. Proof
- RLS harness: a new `PipelineScheduleSharedListRlsRoutesSpec` on the `PipelineSharedListRlsRoutesSpec` /
  `TwoUserRlsApiFixture` pattern (NOSUPERUSER NOBYPASSRLS `helio_app_test` app pool, `rolsuper`/`rolbypassrls`
  asserted false), driving the real route: owner, viewer grantee, editor grantee, revoked grantee (grant row deleted
  after a first read that saw it), stranger; owned `sources` never leak to the grantee. This spec is the proof of AC4.
- BYPASSRLS twin: a new `PipelineScheduleSharedListBypassRlsSpec` on the `PipelineSharedListBypassRlsSpec`
  (`HelioRouteTest`, superuser) pattern with the stranger and revoked cases, where only the explicit predicate guards.
- Mutations recorded red, each on a named spec: (a) drop the `owner_id = caller OR grant present` predicate in step 1
  → red in `PipelineScheduleSharedListBypassRlsSpec` (stranger sees P); (b) drop the predicate AND run step 1 on the
  system pool → red in `PipelineScheduleSharedListRlsRoutesSpec` (stranger / revoked see P); (c) pass the internal
  read every candidate id instead of the step-1 grant set (e.g. all enabled schedules) → red in both specs' stranger
  case; (d) swap the editor/viewer role mapping → red in the role assertions of `PipelineScheduleSharedListRlsRoutesSpec`.
  The route spec also asserts an owned and a shared item with interleaved `nextRunAt` come back in merged order.
- Statement count spec (`TwoUserRlsApiFixture` + `CountingDataSource`) for 1 and 50 shared scheduled pipelines.
- Seam: the real route writes `shared-test-fixtures/pipeline-schedules/shared-schedule-list-response.json`
  (owner + viewer + editor items, placeholders for ids/timestamps); a client contract test reads it through
  `fetchPipelineScheduleList`'s normalization.
- Client red first: a `ResourceContextList` jest test where a shared pipeline has a schedule shows "next …".
- e2e (new, fast, per-test users per the HEL-2109 rate lesson): owner schedules and shares a pipeline; grantee sees
  "next …" on the shared row in the side list (desktop width, light and dark); the row opens the detail page whose
  schedule chip is read-only; no PUT/DELETE `/schedule` request across the flow; revoke then a FULL page reload
  (the slice reuses a fetch for 60 s, `SCHEDULED_ITEMS_MAX_AGE_MS`) → row and meta gone. The e2e revoke step only
  shows the client drops the row (meta is attached only to rows in the pipeline collection); it is not the proof that
  the schedule read drops it, which is the RLS spec above.
- 390 px: the side list is not mounted at or below 768 px (`App.tsx` `showRail = !isPhoneShell`,
  `useIsPhoneShell.ts` `(max-width: 768px)`). The e2e asserts the context list is absent at 390 px and that a phone
  grantee sees the schedule on the shared pipeline's detail page as the read-only chip (light and dark).
- Docs: update the schema `description` and `pipelineScheduleListService.ts` doc comment for `include=shared`.

## Risks / Trade-offs

- [Privileged read of schedule rows] → identical exposure to HEL-1837's per-pipeline read; ids restricted to the
  step-1 set of the same request.
- [Grant revoked between step 1 and step 2] → that one response may still list it; the next request drops it.
- [`listVisibleSummaries` refactor] → behaviour-preserving extraction; its existing specs (incl. the RLS spec) must
  stay green unchanged.

## Migration Plan

No migration. Additive optional field behind an opt-in query param. Rollback: revert the PR.

## Planner Notes

- Self-approved: `include=shared` on the schedules list mirrors HEL-2077/HEL-1773; default response untouched.
- Self-approved: shared sources stay out of `sources` (sources are not shared; HEL-2092).
