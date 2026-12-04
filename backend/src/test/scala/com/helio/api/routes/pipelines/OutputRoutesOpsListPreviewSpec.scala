package com.helio.api.routes.pipelines

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.api.JsonProtocols
import com.helio.api.ErrorResponse
import com.helio.api.protocols.pipelines.{CreateOutputRequest, OutputResponse, OutputsResponse, PipelinePreviewResponse}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.domain.steps.RenameConfig
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.auth.AccessChecker
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.PanelService
import com.helio.services.pipelines.OutputService
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.api.protocols.panels.CreatePanelRequest
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.concat
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.collection.concurrent.TrieMap

/** HEL-1977: ops[] shape validation, the lean list, preview arms and multi-root (same subjects as the original [[OutputRoutesSpec]]); shared setup in [[OutputRoutesSupport]]. */
class OutputRoutesOpsListPreviewSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with Eventually with TempDirectorySupport
    with OutputRoutesSupport {

  "GET /outputs/:id/rows ops[] shape + type validation (HEL-1188 tasks 2.1/2.2)" should {
    def seededOutput(): OutputId = {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "ops-shape-out", OutputKind.Table,
        schema = Vector(SchemaField("amount", "integer"), SchemaField("label", "string")), explicitRootId = None, actor = AuthenticatedUser(owner.id)
      ))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("amount" -> JsNumber(1), "label" -> JsString("a"))), explicitRootId = None))
      output.id
    }

    "400s an unrecognized op" in {
      val outputId = seededOutput()
      val filter = java.net.URLEncoder.encode("""{"ops":[{"column":"amount","op":"bogus","value":"1"}]}""", "UTF-8")
      Get(s"/outputs/${outputId.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "400s eq missing a value" in {
      val outputId = seededOutput()
      val filter = java.net.URLEncoder.encode("""{"ops":[{"column":"amount","op":"eq"}]}""", "UTF-8")
      Get(s"/outputs/${outputId.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "400s in with an empty values array" in {
      val outputId = seededOutput()
      val filter = java.net.URLEncoder.encode("""{"ops":[{"column":"amount","op":"in","values":[]}]}""", "UTF-8")
      Get(s"/outputs/${outputId.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "400s in with more than 100 values, naming the column" in {
      val outputId = seededOutput()
      val values = (1 to 101).map(i => s""""$i"""").mkString(",")
      val filter = java.net.URLEncoder.encode(s"""{"ops":[{"column":"amount","op":"in","values":[$values]}]}""", "UTF-8")
      Get(s"/outputs/${outputId.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("amount")
      }
    }

    "400s a duplicate column+op pair, naming it as ambiguous" in {
      val outputId = seededOutput()
      val filter = java.net.URLEncoder.encode("""{"ops":[{"column":"amount","op":"gte","value":"1"},{"column":"amount","op":"gte","value":"2"}]}""", "UTF-8")
      Get(s"/outputs/${outputId.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "400s gte on a string column, naming column+op" in {
      val outputId = seededOutput()
      val filter = java.net.URLEncoder.encode("""{"ops":[{"column":"label","op":"gte","value":"a"}]}""", "UTF-8")
      Get(s"/outputs/${outputId.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("label")
      }
    }

    "400s eq/in on a column absent from schema, naming it" in {
      val outputId = seededOutput()
      val filter = java.net.URLEncoder.encode("""{"ops":[{"column":"bogus","op":"eq","value":"1"}]}""", "UTF-8")
      Get(s"/outputs/${outputId.value}/rows?filter=$filter") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("bogus")
      }
    }
  }

  "GET /outputs (lean paginated list, HEL-906 cycle 7 task 2.6)" should {
    "return only the caller's OWN outputs, paginated, in an OutputsResponse-shaped page" in {
      val pipelineId = newSharedPipeline()
      await(outputRepo.insertInternal(pipelineId, None, owner.id, "list-out-1", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      await(outputRepo.insertInternal(pipelineId, None, owner.id, "list-out-2", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      // Owned by grantee, NOT owner -- must not appear in owner's own list (owner-scoped, not
      // sharing-aware, unlike GET /pipelines/:id/outputs).
      await(outputRepo.insertInternal(pipelineId, None, grantee.id, "grantee-owned-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(grantee.id)))

      Get("/outputs") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        val names = paged.fields("items").convertTo[Vector[OutputResponse]].map(_.name)
        names should contain allOf("list-out-1", "list-out-2")
        names should not contain "grantee-owned-out"
      }
    }

    "respects offset/limit" in {
      val pipelineId = newSharedPipeline()
      (1 to 3).foreach(i => await(outputRepo.insertInternal(pipelineId, None, owner.id, s"page-out-$i", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id))))

      Get("/outputs?offset=0&limit=1") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("limit") shouldBe JsNumber(1)
        paged.fields("items").convertTo[Vector[OutputResponse]] should have size 1
      }
    }

    "400 a negative offset" in {
      Get("/outputs?offset=-1") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    // HEL-946 Bug B: this list feeds the Output picker -- it used to
    // hardcode `config: {}` for every item via `outputResponseFrom`'s
    // defaulting single-arg overload. Batched alongside panelCount, not an
    // additional N+1.
    "returns each Output's real persisted config, batched (HEL-946)" in {
      val pipelineId = newSharedPipeline()
      val config = JsObject("legend" -> JsObject("show" -> JsBoolean(true)))
      val out = await(outputRepo.insertInternal(pipelineId, None, owner.id, "configured-out", OutputKind.Chart, config, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Get("/outputs") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val items = responseAs[JsObject].fields("items").convertTo[Vector[OutputResponse]]
        items.find(_.id == out.id.value).map(_.config) shouldBe Some(config)
      }
    }

    // HEL-909 CR2 (evaluation-2.md finding 2): the list response carries each
    // Output's panel-placement count directly, so the Output picker doesn't
    // have to fetch `GET /api/outputs/:id/panels` per card (an N+1 that
    // self-rate-limited on a realistic Output count).
    "carries each Output's panelCount, batched, without an N+1 per-Output fetch" in {
      val pipelineId = newSharedPipeline()
      val boundOutput   = await(outputRepo.insertInternal(pipelineId, None, owner.id, "bound-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val unboundOutput = await(outputRepo.insertInternal(pipelineId, None, owner.id, "unbound-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val (dashboard, _) = await(dashboardService.create(DashboardService.CreateDashboardInput(Some("count-dash")), owner))
      val config = JsObject("outputId" -> JsString(boundOutput.id.value))
      await(panelService.create(CreatePanelRequest(Some(dashboard.id.value), None, Some("output"), Some(config)), owner))
      await(panelService.create(CreatePanelRequest(Some(dashboard.id.value), None, Some("output"), Some(config)), owner))

      Get("/outputs") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        val items = paged.fields("items").convertTo[Vector[OutputResponse]]
        items.find(_.name == "bound-out").flatMap(_.panelCount) shouldBe Some(2)
        items.find(_.name == "unbound-out").flatMap(_.panelCount) shouldBe Some(0)
      }
    }
  }

  "POST /pipelines/:id/preview?outputId= (single-Output arm)" should {
    "200 for the owner and the editor grantee (per-Output dry run), 404 for an unrelated caller" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "preview-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Post(s"/pipelines/${pipelineId.value}/preview?outputId=${output.id.value}") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val envelope = responseAs[PipelinePreviewResponse]
        envelope.outputs should have size 1
        envelope.outputs.head.outputId shouldBe output.id.value
      }
      Post(s"/pipelines/${pipelineId.value}/preview?outputId=${output.id.value}") ~> routesFor(grantee) ~> check {
        status shouldBe StatusCodes.OK
      }
      Post(s"/pipelines/${pipelineId.value}/preview?outputId=${output.id.value}") ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "404 for an outputId that does not exist" in {
      val pipelineId = newSharedPipeline()
      Post(s"/pipelines/${pipelineId.value}/preview?outputId=${UUID.randomUUID().toString}") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "does not mutate the pipeline's last_run_status/last_run_at (HTTP-level, real DB round-trip)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "preview-unchanged-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Post(s"/pipelines/${pipelineId.value}/preview?outputId=${output.id.value}") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
      }

      val pipelineAfter = await(pipelineRepo.findByIdInternal(pipelineId)).get
      pipelineAfter.lastRunStatus shouldBe None
      pipelineAfter.lastRunAt shouldBe None
    }
  }

  "POST /pipelines/:id/preview (outputId ABSENT — all-Outputs arm, HEL-906 cycle 10)" should {
    "200 for the owner and the editor grantee, 404 for an unrelated caller, with EVERY Output's preview rows in the same envelope shape" in {
      val pipelineId = newSharedPipeline()
      val outputA = await(outputRepo.insertInternal(pipelineId, None, owner.id, "all-out-a", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val outputB = await(outputRepo.insertInternal(pipelineId, None, owner.id, "all-out-b", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Post(s"/pipelines/${pipelineId.value}/preview") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val envelope = responseAs[PipelinePreviewResponse]
        envelope.outputs.map(_.outputId).toSet shouldBe Set(outputA.id.value, outputB.id.value)
      }
      Post(s"/pipelines/${pipelineId.value}/preview") ~> routesFor(grantee) ~> check {
        status shouldBe StatusCodes.OK
      }
      Post(s"/pipelines/${pipelineId.value}/preview") ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "200 with an empty outputs array for a pipeline with no Outputs" in {
      val pipelineId = newSharedPipeline()
      Post(s"/pipelines/${pipelineId.value}/preview") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PipelinePreviewResponse].outputs shouldBe empty
      }
    }

    "does not mutate the pipeline's last_run_status/last_run_at (HTTP-level, real DB round-trip) -- the risk explicitly named for the all-Outputs path, where more work happens per call" in {
      val pipelineId = newSharedPipeline()
      await(outputRepo.insertInternal(pipelineId, None, owner.id, "all-unchanged-out-1", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      await(outputRepo.insertInternal(pipelineId, None, owner.id, "all-unchanged-out-2", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Post(s"/pipelines/${pipelineId.value}/preview") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
      }

      val pipelineAfter = await(pipelineRepo.findByIdInternal(pipelineId)).get
      pipelineAfter.lastRunStatus shouldBe None
      pipelineAfter.lastRunAt shouldBe None
    }
  }
  "POST /pipelines/:id/outputs (multi-root ambiguity, evaluation-1.md cycle 2, Priority 2 Site A)" should {
    "400, naming the root count, when a create names NEITHER nodeStepId NOR rootId on a two-root pipeline" in {
      val (pipelineId, _, _) = newTwoRootPipelineWithDistinctContent()
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "table", "Ambiguous Output", None)) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("2 roots")
      }
    }

    "lands on the NAMED root (not root 0) when rootId is given explicitly on a two-root pipeline" in {
      val (pipelineId, root0Id, root1Id) = newTwoRootPipelineWithDistinctContent()
      Post(
        s"/pipelines/${pipelineId.value}/outputs",
        CreateOutputRequest(None, "table", "Root1 Output", None, rootId = Some(root1Id.value))
      ) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.Created
      }
      val persisted = await(outputRepo.listByPipelineInternal(pipelineId)).find(_.name == "Root1 Output").get
      persisted.node.rootId shouldBe Some(root1Id)
      persisted.node.rootId should not be Some(root0Id)
    }

    // MUTATION PROOF: reverting `OutputService.requireUnambiguousRootWhenNeither` (restoring the
    // fall-through to `resolveExplicitRootId`'s `None` branch unconditionally) must turn the
    // first test above red -- a 201 with the Output silently bound to root 0, not a 400.
  }

  "POST /pipelines/:id/preview (multi-root, evaluation-1.md cycle 2, Priority 2 Site B)" should {
    "returns the SECOND root's rows for an Output bound to root 1, not root 0's (single-Output arm)" in {
      val (pipelineId, _, root1Id) = newTwoRootPipelineWithDistinctContent()
      val output = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "root1-output", OutputKind.Table, explicitRootId = Some(root1Id), actor = AuthenticatedUser(owner.id)
      ))

      Post(s"/pipelines/${pipelineId.value}/preview?outputId=${output.id.value}") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val entry = responseAs[PipelinePreviewResponse].outputs.head
        entry.preview.rows.map(_.fields("v")) shouldBe Vector(JsString("root1-row"))
      }
      // MUTATION PROOF: reverting `PipelineRunPreview.previewAtNode`'s `selectedRoot` resolution
      // (restoring the unconditional `roots.head`) must turn THIS test red -- it would then
      // assert `"root0-row"` and fail against the real `"root1-row"` response, exactly the
      // preview/persisted-snapshot disagreement this fix closes (the persisted-rows path was
      // already fixed by 5.8a's `OutputService.scala` `explicitRootId` threading, prior to this
      // cycle; not re-asserted here since `triggerBackfill`'s materialization is fire-and-forget
      // and asserting its completion timing would be a flaky, unrelated test).
    }

    "returns the SECOND root's rows for an Output bound to root 1, not root 0's (all-Outputs arm)" in {
      val (pipelineId, _, root1Id) = newTwoRootPipelineWithDistinctContent()
      val outputRoot0 = await(outputRepo.insertInternal(pipelineId, None, owner.id, "root0-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val outputRoot1 = await(outputRepo.insertInternal(
        pipelineId, None, owner.id, "root1-output-2", OutputKind.Table, explicitRootId = Some(root1Id), actor = AuthenticatedUser(owner.id)
      ))

      Post(s"/pipelines/${pipelineId.value}/preview") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val byId = responseAs[PipelinePreviewResponse].outputs.map(e => e.outputId -> e).toMap
        byId(outputRoot0.id.value).preview.rows.map(_.fields("v")) shouldBe Vector(JsString("root0-row"))
        byId(outputRoot1.id.value).preview.rows.map(_.fields("v")) shouldBe Vector(JsString("root1-row"))
      }
    }
  }
}
