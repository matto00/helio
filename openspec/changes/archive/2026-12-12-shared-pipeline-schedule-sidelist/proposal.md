## Why

HEL-2077 put pipelines shared with a user into that user's side list (`GET /api/pipelines?include=shared`), but the
side list's "next <time>" meta comes from `GET /api/pipeline-schedules`, whose read joins `p.owner_id = caller`. A
grantee therefore sees their own pipelines' next run and nothing for a shared pipeline, although HEL-1837 already lets
them read that same schedule one pipeline at a time (`GET /api/pipelines/:id/schedule`).

## What Changes

- `GET /api/pipeline-schedules` accepts `include=shared` (any other `include` value is `400`, same check as
  `GET /api/pipelines`). In that mode `items` also lists the enabled schedule of every pipeline the caller holds a
  live `editor`/`viewer` grant on, and every item carries `accessRole` (`owner` | `editor` | `viewer`). The default
  mode (no `include`) is byte-for-byte unchanged. `sources` is unchanged in both modes: it stays owner-scoped (sources
  are never shared, HEL-2092), so a grantee never learns the owner's source ids or names through it.
- The added read costs a fixed number of statements (one RLS-enforced access read on the caller's context plus one
  schedule read for exactly that id set), independent of how many pipelines are shared.
- The side list (`ResourceContextList`, pipelines kind) fetches the schedules with `include=shared` and shows a
  shared pipeline's next run exactly as it shows an owned one. Nothing in the side list writes a schedule; the
  shared row's link leads to the detail page, whose schedule chip is already read-only for a grantee (HEL-1837).
- Contract: `schemas/pipelines/pipeline-schedule-list-response.schema.json` gains optional `accessRole` on items; a
  seam fixture written by the real route is read by a client contract test.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `pipeline-schedule-list-api`: adds the `include=shared` mode, `accessRole`, the bounded statement count and the
  revocation/stranger rules.
- `app-shell-rail`: the pipelines side list shows a shared pipeline's next run, read-only.

## Impact

- Backend: `PipelineScheduleRepository`, `PipelineScheduleService`, `PipelineScheduleRoutes`,
  `PipelineScheduleProtocol`, `PipelineRepository` (shared access read reused from HEL-2077's `listVisibleSummaries`
  step 1), tests (route, statement count, RLS harness, seam).
- Frontend: `pipelineScheduleListService`, `scheduledItemsSlice`, `pipelineSchedule` types, `ResourceContextList`,
  tests, one e2e spec.
- Schema: `pipeline-schedule-list-response.schema.json`; seam fixture under `shared-test-fixtures/`.
- No migration. No helio-mcp change. No change to `GET /api/pipelines/:id/schedule`, PUT or DELETE.
