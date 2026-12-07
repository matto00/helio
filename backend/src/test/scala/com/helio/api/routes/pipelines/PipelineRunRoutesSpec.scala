package com.helio.api.routes.pipelines

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.api.routes.pipelines.PipelineRunStatusRoutes
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.concat
import com.helio.api.{JsonProtocols, LatestRunResponse, PipelineRunRecord, RunResultResponse, RunStatusResponse}
import com.helio.domain._
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.alerts.AlertEvaluationService
import com.helio.services.pipelines.PipelineRunService
import com.helio.services.sources.ContentSourceSupport
import com.helio.spark.{PipelineRunCache, RunStatus}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json.{JsString, enrichString}
import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput

/** Route-layer integration tests for the four CS2c-3a run route files
 *  (Submit / Status / History / Stream). The pre-CS2c-3a single
 *  `PipelineRunRoutes` is split; this spec exercises the composed surface end
 *  to end so the wire contract is preserved. */
class PipelineRunRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with PipelineRunRoutesSupport {

  "PipelineRun routes (composed)" should {

    "POST /pipelines/:id/run returns 200 with inline rows for a static pipeline" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDs("dataset")
      val pid   = seedPipeline(dsId)
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 0
      }
    }

    "POST /pipelines/:id/run returns 404 for unknown pipeline" in {
      val cache = new PipelineRunCache()
      Post("/pipelines/nonexistent/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-758: split from "POST /pipelines/:id/run returns 422 for rest_api
    // source type" — rest_api now executes for real (design.md D1/D3).
    "POST /pipelines/:id/run returns 200 with populated rows for a healthy rest_api source" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithConfig("rest_api", s"""{"connectorId":"$RestSuccessUrl"}""")
      val pid   = seedPipeline(dsId)
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 1
        resp.rows.head.fields("name") shouldBe JsString("alice")
      }
    }

    "POST /pipelines/:id/run returns 422 when the rest_api source is unreachable" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithConfig("rest_api", s"""{"connectorId":"$RestFailureUrl"}""")
      val pid   = seedPipeline(dsId)
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }
    }

    // HEL-758: split from "POST /pipelines/:id/run returns 422 for sql
    // source type" — sql now executes for real (design.md D1/D3).
    "POST /pipelines/:id/run returns 200 with populated rows for a healthy sql source" in {
      val cache = new PipelineRunCache()
      val liveConfig =
        s"""{"dialect":"postgresql","host":"localhost","port":${embeddedPostgres.getPort},
           |"database":"postgres","user":"postgres","password":"postgres","query":"SELECT 1 AS one","tlsMode":"insecure"}""".stripMargin
      val dsId = seedDsWithConfig("sql", liveConfig)
      val pid  = seedPipeline(dsId)
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 1
      }
    }

    "POST /pipelines/:id/run returns 422 when the sql connection fails" in {
      val cache = new PipelineRunCache()
      // localhost:1 fails fast and deterministically — mirrors
      // PipelineApplyProposalRollbackSpec's existing "fails fast" pattern.
      val unreachableConfig =
        """{"dialect":"postgresql","host":"localhost","port":1,"database":"d","user":"u",
          |"password":"p","query":"SELECT 1"}""".stripMargin
      val dsId = seedDsWithConfig("sql", unreachableConfig)
      val pid  = seedPipeline(dsId)
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }
    }

    "GET /pipelines/:id/runs/:runId returns 200 with queued status" in {
      val cache = new PipelineRunCache()
      val pid   = seedPipeline(seedDs("dataset"))
      val runId = "test-run-123"
      cache.put(runId, pid.value, RunStatus.Queued)
      Get(s"/pipelines/${pid.value}/runs/$runId") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunStatusResponse]
        resp.runId  shouldBe runId
        resp.status shouldBe RunStatus.Queued
        resp.rows   shouldBe None
        resp.error  shouldBe None
      }
    }

    "GET /pipelines/:id/runs/:runId returns 200 with rows when succeeded" in {
      val cache = new PipelineRunCache()
      val pid   = seedPipeline(seedDs("dataset"))
      val runId = "test-run-456"
      cache.put(runId, pid.value, RunStatus.Queued)
      cache.update(runId, RunStatus.Succeeded, rows = Some(Seq(Map("x" -> 1.asInstanceOf[Any]))))
      Get(s"/pipelines/${pid.value}/runs/$runId") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunStatusResponse]
        resp.status shouldBe RunStatus.Succeeded
        resp.rows   shouldBe defined
      }
    }

    "GET /pipelines/:id/runs/:runId returns 404 for unknown runId" in {
      val cache = new PipelineRunCache()
      val pid = seedPipeline(seedDs("dataset"))
      Get(s"/pipelines/${pid.value}/runs/nonexistent") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "GET /pipelines/:id/run-history returns 200 with empty list when no runs" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDs("dataset")
      val pid   = seedPipeline(dsId)
      Get(s"/pipelines/${pid.value}/run-history") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.OK
        val records = responseAs[Vector[PipelineRunRecord]]
        records shouldBe empty
      }
    }

    "GET /pipelines/:id/run-history returns 200 with run records" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDs("dataset")
      val pid   = seedPipeline(dsId)
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), dummyUser))
      await(pipelineRunRepo.updateRunTerminal(runId, "succeeded", Instant.now(), rowCount = Some(5), errorLog = None, dummyUser, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))

      Get(s"/pipelines/${pid.value}/run-history") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.OK
        val records = responseAs[Vector[PipelineRunRecord]]
        records should have size 1
        records.head.id            shouldBe runId.value
        records.head.status        shouldBe "succeeded"
        records.head.rowCount      shouldBe Some(5)
        records.head.triggerSource shouldBe "manual"
      }
    }

    "GET /pipelines/:id/run-history returns 404 for unknown pipeline" in {
      val cache = new PipelineRunCache()
      Get("/pipelines/nonexistent/run-history") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-1174 (design.md Decision 2, tasks.md 2.3): the reconciliation read a (re)connecting SSE
    // subscriber uses instead of the ephemeral push channel alone.
    "GET /pipelines/:id/runs/latest returns 404 for a never-run pipeline" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDs("dataset")
      val pid   = seedPipeline(dsId)
      Get(s"/pipelines/${pid.value}/runs/latest") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "GET /pipelines/:id/runs/latest returns 404 for unknown pipeline" in {
      val cache = new PipelineRunCache()
      Get("/pipelines/nonexistent/runs/latest") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "GET /pipelines/:id/runs/latest returns 200 with the most recent run's summary" in {
      val cache  = new PipelineRunCache()
      val dsId   = seedDs("dataset")
      val pid    = seedPipeline(dsId)
      val runId1 = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId1, pid, Instant.now(), dummyUser))
      await(pipelineRunRepo.updateRunTerminal(runId1, "succeeded", Instant.now(), rowCount = Some(1), errorLog = None, dummyUser, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))
      // A second, LATER run -- the response must reflect this one, not the first.
      val runId2 = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId2, pid, Instant.now().plusSeconds(5), dummyUser))
      await(pipelineRunRepo.updateRunTerminal(runId2, "succeeded", Instant.now(), rowCount = Some(3), errorLog = None, dummyUser, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))

      Get(s"/pipelines/${pid.value}/runs/latest") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[LatestRunResponse]
        resp.id       shouldBe runId2.value
        resp.status   shouldBe "succeeded"
        resp.rowCount shouldBe Some(3)
      }
    }

    // HEL-299-style ACL parity with run-events/run-history: a viewer grantee (non-owner) can read
    // the latest-run summary; a caller with no grant at all gets 404 (existence not leaked).
    "GET /pipelines/:id/runs/latest returns 200 for a viewer grantee (non-owner)" in {
      import PostgresProfile.api._
      val cache     = new PipelineRunCache()
      val dsId      = seedDs("dataset")
      val pid       = seedPipeline(dsId)
      val runId     = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), dummyUser))
      await(pipelineRunRepo.updateRunTerminal(runId, "succeeded", Instant.now(), rowCount = Some(1), errorLog = None, dummyUser, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))
      val granteeId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO users (id, email, display_name, created_at, updated_at)
                 VALUES ($granteeId::uuid, 'hel1174-grantee@test', 'Grantee', now(), now())""",
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                 VALUES ('pipeline', ${pid.value}, $granteeId::uuid, 'viewer', now())"""
      )))
      val grantee = AuthenticatedUser(UserId(granteeId))
      Get(s"/pipelines/${pid.value}/runs/latest") ~> makeRoutes(cache, pipelineRunRepo, user = grantee) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[LatestRunResponse]
        resp.id shouldBe runId.value
      }
    }

    "GET /pipelines/:id/runs/latest returns 404 for a caller with no grant on the pipeline (existence not leaked)" in {
      import PostgresProfile.api._
      val cache     = new PipelineRunCache()
      val dsId      = seedDs("dataset")
      val pid       = seedPipeline(dsId)
      val runId     = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), dummyUser))
      await(pipelineRunRepo.updateRunTerminal(runId, "succeeded", Instant.now(), rowCount = Some(1), errorLog = None, dummyUser, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))
      val strangerId = UUID.randomUUID().toString
      await(db.run(
        sqlu"""INSERT INTO users (id, email, display_name, created_at, updated_at)
                 VALUES ($strangerId::uuid, 'hel1174-stranger@test', 'Stranger', now(), now())"""
      ))
      val stranger = AuthenticatedUser(UserId(strangerId))
      Get(s"/pipelines/${pid.value}/runs/latest") ~> makeRoutes(cache, pipelineRunRepo, user = stranger) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-1174 (design-gate round 1, change request 2): the mount-order regression itself, at the
    // HTTP-request level -- proves the literal "latest" segment is NOT swallowed by
    // PipelineRunStatusRoutes' `path("runs" / Segment)` wildcard mounted immediately after it in
    // `makeRoutes`'s own `concat(...)` above. If mount order regressed, this would come back 404
    // with body "Run not found" (the status route's message) instead of 200.
    "GET /pipelines/:id/runs/latest is not shadowed by the runs/:runId wildcard route" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDs("dataset")
      val pid   = seedPipeline(dsId)
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRun(runId, pid, Instant.now(), dummyUser))
      await(pipelineRunRepo.updateRunTerminal(runId, "succeeded", Instant.now(), rowCount = Some(1), errorLog = None, dummyUser, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))

      Get(s"/pipelines/${pid.value}/runs/latest") ~> makeRoutes(cache, pipelineRunRepo) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[LatestRunResponse].id shouldBe runId.value
      }
    }

    "POST /pipelines/:id/run?dry=true returns rows without updating last_run_status" in {
      import PostgresProfile.api._
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      Post(s"/pipelines/${pid.value}/run?dry=true") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 2
      }
      val statusOpt = await(db.run(
        sql"SELECT last_run_status FROM pipelines WHERE id = ${pid.value}".as[Option[String]].head
      ))
      statusOpt shouldBe None
    }

    "POST /pipelines/:id/run updates last_run_status to succeeded and writes node_snapshots rows" in {
      import PostgresProfile.api._
      val cache  = new PipelineRunCache()
      val dsId   = seedDsWithData()
      val pid    = seedPipeline(dsId)
      seedOutputForPipeline(pid)
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 2
      }
      val statusOpt = await(db.run(
        sql"SELECT last_run_status FROM pipelines WHERE id = ${pid.value}".as[Option[String]].head
      ))
      statusOpt shouldBe Some("succeeded")
      val rows = await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None))
      rows.flatMap(_.fields.keySet) should contain allOf ("name", "score")
    }


    "GET /pipelines/:id/steps/:stepId/preview returns first 10 rows for a valid step" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      val step  = await(stepRepo.insertRootStep(pid, "select", SelectConfig(Vector("name", "score")), dummyUser))
      Get(s"/pipelines/${pid.value}/steps/${step.id.value}/preview") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rows.size should be <= 10
        resp.rowCount shouldBe resp.rows.size
      }
    }

    "GET /pipelines/:id/steps/:stepId/preview returns 404 for unknown pipeline" in {
      val cache = new PipelineRunCache()
      Get("/pipelines/nonexistent/steps/any-step-id/preview") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "GET /pipelines/:id/steps/:stepId/preview returns 404 for unknown step" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDs("dataset")
      val pid   = seedPipeline(dsId)
      Get(s"/pipelines/${pid.value}/steps/nonexistent-step-id/preview") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-758: reseeded from a 422-rejection test to a success test —
    // rest_api now supports preview, not just full runs (design.md D1/D3).
    "GET /pipelines/:id/steps/:stepId/preview returns 200 with preview rows for a healthy rest_api source" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithConfig("rest_api", s"""{"connectorId":"$RestSuccessUrl"}""")
      val pid   = seedPipeline(dsId)
      val step  = await(stepRepo.insertRootStep(pid, "select", SelectConfig(Vector("name")), dummyUser))
      Get(s"/pipelines/${pid.value}/steps/${step.id.value}/preview") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rows should not be empty
        resp.rows.head.fields.keySet shouldBe Set("name")
      }
    }

    "GET /pipelines/:id/steps/:stepId/preview only applies steps up to and including the target step" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      val selectStep = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector("name", "score")), enabled = true, explicitRootId = None))
      await(stepRepo.insertInternal(pid, "limit", LimitConfig(1), enabled = true, parentStepId = Some(selectStep.id), explicitRootId = None))
      Get(s"/pipelines/${pid.value}/steps/${selectStep.id.value}/preview") ~> makeRoutes(cache) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 2
      }
    }
  }
}
