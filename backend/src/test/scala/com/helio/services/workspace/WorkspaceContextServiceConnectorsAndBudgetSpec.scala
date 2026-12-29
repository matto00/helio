package com.helio.services.workspace

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.dashboards.DashboardService
import com.helio.services.pipelines.PipelineService
import com.helio.services.workspace.{WorkspaceContextBudget, WorkspaceContextService}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.api.http.{AccessCheckerImpl, ResourceTypeRegistry, ResourceType => AclResourceType}
import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.api.protocols.workspace.WorkspaceContextResponse
import com.helio.api.routes.workspace.WorkspaceRoutes
import com.helio.domain._
import com.helio.domain.model._
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json.{JsBoolean, JsObject, JsString}
import scala.concurrent.{ExecutionContext, Future}

/** HEL-1975: the connectors, teardown-route and budgetBytes tests of [[WorkspaceContextServiceSpec]]; same subjects, shared setup in [[WorkspaceContextServiceSupport]]. */
class WorkspaceContextServiceConnectorsAndBudgetSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll with TempDirectorySupport with WorkspaceContextServiceSupport {

  // ── HEL-828: Connectors surfaced in workspace context ────────────────────

  "assemble (HEL-828 connectors)" should {

    "degrade to an empty connectors list when connectorRepoOpt is not wired" in {
      val resp = await(service.assemble(userEmpty))
      resp.connectors shouldBe empty
    }

    "include exactly id/name/kind/host per Connector, dropping a credential-shaped defaultHeaders value by construction" in {
      implicit val ec: ExecutionContext = routeEc
      // A Connector whose config carries a custom-header auth scheme — defaultHeaders can hold
      // an Authorization-shaped value (design.md Decision 6).
      val configWithAuthHeader = JsObject(
        "authType"       -> JsString("none"),
        "defaultHeaders" -> JsObject("Authorization" -> JsString("Bearer sk-super-secret"))
      ).compactPrint
      val created = await(
        connectorRepo.create(
          ownerId             = userA.id,
          name                = "connectors-conn",
          kind                = "rest_api",
          baseUrl             = "https://api.example.com",
          config              = configWithAuthHeader,
          credentialPlaintext = "",
          credentialName      = "cred"
        )
      )

      val resp = await(serviceWithConnectors.assemble(userA))

      resp.connectors should have length 1
      val entry = resp.connectors.head
      entry.id   shouldBe created.id.value
      entry.name shouldBe "connectors-conn"
      entry.kind shouldBe "rest_api"
      entry.host shouldBe "https://api.example.com"

      // Exact serialized key set — not merely "no key literally named credential"
      // (design.md Decision 6 / spec "A Connector with credential-shaped defaultHeaders is
      // still projected safely").
      val serialized = connectorSummaryFormat.write(entry).asJsObject
      serialized.fields.keySet shouldBe Set("id", "name", "kind", "host", "pending", "needsSignIn")
      serialized.compactPrint should not include "sk-super-secret"
      serialized.compactPrint should not include "defaultHeaders"
      serialized.compactPrint should not include "Authorization"
    }

    "omit another user's Connectors" in {
      implicit val ec: ExecutionContext = routeEc
      await(
        connectorRepo.create(
          ownerId             = userB.id,
          name                = "b-only-conn",
          kind                = "rest_api",
          baseUrl             = "https://b.example.com",
          config              = """{"authType":"none"}""",
          credentialPlaintext = "",
          credentialName      = "cred"
        )
      )

      val resp = await(serviceWithConnectors.assemble(userEmpty))
      resp.connectors shouldBe empty
    }
  }

  // ── Non-blocking suggestion (evaluation-1.md) ───────────────────────────
  // Pins the exact rejection behavior of `.../teardown` now that
  // `WorkspaceRoutes` mounts unconditionally and gates `workspaceTeardownServiceOpt`
  // internally (design.md D2) rather than at the `ApiRoutes` call site. Pekko's
  // default rejection handling (no custom `RejectionHandler` in `ApiRoutes`,
  // confirmed by the evaluator via grep) resolves a bare `reject()` to 404 —
  // this test locks that down so a future refactor can't silently change it.

  "POST /workspace/teardown when workspaceTeardownServiceOpt is None" should {
    "reject with 404 (Pekko's default handling of an unmatched reject()), " +
      "while GET /workspace/context on the same routes instance still succeeds" in {
      implicit val ec: ExecutionContext = routeEc

      // Isolated fixture (see `freshUser`'s own doc): this test only asserts response STATUS
      // codes, never response byte size/content, but `assemble` still walks the caller's full
      // pipeline set to build it -- routing this through `userA` (which accumulates every OTHER
      // test's pipelines over the suite's run order) would make this test's assembled-response
      // cost, and therefore its share of CI's RouteTest timeout, drift upward as unrelated tests
      // are added, with nothing in the test itself explaining why.
      val routes = new WorkspaceRoutes(None, service, freshUser()).routes
      val body = HttpEntity(
        ContentTypes.`application/json`,
        JsObject("tag" -> JsString("t"), "dryRun" -> JsBoolean(false)).compactPrint
      )

      // Route.seal applies Pekko's default RejectionHandler so the raw
      // reject() the fold produces resolves to an actual HTTP response
      // instead of leaving `check` with an unrealized rejection.
      Post("/workspace/teardown", body) ~> Route.seal(routes) ~> check {
        status shouldBe StatusCodes.NotFound
      }

      // The Option split is per-branch, not a whole-router outage: `.../context`
      // on this exact same (teardown-less) routes instance is unaffected.
      Get("/workspace/context") ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }
    }
  }

  // ── HEL-377 5.3 Route-level: budgetBytes query param ─────────────────────

  "GET /workspace/context (HEL-377 budgetBytes query param)" should {
    "trim the response to the structural floor via budgetBytes=0 and report truncation accordingly" in {
      implicit val ec: ExecutionContext = routeEc
      // Isolated fixture (see `freshUser`'s own doc): exactly one pipeline WITH a real sample row
      // and a real column-stats-bearing field -- there must be something concrete for budgetBytes=0
      // to trim, or this assertion would pass vacuously against an empty/near-empty workspace.
      // `userA` would still satisfy that (it has plenty of real data by this point in the suite),
      // but the test's PASS/FAIL and its measured cost would then depend on how many earlier
      // tests happened to run, which is the defect this isolation removes -- this fixture is
      // self-sufficient regardless of run order.
      val fixtureUser = freshUser()
      val source   = createSource(fixtureUser, "budget-source")
      val pipeline = createPipeline(fixtureUser, source.id, "budget-pipeline", "budget-output")
      setDataTypeFields(pipeline.outputId, Vector(DataField("name", "Name", "string", nullable = false)))
      await(nodeSnapshotRepo.overwriteRows(pipeline.id, None, Seq(JsObject("name" -> JsString("x"))), explicitRootId = None))

      val routes = new WorkspaceRoutes(None, service, fixtureUser).routes

      Get("/workspace/context?budgetBytes=0") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[WorkspaceContextResponse]
        body.truncation.applied shouldBe true
        body.truncation.budgetBytes shouldBe 0
        body.truncation.structuralFloorExceedsBudget shouldBe true
        body.dataTypes.foreach(_.sampleRows shouldBe empty)
        body.dataTypes.foreach(_.columnStats.values.foreach(_.exampleValues shouldBe empty))
        body.joinHints shouldBe empty
        // Structural identity of resources is preserved even at the
        // tightest budget — the DataType itself is never dropped.
        body.dataTypes.exists(_.id == pipeline.outputId) shouldBe true

        schemaValidationErrors(body) shouldBe empty
      }
    }

    "reject a negative budgetBytes with 400" in {
      implicit val ec: ExecutionContext = routeEc
      val routes = new WorkspaceRoutes(None, service, userA).routes

      Get("/workspace/context?budgetBytes=-1") ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("budgetBytes")
      }
    }

    "use the configured default budget when budgetBytes is omitted" in {
      implicit val ec: ExecutionContext = routeEc
      // Isolated fixture (see `freshUser`'s own doc): this is the test that actually motivated
      // the isolation. `WorkspaceContextServiceSpec` has only `BeforeAndAfterAll` (no truncation
      // between tests), so routing this through `userA` meant this test was really measuring
      // "assemble over however many pipelines every EARLIER test in this file happened to create"
      // (~27 by this point in the suite) rather than "the default budget applies when budgetBytes
      // is omitted" -- a test whose result depends on run order is wrong even when it passes, and
      // it drifts closer to CI's RouteTest timeout every time anyone adds a case to this file. A
      // fresh, single-source user makes the assertion mean what it says regardless of run order.
      val fixtureUser = freshUser()
      createSource(fixtureUser, "budget-default-source")

      val routes = new WorkspaceRoutes(None, service, fixtureUser).routes

      Get("/workspace/context") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[WorkspaceContextResponse]
        body.truncation.budgetBytes shouldBe WorkspaceContextBudget.DefaultBudgetBytes
        // This fixture is far smaller than the (200000-byte) default budget.
        body.truncation.applied shouldBe false

        schemaValidationErrors(body) shouldBe empty
      }
    }

    // HEL-914 (production N+1 fix regression guard): pins "2 root-lookup queries for the WHOLE
    // request, not 2 per pipeline" -- a plain "the lane tree is correct" assertion would still
    // pass if the batching were reverted to a per-pipeline `Future.traverse` loop (both shapes
    // produce an identical `laneTree` value; only the CALL COUNT differs). `Mockito.spy` wraps
    // the REAL `pipelineRepo`/`pipelineStepRepo` instances (same embedded-Postgres-backed fixture
    // every other test in this file uses) so this exercises real queries, not a mocked-out
    // computation -- only the invocation COUNT is intercepted.
    "batch the lane-tree root AND steps lookups once per request, not once per pipeline" in {
      implicit val ec: ExecutionContext = routeEc
      // Dedicated, freshly-inserted user (this file's fixture is a shared BeforeAndAfterAll
      // instance -- `userA` accumulates every OTHER test's pipelines too, which would make the
      // call-count assertion below meaningless: `assemble` would batch over however many
      // pipelines happen to exist at THIS point in the suite's run order, not the 3 this test
      // controls).
      val batchUser = freshUser()

      val source = createSource(batchUser, "batch-source")
      val pipelineA = createPipeline(batchUser, source.id, "batch-pipeline-a", "batch-output-a")
      val pipelineB = createPipeline(batchUser, source.id, "batch-pipeline-b", "batch-output-b")
      val pipelineC = createPipeline(batchUser, source.id, "batch-pipeline-c", "batch-output-c")

      val spiedPipelineRepo     = org.mockito.Mockito.spy(pipelineRepo)
      val spiedPipelineStepRepo = org.mockito.Mockito.spy(pipelineStepRepo)
      val spiedPipelineService  =
        new PipelineService(spiedPipelineRepo, spiedPipelineStepRepo, dataSourceRepo, outputRepo = outputRepo)
      val spiedService = new WorkspaceContextService(
        new DashboardService(dashboardRepo, new AccessCheckerImpl(
          new ResourcePermissionRepository(new DbContext(db, db)),
          new ResourceTypeRegistry(AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))))
        ),
        outputRepo = outputRepo),
        dataSourceService,
        outputRepo,
        spiedPipelineService,
        pipelineStepRepoOpt = Some(spiedPipelineStepRepo)
      )

      val result = await(spiedService.assemble(batchUser))
      val pipelineIds = Set(pipelineA.id, pipelineB.id, pipelineC.id)
      result.pipelines.map(_.id).toSet shouldBe pipelineIds

      // Batched entry points: exactly ONE call each for the whole request, covering all 3
      // pipelines -- a revert to the per-pipeline `Future.traverse` loop this fix (across two
      // commits) replaced would instead call these 0 times (the single-id
      // `listRootDataSourceIdsInternal`/`rootIdsOf`/`listByPipelineInternal` methods would be
      // called 3 times each instead), failing this assertion either way. All THREE batched
      // queries this lane-tree path depends on are pinned here -- a future revert of any ONE of
      // them goes red.
      org.mockito.Mockito.verify(spiedPipelineRepo, org.mockito.Mockito.times(1))
        .listRootDataSourceIdsInternalBatch(org.mockito.ArgumentMatchers.any())
      org.mockito.Mockito.verify(spiedPipelineStepRepo, org.mockito.Mockito.times(1))
        .rootIdsOfBatch(org.mockito.ArgumentMatchers.any())
      org.mockito.Mockito.verify(spiedPipelineStepRepo, org.mockito.Mockito.times(1))
        .listByPipelineInternalBatch(org.mockito.ArgumentMatchers.any())
    }
  }
}
