## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD fcdb0228a60a2eb445d250dfe639d58ee019efb6. The change dir is untracked, so I reviewed the files on disk.

### What I verified (with evidence)

- **Cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/tidy-shared-schedule-tests/HEL-2115`.
- **Round-1 CR1 is resolved.** design.md Decision 3 and tasks.md 3.1 now fix the test's home and shape:
  - **Home:** `PipelineScheduleListRoutesSpec`, in the "GET /api/pipeline-schedules" group.
  - **Body:** the test must use a route-produced body. A hand-built JSON object is explicitly ruled out.
  - **Assertions:** the source entry has no `nextRunAt` key, and the raw body passes `validationErrors(compile(...))`, with the body in a `withClue`.
  - **Red first:** the red run is committed as .txt before the schema edit.
  - **Seam fixture:** it stays unchanged.
- **The pinned test is buildable and will go red for the stated reason.** I checked each part against the code:
  - **Seeding works.** `seedPipeline(owner, name, sources, nextRun: Option[String], enabled = true)` exists at `PipelineScheduleListRoutesSpec.scala:30`. With `None` it inserts `next_run_at` NULL.
  - **The route produces the entry.** `PipelineScheduleRepository.listEnabledWithSources` (lines 86-92) joins on `s.enabled` only. It has no `next_run_at IS NOT NULL` filter. So a source whose only enabled pipeline has a null next run still yields an entry with `nextRunAt = None` (line 95), which spray-json omits.
  - **The red failure names only `nextRunAt`.**
    - The schema at `schemas/pipelines/pipeline-schedule-list-response.schema.json:80` has `$defs.source.required` = `[..., "nextRunAt", ...]`. That will produce the `required` violation.
    - The pipeline item's required list (line 57) already excludes `nextRunAt`/`lastRunAt`, so the item in the same body adds no other violation. The red message will name `nextRunAt` alone.
  - **The helpers exist.** `JsonSchemaValidation.compile(relativePath)` and `validationErrors(schema, compactJson)` are at `JsonSchemaValidation.scala:59,67`.
  - **One small gap.** The spec's `get` helper returns a parsed `JsObject`. The executor will need the raw `responseAs[String]`, either through a small variant of the helper or `.compactPrint`. Either way it is still a route-produced body.
- **Spec delta:** it adopts the round-1 optional wording note: "`nextRunAt` is null only when every feeding pipeline's `nextRunAt` is null". It adds the omission sentence and keeps both canonical scenarios. The header matches canonical `openspec/specs/pipeline-schedule-list-api/spec.md` verbatim. The new scenario matches the pinned test.
- **Round-1 non-blocking notes:**
  - All three Decision 1 notes are now binding in design.md:
    - the names helper reads only `pipelineName`;
    - the lines 60-61 role sites are covered;
    - the duplicate mutation targets the dedupe in `PipelineScheduleService`.
  - Decision 2 states that the request count covers requests only up to the settle point.
- **AC coverage:** AC1 is covered by 1.x, AC2 by 2.x, and AC3 by 3.x. No production code changes and no scope drift. The schema `description` update is in scope: it is the same contract.
- **Internal consistency:** proposal, design, tasks and the spec delta agree. I found no TODO/TBD placeholders.

### Verdict: CONFIRM

### Non-blocking notes

- The current schema `description` says "A null nextRunAt/lastRunAt is omitted on the wire". Decision 3 already plans to extend that wording to cover the source item, and the executor should carry it through.
- tasks.md has an empty `## Standing Constraints` heading. That is harmless.
