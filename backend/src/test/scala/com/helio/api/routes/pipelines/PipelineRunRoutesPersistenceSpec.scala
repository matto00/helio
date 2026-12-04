package com.helio.api.routes.pipelines

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.api.routes.pipelines.{PipelineRunRegistry, PipelineRunSubmitRoutes}
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.concat
import com.helio.api.{ErrorResponse, JsonProtocols, PipelineRunRecord, RunResultResponse}
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.steps.{FilterCondition, FilterConfig}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.alerts.AlertEvaluationService
import com.helio.services.pipelines.PipelineRunService
import com.helio.services.sources.ContentSourceSupport
import com.helio.spark.PipelineRunCache
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json.enrichString
import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput

/** HEL-1977: step row counts, run records, node_snapshots writes and failure paths (same subjects as the original [[PipelineRunRoutesSpec]]); shared setup in [[PipelineRunRoutesSupport]]. */
class PipelineRunRoutesPersistenceSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with PipelineRunRoutesSupport {

  "PipelineRun routes (composed)" should {

    // HEL-922: `stepRowCounts` is computed at the engine layer and threaded through
    // `PipelineRunService`/`RunResultResponse`, but no test previously asserted the value at the
    // route-response (parsed-JSON) level -- only `PipelineRunServiceLaneAwarePreviewSpec`'s Scala-level asserts
    // and the HEL-330 engine-adapter unit test covered it, neither of which crosses the
    // serialization boundary. `stepRowCounts: Map[String, Long] = Map.empty` is a non-`Option`
    // field in a macro-derived `jsonFormat11`, so spray-json's map writer always emits it as a
    // JSON object (never omits it the way `Option = None` would) -- this test proves that by
    // parsing the real response body, not by reading `RunResultResponse` off a service call.
    // The second step is chained onto the first via `insertInternal(..., parentStepId = ...)`
    // (position 0 under its parent) so this is a genuine TRUNK, not two independent root
    // branches -- `stepRepo.insertRootStep` (used elsewhere in this file, HEL-949) is
    // deliberately root-only and cannot set `parentStepId`, so each call is a separate
    // root-level branch reading straight from source, not a pipe from one step's output
    // into the next; that shape would NOT exercise the trunk walk this ticket's
    // `previewAtNode`/`pathToRoot` code path is actually about.
    // Two steps with DIFFERENT row counts (filter score > 40: 2 rows -> 1; limit(5): 1 -> 1,
    // a no-op on that 1 row) prove the map is keyed per-step and not just a single collapsed
    // total -- a mutation dropping the filter's entry, swapping the two counts, or zeroing the
    // map fails this.
    "GET /pipelines/:id/steps/:stepId/preview returns per-step row counts keyed by step id" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      val selectStep = await(stepRepo.insertInternal(
        pid, "select", SelectConfig(Vector("name", "score")), enabled = true
      , explicitRootId = None))
      val filterStep = await(stepRepo.insertInternal(
        pid, "filter", FilterConfig("and", Vector(FilterCondition("score", ">", Some("40")))), enabled = true,
        parentStepId = Some(selectStep.id)
      , explicitRootId = None))
      Get(s"/pipelines/${pid.value}/steps/${filterStep.id.value}/preview") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 1
        resp.stepRowCounts shouldBe Map(selectStep.id.value -> 2L, filterStep.id.value -> 1L)
      }
    }

    // HEL-922: same assertion at the `POST /run` (non-dry) route, the OTHER wire-response call
    // site that constructs `RunResultResponse` from `outcome.stepCounts` (PipelineRunExecutor.scala,
    // the run-path construction site, not the preview-path one exercised above) -- covering both
    // call sites closes the gap the ticket's mutation-testing finding identified (94/94 green with
    // a wrong `stepCounts` because NEITHER route-level suite asserted the value). Same chained
    // trunk shape as the preview test above (`insertInternal(..., parentStepId = ...)`).
    "POST /pipelines/:id/run returns per-step row counts keyed by step id in the wire response" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      val selectStep = await(stepRepo.insertInternal(
        pid, "select", SelectConfig(Vector("name", "score")), enabled = true
      , explicitRootId = None))
      val filterStep = await(stepRepo.insertInternal(
        pid, "filter", FilterConfig("and", Vector(FilterCondition("score", ">", Some("40")))), enabled = true,
        parentStepId = Some(selectStep.id)
      , explicitRootId = None))
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 1
        resp.stepRowCounts shouldBe Map(selectStep.id.value -> 2L, filterStep.id.value -> 1L)
      }
    }

    // HEL-412 (design.md Decision 3): the preview prefix skips disabled steps.
    "GET /pipelines/:id/steps/:stepId/preview excludes a disabled step from the executed prefix" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      val limitStep = await(stepRepo.insertInternal(pid, "limit", LimitConfig(1), enabled = false, explicitRootId = None))
      val selectStep = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector("name", "score")), enabled = true, parentStepId = Some(limitStep.id), explicitRootId = None))
      Get(s"/pipelines/${pid.value}/steps/${selectStep.id.value}/preview") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        // The disabled limit(1) never ran, so both source rows survive.
        resp.rowCount shouldBe 2
      }
    }

    // HEL-412 (design.md Decision 3): previewing a disabled step itself is rejected.
    "GET /pipelines/:id/steps/:stepId/preview returns 422 when the target step is disabled" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      val step  = await(stepRepo.insertRootStep(pid, "select", SelectConfig(Vector("name", "score")), dummyUser, enabled = false))
      Get(s"/pipelines/${pid.value}/steps/${step.id.value}/preview") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val resp = responseAs[ErrorResponse]
        resp.message should include("disabled")
      }
    }

    "POST /pipelines/:id/run (non-dry, success) inserts a pipeline_runs row with status succeeded" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 2
      }
      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.pipelineId    shouldBe pid.value
      runs.head.status        shouldBe "succeeded"
      runs.head.rowCount      shouldBe Some(2)
      runs.head.errorLog      shouldBe None
      // HEL-417: PipelineRunService.submit's default triggerSource ("manual")
      // applies end to end for the manual API path — no explicit argument
      // is passed by PipelineRunSubmitRoutes.
      runs.head.triggerSource shouldBe "manual"
    }

    // HEL-1579 (design.md D9): a succeeded run writes the engine's per-step counts to BOTH tables; a failed run and a
    // dry run leave them NULL; the pipeline summary exposes the latest run's counts (absent when not recorded).
    "POST /pipelines/:id/run (non-dry, success) persists per-step row counts on the run row and the pipeline" in {
      import PostgresProfile.api._
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      val selectStep = await(stepRepo.insertInternal(
        pid, "select", SelectConfig(Vector("name", "score")), enabled = true, explicitRootId = None))
      val filterStep = await(stepRepo.insertInternal(
        pid, "filter", FilterConfig("and", Vector(FilterCondition("score", ">", Some("40")))), enabled = true,
        parentStepId = Some(selectStep.id), explicitRootId = None))
      await(pipelineRepo.findSummaryById(pid, dummyUser)).get.lastRunStepRowCounts shouldBe None
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.OK
      }
      val expected = Map(selectStep.id.value -> 2L, filterStep.id.value -> 1L)
      val runCounts = await(db.run(sql"SELECT step_row_counts::text FROM pipeline_runs WHERE pipeline_id = ${pid.value}".as[Option[String]].head))
      runCounts.map(_.parseJson.convertTo[Map[String, Long]]) shouldBe Some(expected)
      val pipelineCounts = await(db.run(sql"SELECT last_run_step_row_counts::text FROM pipelines WHERE id = ${pid.value}".as[Option[String]].head))
      pipelineCounts.map(_.parseJson.convertTo[Map[String, Long]]) shouldBe Some(expected)
      await(pipelineRepo.findSummaryById(pid, dummyUser)).get.lastRunStepRowCounts.map(_.parseJson.convertTo[Map[String, Long]]) shouldBe Some(expected)
    }

    "POST /pipelines/:id/run failure and ?dry=true leave per-step row counts NULL on both tables" in {
      import PostgresProfile.api._
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      Post(s"/pipelines/${pid.value}/run?dry=true") ~> makeRoutes(cache, pipelineRunRepo) ~> check { status shouldBe StatusCodes.OK }
      await(db.run(sql"SELECT step_row_counts::text FROM pipeline_runs WHERE pipeline_id = ${pid.value}".as[Option[String]].head)) shouldBe None
      await(db.run(sql"SELECT last_run_step_row_counts::text FROM pipelines WHERE id = ${pid.value}".as[Option[String]].head)) shouldBe None

      val missingSourceId = "00000000-0000-0000-0000-000000000099"
      await(stepRepo.insertRootStep(pid, "join", JoinConfig(SecondaryInput.Source(missingSourceId), "name", "inner"), dummyUser))
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, pipelineRunRepo) ~> check { status shouldBe StatusCodes.UnprocessableEntity }
      await(db.run(sql"SELECT count(*) FROM pipeline_runs WHERE pipeline_id = ${pid.value} AND status = 'failed' AND step_row_counts IS NULL".as[Int].head)) shouldBe 1
      await(db.run(sql"SELECT last_run_step_row_counts::text FROM pipelines WHERE id = ${pid.value}".as[Option[String]].head)) shouldBe None
    }

    // HEL-859 (design.md Decision 3): fan-out surface (c) — the persisted
    // `PipelineRunRecord.errorLog` (returned by `GET /pipelines/:id/run-history`)
    // must be the same step-attributed message as the direct run-failure
    // response: the "DataSource not found for join" text IS an
    // `IllegalArgumentException` message, so per the allowlist it IS
    // forwarded — along with the failing step's id and kind, which the
    // generic HEL-311 prefix alone could never identify.
    "POST /pipelines/:id/run (non-dry, failure via bad join step) inserts a pipeline_runs row with a step-attributed errorLog" in {
      val cache            = new PipelineRunCache()
      val dsId             = seedDsWithData()
      val pid              = seedPipeline(dsId)
      val missingSourceId = "00000000-0000-0000-0000-000000000099"
      val joinStep = await(stepRepo.insertRootStep(pid, "join",
        JoinConfig(SecondaryInput.Source(missingSourceId), "name", "inner"), dummyUser))
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }
      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.pipelineId shouldBe pid.value
      runs.head.status     shouldBe "failed"
      // HEL-913 (design.md R11): the message now also carries the lane path (`[path: root:<id>
      // > ...]`) between the step-attribution parenthetical and the colon-prefixed reason --
      // asserted as a substring match on the parts that predate this ticket, rather than a
      // full-string equality that would need to know the pipeline's (randomly generated) root
      // id here too.
      val errorLog = runs.head.errorLog.getOrElse(fail("expected an errorLog"))
      errorLog should startWith(s"Pipeline execution failed at step ${joinStep.id.value} (join)")
      errorLog should include(s"[path: root:")
      errorLog should include(s"${joinStep.id.value}]")
      errorLog should endWith(s": DataSource not found for join: $missingSourceId")
    }

    // HEL-859 (tasks.md 5.1, AC1/AC3): the ticket's own repro. A run that
    // fails inside a step returns a 422 whose message names the failing
    // step's id, the string "stringops", the rejected value "regexExtract",
    // and the supported name "extractRegex" — everything the field-test
    // reporter needed to fix their own call without bisecting the pipeline.
    "POST /pipelines/:id/run failure via unsupported stringops operation names the step id, kind, and reason" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      val badStep = await(stepRepo.insertRootStep(pid, "stringops",
        StringOpsConfig("regexExtract", "name", "extracted", None, None, None, None), dummyUser))
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val resp = responseAs[ErrorResponse]
        resp.message should include(badStep.id.value)
        resp.message should include("stringops")
        resp.message should include("regexExtract")
        resp.message should include("extractRegex")
      }
    }

    "POST /pipelines/:id/run?dry=true inserts a dry_run row in the repository" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      Post(s"/pipelines/${pid.value}/run?dry=true") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 2
      }
      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.pipelineId    shouldBe pid.value
      runs.head.status        shouldBe "dry_run"
      runs.head.completedAt   shouldBe defined
      runs.head.rowCount      shouldBe Some(2)
      runs.head.triggerSource shouldBe "manual"
    }

    "POST /pipelines/:id/run (non-dry) stores rows in node_snapshots after success" in {
      val cache              = new PipelineRunCache()
      val dsId               = seedDsWithData()
      val pid                = seedPipeline(dsId)
      seedOutputForPipeline(pid)
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 2
      }
      val storedRows = await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None))
      storedRows should have size 2
      storedRows.head.fields.keys should contain allOf ("name", "score")
    }

    "POST /pipelines/:id/run?dry=true does NOT write to node_snapshots" in {
      val cache              = new PipelineRunCache()
      val dsId               = seedDsWithData()
      val pid                = seedPipeline(dsId)
      await(nodeSnapshotRepo.overwriteRows(pid.value, None, Seq.empty, explicitRootId = None))

      Post(s"/pipelines/${pid.value}/run?dry=true") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 2
      }
      val storedRows = await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None))
      storedRows shouldBe empty
    }

    "POST /pipelines/:id/run (non-dry, second run) overwrites previous snapshot" in {
      val cache              = new PipelineRunCache()
      val dsId               = seedDsWithData()
      val pid                = seedPipeline(dsId)
      seedOutputForPipeline(pid)

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
      }
      await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None)) should have size 2

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
      }
      await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None)) should have size 2
    }

    // HEL-904 task 4.5: "POST /pipelines/:id/run infers integer type for whole-number column and
    // float for fractional" removed outright -- it exercised the retired
    // `upsertFieldsFromRows`/`DataType.fields` schema-union write; `node_snapshots` stores rows
    // only, never a derived per-column schema.

    // HEL-859 (design.md Decision 3): the response body now names the
    // failing step's id, kind, and reason — "DataSource not found for join"
    // is an `IllegalArgumentException` message, so the allowlist forwards it
    // verbatim, prefixed with the static "Pipeline execution failed" text
    // (still preserved) and the step attribution.
    "POST /pipelines/:id/run failure sets last_run_status to failed and returns 422 naming the failing step" in {
      import PostgresProfile.api._
      val cache          = new PipelineRunCache()
      val dsId           = seedDsWithData()
      val pid            = seedPipeline(dsId)
      val missingSourceId = "00000000-0000-0000-0000-000000000099"
      val joinStep = await(stepRepo.insertRootStep(pid, "join",
        JoinConfig(SecondaryInput.Source(missingSourceId), "name", "inner"), dummyUser))
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val resp = responseAs[ErrorResponse]
        // HEL-913 (design.md R11): see the sibling errorLog test above for why this is a
        // substring match, not full equality, now that the lane path is composed in.
        resp.message should startWith(s"Pipeline execution failed at step ${joinStep.id.value} (join)")
        resp.message should include("[path: root:")
        resp.message should endWith(s": DataSource not found for join: $missingSourceId")
      }
      val statusOpt = await(db.run(
        sql"SELECT last_run_status FROM pipelines WHERE id = ${pid.value}".as[Option[String]].head
      ))
      statusOpt shouldBe Some("failed")
    }


    "GET /pipelines/:id/run-events returns text/event-stream for existing pipeline" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDs("dataset")
      val pid   = seedPipeline(dsId)
      val reg   = new PipelineRunRegistry()(typedSystem)
      Get(s"/pipelines/${pid.value}/run-events") ~> makeRoutes(cache, registry = reg) ~> check {
        status shouldBe StatusCodes.OK
        contentType.mediaType.mainType shouldBe "text"
        contentType.mediaType.subType  shouldBe "event-stream"
      }
    }

    "GET /pipelines/:id/run-events returns 404 for unknown pipeline" in {
      val cache = new PipelineRunCache()
      val reg   = new PipelineRunRegistry()(typedSystem)
      Get("/pipelines/nonexistent-sse/run-events") ~> makeRoutes(cache, registry = reg) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }
}
