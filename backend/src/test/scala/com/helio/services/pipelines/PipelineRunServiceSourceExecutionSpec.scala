package com.helio.services.pipelines

import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.services.pipelines.PipelineRunService
import org.apache.pekko.actor.typed.ActorSystem
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.engine.{InProcessPipelineEngine, StepKey}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.util.UUID

/** HEL-1974: the rest_api/sql, URL-backed CSV and previewStep base-source tests of `PipelineRunServiceSpec`; same subjects, shared setup in [[PipelineRunServiceSeedSupport]]. */
class PipelineRunServiceSourceExecutionSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport with PipelineRunServiceSeedSupport {

  "PipelineRunService.submit (HEL-758 rest_api/sql base-source execution)" should {

    "completes a real run for a healthy rest_api base source, populating the output DataType" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get
      response.blocked shouldBe false
      response.rowCount should be > 0

      snapshotRows(pid) should not be empty

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.head.status shouldBe "succeeded"
    }

    "completes a real run for a healthy sql base source, populating the output DataType" in {
      val dsId = seedSqlDs(embeddedPostgres.getPort)
      val pid  = seedPipeline(dsId)
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get
      response.blocked shouldBe false
      response.rowCount should be > 0

      snapshotRows(pid) should not be empty

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.head.status shouldBe "succeeded"
    }

    "fails an ordinary run for an unreachable rest_api source (422, last_run_status failed), not the old categorical-rejection message" in {
      val dsId = seedRestDs(RestFailureUrl)
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get shouldBe a[ServiceError.UnprocessableEntity]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"
      runs.head.errorLog.get should not include "Unsupported source type"

      val pipeline = await(pipelineRepo.findByIdInternal(pid)).get
      pipeline.lastRunStatus shouldBe Some("failed")
    }

    "fails an ordinary run for an unreachable sql source (422, last_run_status failed), not the old categorical-rejection message" in {
      val dsId = seedSqlDs(port = 1)
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get shouldBe a[ServiceError.UnprocessableEntity]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"
      runs.head.errorLog.get should not include "Unsupported source type"

      val pipeline = await(pipelineRepo.findByIdInternal(pid)).get
      pipeline.lastRunStatus shouldBe Some("failed")
    }
  }

  "PipelineRunService (HEL-862 URL-backed CSV, no ActorSystem threaded)" should {

    // `service` (this spec's shared fixture) is constructed with no `system`
    // argument (see beforeAll above) — mirrors every other fixture across the
    // codebase that omits it. Constructing it at all must not throw (design.md
    // Decision 3/task 6.7 — the csvUrlFetch seam closes over `system` LAZILY).
    //
    // That lazy-construction property is NOT what this test discriminates —
    // any non-`StepExecutionException` genericizes to the same
    // "Pipeline execution failed" errorLog constant (`PipelineRunService`'s
    // `transformWith` at the run-failure branch), so a real NPE would satisfy
    // this test's assertion just as well. The lazy-construction property is
    // proven elsewhere: by the fixture's own construction with no `system`
    // succeeding at all (`beforeAll` above, not aborting the suite), and
    // explicitly by `InProcessPipelineEngineLoadRowsSpec`'s
    // `noException should be thrownBy new InProcessPipelineEngine(fileSystem)`
    // test. What THIS test actually discriminates: a URL-backed CSV run under
    // a service constructed without an ActorSystem fails as an ordinary,
    // handled run failure — reaching the same ServiceResponse/errorLog shape
    // every other primary-source-load failure reaches — rather than
    // propagating an unhandled exception out of `submit`.
    "a URL-backed CSV run under a service constructed with no ActorSystem fails as a normal handled run failure, not an unhandled exception" in {
      val dsId = seedCsvUrlDs("https://pipeline-run-service.test/data.csv")
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get shouldBe a[ServiceError.UnprocessableEntity]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"
      // A primary-source-load failure (any IllegalArgumentException raised by
      // `engine.loadRowsWithStats`, including the engine's own "not configured"
      // Left from an unwired csvUrlFetch seam) is NOT wrapped in a
      // `StepExecutionException` — that wrapper only covers step-evaluation
      // failures inside `executeWithStepCounts`'s fold (HEL-311's genericizing
      // `errMsg` match in `PipelineRunService.submit`) — so the persisted
      // `errorLog` is the SAME pre-existing generic constant every other
      // primary-source-load failure (e.g. a missing-path CSV) already
      // produces, not the engine's own "not configured" text. Asserting its
      // EXACT content — not merely that some message is present — is what
      // proves this ran the ordinary curated-failure path rather than an
      // unhandled `NullPointerException` (which would propagate a
      // "java.lang.NullPointerException" cause into server-side logs, and,
      // absent the `recover`/`transformWith` handling this path exercises,
      // could plausibly surface a null/NPE-shaped string here instead).
      runs.head.errorLog shouldBe Some("Pipeline execution failed")
    }

    // HEL-881 design.md Decision 6/task 1.4/4.6: the ticket names only
    // "scheduled run", but `loadRowsWithStats` is the SAME dispatch a manual
    // `submit` (this test) and `previewStep` (below) both reach — proving the
    // fix (and, before it existed, the defect) is not scheduled-run-only.
    "a URL-backed text run under a MANUAL submit (not a scheduled fire) reaches the same shared seam as csv" in {
      val dsId = seedTextUrlDs("https://pipeline-run-service.test/notes.txt")
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get shouldBe a[ServiceError.UnprocessableEntity]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"
      runs.head.errorLog shouldBe Some("Pipeline execution failed")
    }
  }

  "PipelineRunService.previewStep (HEL-758 rest_api/sql base-source execution)" should {

    "previews a step for a healthy rest_api base source instead of rejecting the source type" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))

      val result = await(service.previewStep(pid, step.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.rows should not be empty
    }

    "previews a step for a healthy sql base source instead of rejecting the source type" in {
      val dsId = seedSqlDs(embeddedPostgres.getPort)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))

      val result = await(service.previewStep(pid, step.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.rows should not be empty
    }

    // HEL-881 design.md Decision 6/task 1.4/4.6: `previewStep` re-enters the
    // SAME `loadRowsWithStats` dispatch as a manual/scheduled run — a
    // URL-backed text source hits the identical unwired-seam failure here,
    // proving the preview path is not exempt from the fix (or, pre-fix, from
    // the defect).
    "previewStep for a URL-backed text base source reaches the same shared seam as a run" in {
      val dsId = seedTextUrlDs("https://pipeline-run-service.test/notes.txt")
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))

      val result = await(service.previewStep(pid, step.id.value, dummyUser))
      result shouldBe a[Left[_, _]]
    }

    // HEL-904 follow-on ruling (2026-08-31): previewStep resolves the target
    // step's index against `listByPipelineInternal`'s ALREADY-CORRECT
    // executionOrder result -- it must NOT re-sort by `.position` (a
    // regression that would re-break trunk order, since every trunk step's
    // `position` is now constantly `0`).
    //
    // Seeds a -> b -> c (a 3-level pure trunk chain, all `position = 0`)
    // plus a's tail `t` (`position = 1`), but INSERTS the rows in the order
    // a, t, c, b -- deliberately NOT trunk order. A naive `.sortBy(_.position)`
    // ties every `position = 0` row (a, b, c) together and Postgres breaks
    // that tie by row/insertion order (a, c, b, since c was inserted before
    // b), landing `c` BEFORE its own parent `b` -- a materially wrong
    // ordering, not merely coincidentally-still-correct. The true
    // `executionOrder` is `[a, t, b, c]` regardless of insertion order.
    // Preview `c` (real index 3) and confirm its actual prefix execution
    // (limit values compose to the deepest cap, 2) proves the CORRECT
    // 4-step prefix ran, not the naive sort's corrupted 2-step ([a, c])
    // prefix that would also (wrongly) succeed but with different rows.
    // HEL-905 (design.md Decision 5, AC5.5): superseded by the tree-aware root-to-target-step
    // path. Previously (pre-P1.2) `previewStep` sliced `executionOrder`'s FLAT vector
    // positionally, which meant a target step downstream of a tailed node had an unrelated
    // tail's steps folded into its "prefix" (the very bug this ticket's AC5.5 names and fixes).
    // This test now asserts the CORRECTED behavior: previewing `c` executes only its own
    // ancestor chain [a, b, c] -- `t` (a's TAIL, not an ancestor of `c`) is correctly excluded.
    "resolves the target step's prefix from its parentStepId ancestor chain, excluding an unrelated tail (AC5.5)" in {
      import PostgresProfile.api._
      val dsId = seedRestDs(RestBigUrl) // RestBigTotalRows rows, well above every limit below
      val pid  = seedPipeline(dsId)
      val aId = UUID.randomUUID().toString
      val bId = UUID.randomUUID().toString
      val cId = UUID.randomUUID().toString
      val tId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
               VALUES ($aId, ${pid.value}, 0, 'limit', '{"count":10}', true, now(), now(), NULL, ${pid.value})""",
        // `t` inserted BEFORE `b`/`c` -- deliberately out of executionOrder,
        // though still satisfying the parent_step_id FK (which requires
        // each row's parent to already exist).
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($tId, ${pid.value}, 1, 'limit', '{"count":1}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($bId, ${pid.value}, 0, 'limit', '{"count":5}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($cId, ${pid.value}, 0, 'limit', '{"count":2}', true, now(), now(), $bId)"""
      )))

      // Sanity: the real executionOrder is [a, t, b, c] -- c at index 3.
      val steps = await(stepRepo.listByPipelineInternal(pid))
      steps.map(_.id.value) shouldBe Vector(aId, tId, bId, cId)

      // `previewStep` now walks `c`'s `parentStepId` chain back to the root -- [a, b, c] -- and
      // evaluates exactly that chain, regardless of `t`'s presence or its own `executionOrder`
      // position. Composing those limits sequentially caps the result to 2 rows (10 -> 5 -> 2).
      // If `t` (a's tail, limit 1) were wrongly folded into the prefix (the pre-P1.2 bug), the
      // result would be capped to 1 row instead -- this assertion (2, not 1) is what
      // discriminates the fix.
      val result = await(service.previewStep(pid, cId, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.rows.size shouldBe 2
    }

    // HEL-957 (ticket, AC1-4; design.md Decisions 1-3; skeptic-design-2.md CR3/CR4): the
    // named AC5.5 test above asserts `rows.size`, which is read through the HEL-905
    // node-keyed lookup (`outcome.nodeOutcomes.get(StepKey(target.id.value))`), so it CANNOT
    // discriminate a mutation that widens which OTHER nodes get evaluated -- the target's own
    // recorded rows are unaffected by that widening. This test instead asserts
    // `stepRowCounts.keySet` (design Decision 1: threaded straight from `outcome.stepCounts`
    // into `RunResultResponse` at line 536, bypassing the node-keyed lookup entirely), which
    // DOES observe the executed node set directly.
    //
    // Fixture (non-degeneracy, design Decision 2 / task 2.3): pipeline's full node set is
    // {stepA, stepB, target, tail}; target's dependency closure is {stepA, stepB, target} -- a
    // PROPER SUBSET. `tail` is `enabled = true` (design Decision 2's disabled-node degeneracy
    // gate, CR3): a disabled off-closure node gets no `stepCounts` entry even when executed,
    // which would make the widening mutation silently non-discriminating.
    //
    // THREE-NODE trunk (evaluation-1.md CR1): with only a two-node closure, M2 (wrong node ->
    // `sortedSteps.head`'s closure, `{stepA}`) and M3-replacement (`closureOf(...).dropRight(1)`,
    // also `{stepA}` when the closure is `[stepA, target]`) are OBSERVATIONALLY IDENTICAL on
    // this fixture -- two distinct source edits producing the same observed key set is exactly
    // the "one axis wearing two labels" trap design.md Decision 3 / gate CR4 warns about.
    // Lengthening the closure to `[stepA, stepB, target]` separates them for real: M2 still
    // yields `{stepA}` (closure of the WRONG node, which has no ancestors), while
    // M3-replacement now yields `{stepA, stepB}` (drops only the closure's LAST element,
    // `target`) -- two different observed failures, confirmed by fresh mutation runs (see
    // mutation-evidence.md).
    "GET preview's stepRowCounts key set observes exactly the target's dependency closure, excluding an off-closure sibling tail (HEL-957 AC1/AC2)" in {
      val dsId = seedRestDs(RestBigUrl)
      val pid  = seedPipeline(dsId)
      val stepA  = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val stepB  = await(insertStep(pid, "limit", LimitConfig(8), dummyUser)) // chains onto stepA's trunk-last
      val target = await(insertStep(pid, "limit", LimitConfig(5), dummyUser)) // chains onto stepB's trunk-last
      await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(1), enabled = true, parentStepId = Some(stepA.id), explicitRootId = None
      )) // stepA's SECOND child -- off target's closure, but ENABLED (CR3)

      val result = await(service.previewStep(pid, target.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      // Expected = the ENABLED members of target's closure {stepA, stepB, target}. If the
      // widening mutation (M1, closureOf -> sortedSteps.toVector) lands, `tail` also executes
      // and its id appears in this key set -- a real, observed key-set mismatch, not a
      // reasoned-about one.
      result.toOption.get.stepRowCounts.keySet shouldBe Set(stepA.id.value, stepB.id.value, target.id.value)
    }

    // HEL-957 (design.md Decision 3, M4 -- a FIXTURE axis, not a distinct code mutation): the
    // linear-trunk fixture above cannot speak to branching/multi-root ambiguity. This fixture
    // puts the off-closure node on a SECOND ROOT entirely -- a sibling lane structurally
    // unrelated to target's ancestor chain, not merely an ancestor's other child.
    "GET preview's stepRowCounts key set excludes a sibling node on an entirely different root (HEL-957 AC3, M4 fixture axis)" in {
      val dsId0 = seedRestDs(RestBigUrl)
      val pid   = seedPipeline(dsId0) // root 0 id == pid.value (this file's seedPipeline convention)
      val dsId1 = seedRestDs(RestBigUrl)
      val root1Id = addSecondRoot(pid, dsId1)

      val stepA = await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(10), enabled = true, parentStepId = None,
        explicitRootId = Some(PipelineRootId(pid.value))
      ))
      val target = await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(5), enabled = true, parentStepId = Some(stepA.id), explicitRootId = None
      ))
      await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(3), enabled = true, parentStepId = None,
        explicitRootId = Some(PipelineRootId(root1Id))
      )) // sibling on root 1 -- off target's closure, but ENABLED (CR3)

      val result = await(service.previewStep(pid, target.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.stepRowCounts.keySet shouldBe Set(stepA.id.value, target.id.value)
    }
  }

}
