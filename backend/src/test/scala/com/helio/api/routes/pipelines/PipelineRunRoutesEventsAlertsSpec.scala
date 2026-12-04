package com.helio.api.routes.pipelines

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.api.routes.pipelines.{PipelineRunRegistry, PipelineRunStreamRoutes}
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.concat
import com.helio.api.{JsonProtocols, RunResultResponse}
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.steps.{FilterCondition, FilterConfig, RenameConfig}
import com.helio.infrastructure.persistence.alerts.AlertRuleRepository
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository}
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
import spray.json.{JsNumber, JsObject, JsString, enrichString}
import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput

/** HEL-1977: run-events SSE, binary refs and alert evaluation (same subjects as the original [[PipelineRunRoutesSpec]]); shared setup in [[PipelineRunRoutesSupport]]. */
class PipelineRunRoutesEventsAlertsSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport
    with PipelineRunRoutesSupport {

  "PipelineRun routes (composed)" should {

    // HEL-299 regression: the SSE guard's grantee branch is the only path that
    // runs `UUID.fromString(caller.id.value)` + the `withUserContext` grant
    // query (the owner path short-circuits on a string compare). It was the
    // prime suspect for the observed 500, so lock it at 200 for a viewer
    // grantee of an existing pipeline.
    "GET /pipelines/:id/run-events returns text/event-stream for a viewer grantee (non-owner)" in {
      import PostgresProfile.api._
      val cache   = new PipelineRunCache()
      val dsId    = seedDs("dataset")
      val pid     = seedPipeline(dsId)
      val granteeId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO users (id, email, display_name, created_at, updated_at)
                 VALUES ($granteeId::uuid, 'hel299-grantee@test', 'Grantee', now(), now())""",
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                 VALUES ('pipeline', ${pid.value}, $granteeId::uuid, 'viewer', now())"""
      )))
      val reg     = new PipelineRunRegistry()(typedSystem)
      val grantee = AuthenticatedUser(UserId(granteeId))
      Get(s"/pipelines/${pid.value}/run-events") ~> makeRoutes(cache, registry = reg, user = grantee) ~> check {
        status shouldBe StatusCodes.OK
        contentType.mediaType.mainType shouldBe "text"
        contentType.mediaType.subType  shouldBe "event-stream"
      }
    }

    // HEL-299: if the access-check future fails with an unexpected internal
    // exception, the route must return a generic 500 that does NOT leak the
    // exception message (previously it returned `ex.getMessage` in the body).
    "GET /pipelines/:id/run-events returns a generic 500 without leaking the exception message on guard failure" in {
      implicit val ec: ExecutionContext = routeEc
      val secret       = "leaky-internal-detail-should-not-surface"
      val failingRepo  = new PipelineRepository(ctx, dataSourceRepo)(routeEc) {
        override def findByIdShared(id: PipelineId, callerOpt: Option[AuthenticatedUser]): Future[Option[Pipeline]] =
          Future.failed(new RuntimeException(secret))
      }
      val reg          = new PipelineRunRegistry()(typedSystem)
      val service      = new PipelineRunService(
        failingRepo, stepRepo, dataSourceRepo, null, new PipelineRunCache(), reg, fileSystem, null,
        outputRepo = outputRepo
      )
      val routes: Route = new PipelineRunStreamRoutes(service, dummyUser).routes
      Get("/pipelines/00000000-0000-0000-0000-0000000000aa/run-events") ~> routes ~> check {
        status shouldBe StatusCodes.InternalServerError
        val body = responseAs[String]
        body should not include secret
        body should include("Internal server error")
      }
    }

    // HEL-1168 task 3.6: confirms ACL scoping is unaffected by the multi-subscriber/cross-instance
    // fan-out rewrite -- a subscriber for one pipeline never receives an event published (via the
    // SAME shared registry the routes use) for a DIFFERENT pipeline it never subscribed to.
    "GET /pipelines/:id/run-events only delivers events for the subscribed pipeline, not another pipeline sharing the registry" in {
      val dsIdX = seedDs("dataset")
      val pidX  = seedPipeline(dsIdX)
      val dsIdY = seedDs("dataset")
      val pidY  = seedPipeline(dsIdY)
      val reg   = new PipelineRunRegistry()(typedSystem)

      val eventsFuture = reg.subscribe(pidX.value).take(1).runWith(Sink.seq)(Materializer(system))

      reg.publish(pidY.value, RunStatusEvent("succeeded"))
      reg.publish(pidX.value, RunStatusEvent("failed", errorLog = Some("only pidX")))

      val events = Await.result(eventsFuture, 10.seconds)
      events.map(_.status) shouldBe Seq("failed")
      events.head.errorLog shouldBe Some("only pidX")
    }

    "POST /pipelines/:id/run publishes queued -> running -> succeeded via SSE" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      val reg   = new PipelineRunRegistry()(typedSystem)

      val eventsFuture = reg
        .subscribe(pid.value)
        .runWith(Sink.seq)(Materializer(system))

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, registry = reg) ~> check {
        status shouldBe StatusCodes.OK
      }

      val events = Await.result(eventsFuture, 10.seconds)
      // HEL-905 (design.md Decision 6): the tree walk also publishes non-terminal
      // "node-progress" events (one per node completed) -- filtered out here since this test
      // is about the run-level lifecycle sequence, not per-node progress (covered separately).
      events.map(_.status).filterNot(_ == "node-progress") shouldBe Seq("queued", "running", "succeeded")
      events.map(_.status) should contain("node-progress")
      events.last.rowCount shouldBe Some(2)
      // HEL-913 R15: the pipeline's own root reports nodeKind = "root" -- the explicit wire
      // discriminator, not a bare id string a consumer would have to already know is a root.
      val rootEvent = events.find(e => e.status == "node-progress" && e.nodeId.contains(pid.value))
      rootEvent shouldBe defined
      rootEvent.get.nodeKind shouldBe Some("root")
    }

    // HEL-905 (evaluation-1.md CR8/task 6.6): a tail's own "node-progress" event, carrying that
    // tail's own nodeId and its own row count -- not merely inferred from trunk behavior -- must
    // arrive over the real SSE wire, and must never disturb the run-level status/rowCount fields
    // (design.md Decision 6's "do not gold-plate" contract).
    "POST /pipelines/:id/run publishes a node-progress event carrying a TAIL's own nodeId and row count over SSE" in {
      val cache = new PipelineRunCache()
      val dsId  = seedDsWithData()
      val pid   = seedPipeline(dsId)
      // A trunk step (position 0) first, so the second sibling below actually lands at
      // position 1 -- a genuine tail, not the trunk's own first child (`insertInternal`
      // auto-assigns position by sibling count: the FIRST child under a parent always gets
      // position 0, so a lone "tail" with no trunk sibling would incorrectly BE the trunk).
      await(stepRepo.insertInternal(pid, "rename", RenameConfig(Map("name" -> "renamedTrunk")), enabled = true, parentStepId = None, explicitRootId = None))
      // The tail rooted off the pipeline root (now position 1): filters down to "alice" alone
      // -- a row count (1) that provably differs from the trunk's own (2), so a naive
      // "any node-progress event" assertion could not accidentally pass.
      val tailStep = await(stepRepo.insertInternal(
        pid, "filter", FilterConfig("AND", Vector(FilterCondition("name", "=", Some("alice")))),
        enabled = true, parentStepId = None
      , explicitRootId = None))
      val reg = new PipelineRunRegistry()(typedSystem)

      val eventsFuture = reg
        .subscribe(pid.value)
        .runWith(Sink.seq)(Materializer(system))

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, registry = reg) ~> check {
        status shouldBe StatusCodes.OK
      }

      val events = Await.result(eventsFuture, 10.seconds)
      val tailEvent = events.find(e => e.status == "node-progress" && e.nodeId.contains(tailStep.id.value))
      tailEvent shouldBe defined
      tailEvent.get.rowCount shouldBe Some(1)
      // HEL-913 R15: a step-kind node reports nodeKind = "step", distinguishing it on the wire
      // from a root-kind node's nodeKind = "root" -- never a bare id a consumer must already
      // know is/isn't a root.
      tailEvent.get.nodeKind shouldBe Some("step")

      // The run-level lifecycle/status/rowCount must be untouched by any node-progress event --
      // the terminal "succeeded" event still reports the TRUNK's row count (2), not the tail's
      // (1). Locate it by status rather than `events.last`: a node-progress event for the tail
      // can legitimately be published after the terminal event on this stream.
      events.map(_.status).filterNot(_ == "node-progress") shouldBe Seq("queued", "running", "succeeded")
      events.find(_.status == "succeeded").get.rowCount shouldBe Some(2)
    }

    // HEL-859 (design.md Decision 3): fan-out surface (a) — the SSE
    // `errorLog` event published on run failure must be the same
    // step-attributed message as the direct HTTP response and the persisted
    // run record.
    "POST /pipelines/:id/run publishes queued -> running -> failed via SSE naming the failing step" in {
      val cache            = new PipelineRunCache()
      val dsId             = seedDsWithData()
      val pid              = seedPipeline(dsId)
      val reg              = new PipelineRunRegistry()(typedSystem)
      val missingSourceId = "00000000-0000-0000-0000-000000000099"
      val joinStep = await(stepRepo.insertRootStep(pid, "join",
        JoinConfig(SecondaryInput.Source(missingSourceId), "name", "inner"), dummyUser))

      val eventsFuture = reg
        .subscribe(pid.value)
        .runWith(Sink.seq)(Materializer(system))

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, registry = reg) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }

      val events = Await.result(eventsFuture, 10.seconds)
      // HEL-905: see the succeeded-path test above for why node-progress is filtered here.
      events.map(_.status).filterNot(_ == "node-progress") shouldBe Seq("queued", "running", "failed")
      // HEL-913 (design.md R11): see the errorLog test above for why this is a substring
      // match, not full equality, now that the lane path is composed in.
      val lastErrorLog = events.last.errorLog.getOrElse(fail("expected an errorLog"))
      lastErrorLog should startWith(s"Pipeline execution failed at step ${joinStep.id.value} (join)")
      lastErrorLog should include("[path: root:")
      lastErrorLog should endWith(s": DataSource not found for join: $missingSourceId")
    }


    "POST /pipelines/:id/run over an ImageSource populates binary_refs" in {
      val cache       = new PipelineRunCache()
      val dsId        = seedDsImage()
      val pid         = seedPipeline(dsId)
      seedOutputForPipeline(pid)
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, binRefRepo = binaryRefRepo) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 1
      }
      val refs = await(binaryRefRepo.findByNode(pid.value, None, explicitRootId = None))
      refs should have size 1
      refs.head.fieldName shouldBe "content"
      refs.head.rowIndex   shouldBe 0

      // Matches what actually landed in node_snapshots.data.content.
      val storedRows = await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None))
      storedRows should have size 1
      val contentJs = storedRows.head.fields("content").asJsObject
      contentJs.fields("storageKey").convertTo[String] shouldBe refs.head.storageKey
      contentJs.fields("mimeType").convertTo[String]   shouldBe refs.head.mimeType
    }

    "POST /pipelines/:id/run (second run over an ImageSource) replaces the prior binary_refs snapshot" in {
      val cache       = new PipelineRunCache()
      val dsId        = seedDsImage()
      val pid         = seedPipeline(dsId)

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, binRefRepo = binaryRefRepo) ~> check {
        status shouldBe StatusCodes.OK
      }
      await(binaryRefRepo.findByNode(pid.value, None, explicitRootId = None)) should have size 1

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, binRefRepo = binaryRefRepo) ~> check {
        status shouldBe StatusCodes.OK
      }
      await(binaryRefRepo.findByNode(pid.value, None, explicitRootId = None)) should have size 1
    }

    "POST /pipelines/:id/run over a DatasetSource (no binary-ref fields) writes no binary_refs rows" in {
      val cache       = new PipelineRunCache()
      val dsId        = seedDsWithData()
      val pid         = seedPipeline(dsId)
      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, binRefRepo = binaryRefRepo) ~> check {
        status shouldBe StatusCodes.OK
      }
      await(binaryRefRepo.findByNode(pid.value, None, explicitRootId = None)) shouldBe empty
    }


    "POST /pipelines/:id/run (non-dry, failure) invokes no alert evaluation and creates no events" in {
      val cache            = new PipelineRunCache()
      val dsId             = seedDsWithData()
      val pid              = seedPipeline(dsId)
      val ruleId           = seedAlertRule(pid, "score", "gt", 0)
      val missingSourceId = "00000000-0000-0000-0000-000000000099"
      await(stepRepo.insertRootStep(pid, "join", JoinConfig(SecondaryInput.Source(missingSourceId), "name", "inner"), dummyUser))
      val alertEvalSvc = new AlertEvaluationService(alertRuleRepo, alertEventRepo)(routeEc)

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, alertEvalSvc = alertEvalSvc) ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }

      await(alertEventRepo.findActiveByRule(ruleId)) shouldBe None
    }

    "POST /pipelines/:id/run (non-dry, success) invokes evaluation and fires a breaching rule" in {
      val cache        = new PipelineRunCache()
      val dsId         = seedDsWithData()
      val pid          = seedPipeline(dsId)
      val ruleId       = seedAlertRule(pid, "score", "gt", 50) // sum(42.0, 37.0) = 79 > 50
      val alertEvalSvc = new AlertEvaluationService(alertRuleRepo, alertEventRepo)(routeEc)

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, alertEvalSvc = alertEvalSvc) ~> check {
        status shouldBe StatusCodes.OK
      }

      val active = await(alertEventRepo.findActiveByRule(ruleId))
      active shouldBe defined
      active.get.state shouldBe AlertEventState.Firing
    }

    // HEL-466 acceptance criterion: "evaluation raising an exception logs and
    // never fails or rolls back the run" — a failing AlertRuleRepository
    // (not a mocked AlertEvaluationService, which is `final`) drives a real
    // `evaluateForDataType` failure, exercising onRunSuccess's `recoverWith`.
    "POST /pipelines/:id/run (non-dry, success) still succeeds and records the run as succeeded when evaluation fails" in {
      import PostgresProfile.api._
      val cache       = new PipelineRunCache()
      val dsId        = seedDsWithData()
      val pid         = seedPipeline(dsId)
      val failingRuleRepo = new AlertRuleRepository(ctx)(routeEc) {
        override def listEnabledByOutputInternal(outputId: OutputId): Future[Vector[AlertRule]] =
          Future.failed(new RuntimeException("boom: evaluation should never fail the run"))
      }
      val alertEvalSvc = new AlertEvaluationService(failingRuleRepo, alertEventRepo)(routeEc)

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, pipelineRunRepo, alertEvalSvc = alertEvalSvc) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[RunResultResponse]
        resp.rowCount shouldBe 2
      }
      val statusOpt = await(db.run(
        sql"SELECT last_run_status FROM pipelines WHERE id = ${pid.value}".as[Option[String]].head
      ))
      statusOpt shouldBe Some("succeeded")
      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.head.status shouldBe "succeeded"
    }

    // HEL-905 (evaluation-1.md CR3): an Output whose node key has NO NodeOutcome (e.g. an
    // orphaned Output left pointing at a step id the tree walk never actually evaluated -- not
    // reachable via any production write path, but exactly the defensive case the old
    // `getOrElse(resultRows)` silently mishandled) must be SKIPPED, never evaluated against a
    // DIFFERENT node's rows. The run must still succeed and no alert event may be created for
    // that rule.
    "POST /pipelines/:id/run (non-dry, success) skips alert evaluation for an Output with no matching NodeOutcome, rather than falling back to another node's rows" in {
      val cache  = new PipelineRunCache()
      val dsId   = seedDsWithData()
      val pid    = seedPipeline(dsId)
      // An orphaned node key -- no such step exists, so the tree walk will never produce a
      // NodeOutcome for it (unreachable via any real production write path today, since
      // `outputs.node_step_id` is `ON DELETE CASCADE`; simulated here via a stubbed repository
      // rather than a raw FK-violating insert). This is exactly the shape the old
      // `.getOrElse(resultRows)` fallback silently mishandled by evaluating against the
      // TRUNK's rows instead.
      // A real Output row (satisfying the `alert_rules.target_output_id` FK), rooted at the
      // pipeline root (node_step_id = NULL) so the insert itself succeeds -- but the stub below
      // reports it to `alertEvaluation` as pointing at a fabricated node key that the tree walk
      // will never produce a NodeOutcome for.
      val realOutput   = await(outputRepo.insertInternal(pid, None, dummyUser.id, "orphan-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val orphanStepId = PipelineStepId(UUID.randomUUID().toString)
      val stubOutputRepo = new OutputRepository(ctx)(routeEc) {
        override def listByPipelineInternal(pipelineId: PipelineId): Future[Vector[Output]] =
          Future.successful(Vector(realOutput.copy(node = NodeRef(pid, Some(orphanStepId)))))
      }
      val rule = AlertRule(
        id             = AlertRuleId(UUID.randomUUID().toString),
        ownerId        = dummyUser.id,
        targetOutputId = realOutput.id,
        metric         = "score",
        condition      = JsObject("comparator" -> JsString("gt"), "threshold" -> JsNumber(0)),
        name           = "HEL-905 CR3 orphan-node rule",
        enabled        = true,
        severity       = Severity.Warning,
        createdAt      = Instant.now(),
        updatedAt      = Instant.now()
      )
      val ruleId       = await(alertRuleRepo.insert(rule, dummyUser)).id
      val alertEvalSvc = new AlertEvaluationService(alertRuleRepo, alertEventRepo)(routeEc)

      Post(s"/pipelines/${pid.value}/run") ~> makeRoutes(cache, alertEvalSvc = alertEvalSvc, outRepo = stubOutputRepo) ~> check {
        status shouldBe StatusCodes.OK
      }

      // The run succeeds (skip, never a crash), and no alert event is created -- proving the
      // rule was never evaluated against the trunk's (or any other node's) rows.
      await(alertEventRepo.findActiveByRule(ruleId)) shouldBe None
    }
  }
}
