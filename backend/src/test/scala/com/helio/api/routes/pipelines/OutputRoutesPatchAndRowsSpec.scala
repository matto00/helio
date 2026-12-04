package com.helio.api.routes.pipelines

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.api.JsonProtocols
import com.helio.api.ErrorResponse
import com.helio.api.protocols.pipelines.{AssertionStatusResponse, DeleteOutputResponse, OutputPanelPlacementResponse, OutputResponse, UpdateOutputRequest}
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

/** HEL-1977: Output PATCH, panel placements, delete, assertion status and the first rows reads (same subjects as the original [[OutputRoutesSpec]]); shared setup in [[OutputRoutesSupport]]. */
class OutputRoutesPatchAndRowsSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with Eventually with TempDirectorySupport
    with OutputRoutesSupport {

  "PATCH /outputs/:id" should {

    // HEL-1389 GUARD -- pins the merge semantics the Output editor's edit-mode Save relies on (it
    // sends only changed keys, an explicit null for a clear, and a whole replacement fieldMapping).
    // It passes on pre-fix code (the server is unchanged); it is failable by mutating
    // `OutputConfigValidation.mergeConfig` (drop JsNull-valued patch keys, or deep-merge fieldMapping).
    "HEL-1389 guard: an omitted key is kept, an explicit null is stored as null, fieldMapping is replaced whole" in {
      val pipelineId = newSharedPipeline()
      val initialConfig = JsObject(
        "chartType"    -> JsString("bar"),
        "fieldMapping" -> JsObject("xAxis" -> JsString("a"), "yAxis" -> JsString("b"), "annotation" -> JsString("c")),
        "annotation"   -> JsString("Plain note"),
        "compare"      -> JsString("7d")
      )
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "chart-out", OutputKind.Chart, config = initialConfig, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      val patch = JsObject(
        "fieldMapping" -> JsObject("xAxis" -> JsString("a"), "yAxis" -> JsString("b")),
        "annotation"   -> JsNull
      )
      Patch(s"/outputs/${output.id.value}", UpdateOutputRequest(None, Some(patch))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val config = responseAs[OutputResponse].config.asJsObject
        config.fields("chartType") shouldBe JsString("bar")
        config.fields("compare") shouldBe JsString("7d")
        config.fields.get("annotation") shouldBe Some(JsNull)
        config.fields("fieldMapping") shouldBe JsObject("xAxis" -> JsString("a"), "yAxis" -> JsString("b"))
      }
      // Read back through the GET route: the persisted row, not just the PATCH response.
      Get(s"/outputs/${output.id.value}") ~> routesFor(owner) ~> check {
        val stored = responseAs[OutputResponse].config.asJsObject
        stored.fields.get("annotation") shouldBe Some(JsNull)
        stored.fields("fieldMapping") shouldBe JsObject("xAxis" -> JsString("a"), "yAxis" -> JsString("b"))
      }
    }

    "400 a PATCH introducing legend/tooltip/seriesColors/axisLabels naming the key, persisting nothing (HEL-1313)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "chart-out", OutputKind.Chart, config = JsObject("chartType" -> JsString("bar")), explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      Seq("legend", "tooltip", "seriesColors", "axisLabels").foreach { key =>
        val patch = JsObject(key -> JsObject("x" -> JsString("y")))
        Patch(s"/outputs/${output.id.value}", UpdateOutputRequest(None, Some(patch))) ~> routesFor(owner) ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[String] should include(s"`$key`")
        }
      }
      Get(s"/outputs/${output.id.value}") ~> routesFor(owner) ~> check {
        responseAs[OutputResponse].config shouldBe JsObject("chartType" -> JsString("bar"))
      }
    }

    "400 a PATCH whose merged fieldMapping has an unknown slot name (HEL-892)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "metric-out", OutputKind.Metric, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      val patch = JsObject("fieldMapping" -> JsObject("bogusSlot" -> JsString("amount")))
      Patch(s"/outputs/${output.id.value}", UpdateOutputRequest(None, Some(patch))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("bogusSlot")
      }
      // Never written -- the config on disk is still empty.
      await(outputRepo.findConfigById(output.id, owner)).map(_.fields.keySet) shouldBe Some(Set.empty)
    }

    "404 an empty-body (no fields to update) PATCH from a non-owner grantee, not a 200 no-op (evaluation-1.md suggestion)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "untouched-name", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Patch(s"/outputs/${output.id.value}", UpdateOutputRequest(None, None)) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
      }
      Patch(s"/outputs/${output.id.value}", UpdateOutputRequest(None, None)) ~> routesFor(grantee) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "GET /outputs/:id/panels" should {
    "list every panel placement for the owner and the editor grantee, 404 for an unrelated caller" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "placements-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val (dashboard, _) = await(dashboardService.create(DashboardService.CreateDashboardInput(Some("placements-dash")), owner))
      val config = JsObject("outputId" -> JsString(output.id.value))
      val panel = await(panelService.create(CreatePanelRequest(Some(dashboard.id.value), None, Some("output"), Some(config)), owner))
        .getOrElse(throw new IllegalStateException("panel create fixture failed"))
        ._1

      Get(s"/outputs/${output.id.value}/panels") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val placements = responseAs[Vector[OutputPanelPlacementResponse]]
        placements.map(_.panelId) shouldBe Vector(panel.id.value)
        placements.head.dashboardId shouldBe dashboard.id.value
      }
      Get(s"/outputs/${output.id.value}/panels") ~> routesFor(grantee) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[Vector[OutputPanelPlacementResponse]].map(_.panelId) shouldBe Vector(panel.id.value)
      }
      Get(s"/outputs/${output.id.value}/panels") ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "an empty result for an Output with no placements" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "no-placements-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Get(s"/outputs/${output.id.value}/panels") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[Vector[OutputPanelPlacementResponse]] shouldBe empty
      }
    }
  }

  "DELETE /outputs/:id" should {
    "cascade-delete every panel placement and report the removed ids" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "del-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val (dashboard, _) = await(dashboardService.create(DashboardService.CreateDashboardInput(Some("dash")), owner))
      def newOutputPanel(): PanelId = {
        val config = JsObject("outputId" -> JsString(output.id.value))
        await(panelService.create(CreatePanelRequest(Some(dashboard.id.value), None, Some("output"), Some(config)), owner))
          .getOrElse(throw new IllegalStateException("panel create fixture failed"))._1.id
      }
      val panel1Id = newOutputPanel()
      val panel2Id = newOutputPanel()

      Delete(s"/outputs/${output.id.value}") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val removed = responseAs[DeleteOutputResponse].removedPanelIds.toSet
        removed shouldBe Set(panel1Id.value, panel2Id.value)
      }
      await(panelRepo.findByIdInternal(panel1Id)) shouldBe None
      await(panelRepo.findByIdInternal(panel2Id)) shouldBe None
      await(outputRepo.findByIdInternal(output.id)) shouldBe None
    }

    "404 for a non-owner grantee, leaving the Output intact (owner-only RLS)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "guarded-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Delete(s"/outputs/${output.id.value}") ~> routesFor(grantee) ~> check {
        status shouldBe StatusCodes.NotFound
      }
      await(outputRepo.findByIdInternal(output.id)) should not be None
    }
  }

  "GET /outputs/:id/assertion-status" should {
    "invalid = false, failedRuleCount = 0 for an Output on the pipeline's raw source (no step to assert against)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "source-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Get(s"/outputs/${output.id.value}/assertion-status") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[AssertionStatusResponse]
        resp.outputId shouldBe output.id.value
        resp.invalid shouldBe false
        resp.failedRuleCount shouldBe 0
      }
    }

    "invalid = false when the node's latest run has no failed error-severity assertions" in {
      val pipelineId = newSharedPipeline()
      val step = await(pipelineStepRepoFor(pipelineId))
      val output = await(outputRepo.insertInternal(pipelineId, Some(step), owner.id, "clean-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      seedRunWithAssertions(pipelineId, step, passing = true)

      Get(s"/outputs/${output.id.value}/assertion-status") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[AssertionStatusResponse]
        resp.invalid shouldBe false
        resp.failedRuleCount shouldBe 0
      }
    }

    "invalid = true, failedRuleCount > 0 when the node's latest run has a failed error-severity assertion" in {
      val pipelineId = newSharedPipeline()
      val step = await(pipelineStepRepoFor(pipelineId))
      val output = await(outputRepo.insertInternal(pipelineId, Some(step), owner.id, "failing-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      seedRunWithAssertions(pipelineId, step, passing = false)

      Get(s"/outputs/${output.id.value}/assertion-status") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[AssertionStatusResponse]
        resp.invalid shouldBe true
        resp.failedRuleCount shouldBe 1
      }
    }

    "a failed assertion on a DIFFERENT step does not mark this Output's own node invalid" in {
      val pipelineId = newSharedPipeline()
      val step1 = await(pipelineStepRepoFor(pipelineId))
      val step2 = await(pipelineStepRepoFor(pipelineId))
      val output = await(outputRepo.insertInternal(pipelineId, Some(step1), owner.id, "unaffected-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      seedRunWithAssertions(pipelineId, step2, passing = false)

      Get(s"/outputs/${output.id.value}/assertion-status") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[AssertionStatusResponse]
        resp.invalid shouldBe false
        resp.failedRuleCount shouldBe 0
      }
    }

    "200 for the owner and the editor grantee, 404 for an unrelated caller" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "acl-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Get(s"/outputs/${output.id.value}/assertion-status") ~> routesFor(owner) ~> check { status shouldBe StatusCodes.OK }
      Get(s"/outputs/${output.id.value}/assertion-status") ~> routesFor(grantee) ~> check { status shouldBe StatusCodes.OK }
      Get(s"/outputs/${output.id.value}/assertion-status") ~> routesFor(other) ~> check { status shouldBe StatusCodes.NotFound }
    }

    // HEL-906 cycle 4 regression (evaluation-3.md CR1): a successful DRY run persists a real
    // `pipeline_runs` row (`status = "dry_run"`, `insertDryRunInternal`) -- it is NOT absent
    // from the table the way an earlier cycle's (false) doc comment claimed. A dry run started
    // AFTER the real run, with a FAILING assertion of its own, must never surface as this
    // Output's assertion status -- only the latest NON-DRY run counts. Before the fix, this
    // test would have failed: `.headOption` on the unfiltered, startedAt-desc-sorted run list
    // picks the dry run (most recent) and reports its failure as the Output's own.
    "a later dry run's failing assertion is never reported -- only the latest NON-DRY run counts" in {
      val pipelineId = newSharedPipeline()
      val step = await(pipelineStepRepoFor(pipelineId))
      val output = await(outputRepo.insertInternal(pipelineId, Some(step), owner.id, "dry-run-guard-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      // Real run first: passes.
      seedRunWithAssertions(pipelineId, step, passing = true)
      // Dry run second (later `startedAt`, so it sorts first if dry runs aren't filtered): fails.
      seedDryRunWithAssertions(pipelineId, step, passing = false)

      Get(s"/outputs/${output.id.value}/assertion-status") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[AssertionStatusResponse]
        resp.invalid shouldBe false
        resp.failedRuleCount shouldBe 0
      }
    }
  }

  "GET /outputs/:id/rows" should {
    "200 with the paginated node_snapshots rows for the owner and the editor grantee, 404 for an unrelated caller" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "rows-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("amount" -> JsNumber(1)),
        JsObject("amount" -> JsNumber(2)),
        JsObject("amount" -> JsNumber(3))
      ), explicitRootId = None))

      Get(s"/outputs/${output.id.value}/rows") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(3)
        paged.fields("items").convertTo[Vector[JsValue]] should have size 3
        // HEL-946 Bug C(2): non-empty rows are unambiguously materialized.
        paged.fields("materialized") shouldBe JsBoolean(true)
      }
      Get(s"/outputs/${output.id.value}/rows") ~> routesFor(grantee) ~> check {
        status shouldBe StatusCodes.OK
      }
      Get(s"/outputs/${output.id.value}/rows") ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-1705 H (C2): the wire order of a row's keys is the Output's schema order, then extras in
    // code-point order -- read off the RAW body, because the parsed object (a TreeMap, and a browser's
    // integer-like-key reordering) can never show the wire order.
    "write each row's keys and `columns` in the Output's schema order, with unnamed keys last (HEL-1705)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "order-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      await(outputRepo.updateSchemaInternal(output.id, Vector(SchemaField("zeta", "string"), SchemaField("10", "integer"), SchemaField("alpha", "string"))))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(
        JsObject("alpha" -> JsString("a"), "10" -> JsNumber(1), "zeta" -> JsString("z"), "extra" -> JsBoolean(true))
      ), explicitRootId = None))

      Get(s"/outputs/${output.id.value}/rows") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[String]
        val rowText = body.substring(body.indexOf("["), body.indexOf("]"))
        val positions = Vector("\"zeta\"", "\"10\"", "\"alpha\"", "\"extra\"").map(rowText.indexOf)
        positions.forall(_ >= 0) shouldBe true
        positions shouldEqual positions.sorted
        responseAs[JsObject].fields("columns").convertTo[Vector[String]] shouldEqual Vector("zeta", "10", "alpha", "extra")
      }
    }

    // HEL-913 task 5.8b-iv-a: a root-bound Output's rows read must scope to ITS OWN root, never
    // every root's `node_step_id IS NULL` rows mixed together (design.md R12's named bug --
    // "whichever root writes second wipes/mixes with the other"). Before this fix,
    // `OutputRoutesSpec`'s route -> `OutputService.rows` -> `nodeSnapshotRepo.listRowsPaged`
    // chain never threaded `output.node.rootId` through, silently defaulting to
    // `explicitRootId = None` and returning EVERY root's root-bound rows unioned.
    "returns ONLY the Output's own root's rows, not another root's mixed in (task 5.8b-iv-a)" in {
      val pipelineId = newSharedPipeline()
      val secondSrc = await(dataSourceRepo.insert(
        DatasetSource(DataSourceId(UUID.randomUUID().toString), "src2", owner.id, Instant.now(), Instant.now()), owner
      ))
      val secondRoot = await(pipelineRootRepo.add(pipelineId, secondSrc.id, owner))
      val firstRoot  = await(pipelineRootRepo.list(pipelineId, owner)).minBy(_.position)

      // Root-bound snapshot rows for EACH root, written independently.
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("root" -> JsString("first"))), explicitRootId = Some(firstRoot.id.value)))
      await(nodeSnapshotRepo.overwriteRows(pipelineId.value, None, Seq(JsObject("root" -> JsString("second")), JsObject("root" -> JsString("second-2"))), explicitRootId = Some(secondRoot.id.value)))

      // The Output under test is bound to the SECOND root specifically.
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "second-root-out", OutputKind.Table, explicitRootId = Some(secondRoot.id), actor = AuthenticatedUser(owner.id)))

      Get(s"/outputs/${output.id.value}/rows") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val paged = responseAs[JsObject]
        paged.fields("total") shouldBe JsNumber(2)
        val rows = paged.fields("items").convertTo[Vector[JsObject]]
        rows.map(_.fields("root")) shouldEqual Vector(JsString("second"), JsString("second-2"))
      }
    }
  }
}
