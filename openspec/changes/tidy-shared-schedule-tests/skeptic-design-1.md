## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD fcdb0228a60a2eb445d250dfe639d58ee019efb6. The change dir is untracked, so I reviewed the files on disk.

### What I verified (with evidence)

- **Cwd guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/tidy-shared-schedule-tests/HEL-2115`.
- **AC coverage:** each of the 3 ACs maps to a task group (1.x RLS names, 2.x e2e read count, 3.x schema). Nothing goes beyond the ticket's scope. The plan changes no production code. I checked that claim against the code:
  - `PipelineScheduleProtocol.scala:42-47,61`: `ScheduledSourceItemResponse.nextRunAt: Option[String]`, so spray-json omits it when it is None.
  - `pipelineScheduleListService.ts:20-23`: the client normalizes it with `?? null`.
  - `pipelineSchedule.ts`: `ScheduledSourceItem.nextRunAt: string | null`.
  - `pipelineId` and `pipelineName` are non-Option `String` in `PipelineScheduleList.scala:19-25`, so keeping them `required` is correct. Only `nextRunAt` is wrong.
- **Schema premise confirmed:** in `schemas/pipelines/pipeline-schedule-list-response.schema.json`, `$defs.source.required` = `["sourceId","sourceName","nextRunAt","pipelineId","pipelineName"]`. The repository query is `listEnabledWithSources` (`PipelineScheduleRepository.scala:80-104`). Its `s.next_run_at` can be NULL (`NULLS LAST`), so a valid response can fail the schema today.
- **Spec delta:** the MODIFIED requirement name matches the canonical one exactly (`openspec/specs/pipeline-schedule-list-api/spec.md:24`). Its body repeats the canonical text in full, adds the omission sentence, and keeps both existing scenarios.
- **RLS spec premise (driver asked me to check this):** `roles()` (`PipelineScheduleSharedListRlsRoutesSpec.scala:26-28`) builds `Map[name -> role]` and compares the whole map. A leaked pipeline therefore already shows by name in ScalaTest's `Map(...) did not equal Map(...)` message, so the ticket's "roles before names" premise is weaker than it sounds. The real gaps are:
  - (a) no explicit extra/missing naming;
  - (b) `.toMap` collapses a pipeline listed twice into one entry.

  Design §Context states (b), and Decision 1 makes the executor record the baseline message, so the report has to say honestly what improved. That handles it adequately.
- **e2e "one schedule read" (driver asked me to check this):**
  - The comment is at `e2e/hel2096-shared-pipeline-schedule-sidelist.spec.ts:88`, and nothing asserts it.
  - The only dispatcher is `ResourceContextList.tsx:86-88` (`useEffect(..., [dispatch])`).
  - `main.tsx:117` wraps the app in `React.StrictMode`, so dev double-invokes the effect. The thunk `condition` (`scheduledItemsSlice.ts:42-47`) returns false while `status === "loading"`. `pending` is dispatched synchronously, so the StrictMode re-run is deduped. A refetch happens only after 60 s.
  - The fetch is issued at mount, before the response arrives, so any duplicate would land before the settle point (row plus `next` meta visible) and the count would catch it.
  - So deterministically one read is plausible. Decision 2's stability gate (5 passes) and the remove-the-comment fallback are sound.
- **Schema test home (driver asked me to check this):**
  - The backend `JsonSchemaValidation.compile` helper is the established mechanism (about 20 specs use it).
  - `PipelineScheduleListRoutesSpec.scala` (177 lines) already has `seedPipeline(user, name, Seq(source), None)` (line 140), a `get(user)` helper, and a "sources" test group (lines 148-166).
  - `PipelineScheduleSharedListSeamSpec` compares against a committed fixture. Its setup produces a source only for B's own pipeline, which has a non-null next run.

### Verdict: REFUTE

One cheap but real ambiguity. The test that task 3.1 / Decision 3 describes can be read two ways, and the weaker reading does not satisfy the plan's own spec delta.

### Change Requests

1. **Pin the schema test to a route-produced body in a named home (design.md Decision 3, tasks.md 3.1).**
   - **Problem:** Decision 3 says "validates a response whose source item has no `nextRunAt`" and leaves the home to the executor. It even offers the fixture-comparing seam spec. A hand-built JSON object would meet that wording. It would not prove the spec delta's new scenario ("S's entry carries no `nextRunAt` key **and** the response validates"), and it would not catch drift between the serializer and the schema.
   - **Revise to:** add the test to `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineScheduleListRoutesSpec.scala`, in the `"GET /api/pipeline-schedules"` group. The test:
     - seeds a source whose only enabled pipeline has `nextRunAt` None (`seedPipeline(userA, ..., Seq(s), None)`);
     - GETs the real route;
     - asserts that the source entry has **no `nextRunAt` key** (`fields.contains("nextRunAt") shouldBe false`);
     - asserts that the raw body passes `JsonSchemaValidation.validationErrors(JsonSchemaValidation.compile("pipelines/pipeline-schedule-list-response.schema.json"), raw) shouldBe empty`, with the raw body in a `withClue`.

     It must be red on the current schema, with the `required` violation naming `nextRunAt`, before the schema edit. Leave the seam spec's committed fixture unchanged (task 3.3 still re-runs it). If the executor prefers a different home, the design must still require a route-produced body that has the key absent.

### Non-blocking notes

- Decision 1: the names helper must read `pipelineName` without touching `accessRole`, so a leaked item never throws in `roles()` before the names assertion runs. Lines 60-61 (`roles(userA).keySet` / `.values.toSet`) are also role sites and should get the helper too. The existing line 80 (`should have size 1`) already guards duplicates for the self-grant case only.
- For the duplicate mutation, the natural target is the owned+shared merge in `PipelineScheduleService.scala:~52`: drop the owner/self-grant dedupe. That avoids a seed change that alters the test's own expectations.
- Decision 2's comment should state that the count covers requests up to the settle point only (the design already requires this).
- The canonical spec wording "nulls only when every feeding pipeline's `nextRunAt` is null" predates this change and reads as if `pipelineId`/`pipelineName` could be null, which they cannot. Optional: say "`nextRunAt` is null only when...".
