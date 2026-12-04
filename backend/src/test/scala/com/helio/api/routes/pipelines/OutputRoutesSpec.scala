package com.helio.api.routes.pipelines

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.api.JsonProtocols
import com.helio.api.ErrorResponse
import com.helio.api.protocols.pipelines.{CreateOutputRequest, OutputResponse, OutputsResponse, UpdateOutputRequest}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.domain.steps.RenameConfig
import com.helio.services.pipelines.OutputConfigWritePolicy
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

/** HEL-906 (P1.3) — HTTP-layer ACL coverage for `GET/POST
 *  /api/pipelines/:id/outputs` and `GET/PATCH/DELETE /api/outputs/:id`:
 *  owner/grantee(editor)/other -> 200/200/404, plus the cascading-delete
 *  placement report (task 2.3). */
class OutputRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with Eventually with TempDirectorySupport
    with OutputRoutesSupport {

  "POST /pipelines/:id/outputs" should {
    "let the owner create an Output (200/201)" in {
      val pipelineId = newSharedPipeline()
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "table", "My Output", None)) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.Created
        // Raw-JSON assertion FIRST, on the raw parsed JsObject -- not just the unmarshalled case
        // class. `resp.nodeStepId shouldBe None` alone cannot distinguish "key omitted" from
        // "key present as null" (spray-json's default OptionFormat, with no NullOptions mixed in
        // anywhere in this backend, DROPS a None field entirely rather than writing `null` --
        // same class of imprecision the pipeline-shape-registry `expand` spec fix caught).
        val rawJson = responseAs[JsObject]
        rawJson.fields.keySet should not contain "nodeStepId"
        rawJson.convertTo[OutputResponse].name shouldBe "My Output"
      }
    }

    // HEL-1740 fail-first: the insight kind is registered (201), with defaults never written back.
    "let the owner create a minimal insight Output and store its config as {} (HEL-1740)" in {
      val pipelineId = newSharedPipeline()
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "insight", "Insight", Some(JsObject.empty))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[OutputResponse]
        resp.kind shouldBe "insight"
        resp.config shouldBe JsObject.empty
      }
    }

    // HEL-1740: config contract and reads scoping on the route (create + PATCH).
    "400 an insight create naming the offending key (HEL-1740)" in {
      val pipelineId = newSharedPipeline()
      val cases = Seq(
        "model"        -> JsObject("model" -> JsString("x")),
        "bogus"        -> JsObject("bogus" -> JsNumber(1)),
        "compare"      -> JsObject("compare" -> JsString("1d")),
        "refresh"      -> JsObject("refresh" -> JsString("hourly")),
        "maxSentences" -> JsObject("maxSentences" -> JsNumber(0)),
        "preset"       -> JsObject("preset" -> JsString("poem")),
        "reads.models" -> JsObject("reads" -> JsObject("models" -> JsArray())),
        "reads.outputs" -> JsObject("reads" -> JsObject("outputs" -> JsArray((1 to 9).map(i => JsString(s"o$i")).toVector))),
        "reads.windows" -> JsObject("reads" -> JsObject("windows" -> JsArray(JsString("previous_run")))),
        "fieldMapping" -> JsObject("fieldMapping" -> JsObject("x" -> JsString("y")))
      )
      cases.foreach { case (key, config) =>
        Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "insight", "I", Some(config))) ~> routesFor(owner) ~> check {
          withClue(key)(status shouldBe StatusCodes.BadRequest)
          withClue(key)(responseAs[ErrorResponse].message should include(key))
        }
      }
    }

    "400 an insight reading another pipeline's Output, an unknown id, another insight, or itself; 200 for a same-pipeline sibling (HEL-1740)" in {
      val pipelineId = newSharedPipeline()
      val foreign    = await(outputRepo.insertInternal(newSharedPipeline(), None, owner.id, "foreign", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val sibling    = await(outputRepo.insertInternal(pipelineId, None, owner.id, "sibling", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val otherIns   = await(outputRepo.insertInternal(pipelineId, None, owner.id, "other-insight", OutputKind.Insight, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      def reads(ids: String*) = JsObject("reads" -> JsObject("outputs" -> JsArray(ids.map(JsString(_)).toVector)))
      for (bad <- Seq(foreign.id.value, "no-such-output", otherIns.id.value))
        Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "insight", "I", Some(reads(bad)))) ~> routesFor(owner) ~> check {
          withClue(bad)(status shouldBe StatusCodes.BadRequest)
          withClue(bad)(responseAs[ErrorResponse].message should include("reads.outputs"))
        }
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "insight", "I", Some(reads(sibling.id.value)))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.Created
        val created = responseAs[OutputResponse]
        // self read through PATCH
        Patch(s"/outputs/${created.id}", UpdateOutputRequest(None, Some(reads(created.id)))) ~> routesFor(owner) ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[ErrorResponse].message should include("reads.outputs")
        }
      }
    }

    "200 a PATCH of another key on an insight whose reads dangle after the sibling was deleted; a rollback is never refused (HEL-1740)" in {
      val pipelineId = newSharedPipeline()
      val sibling    = await(outputRepo.insertInternal(pipelineId, None, owner.id, "sibling", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val readsCfg   = JsObject("reads" -> JsObject("outputs" -> JsArray(JsString(sibling.id.value))))
      val insight    = await(outputRepo.insertInternal(pipelineId, None, owner.id, "ins", OutputKind.Insight, readsCfg, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      await(outputRepo.deleteWithPanelsInternal(sibling.id, owner))
      Patch(s"/outputs/${insight.id.value}", UpdateOutputRequest(None, Some(JsObject("prompt" -> JsString("new"))))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
      }
      // Restoring a prior config (patch-set rollback, RestorePriorStored) naming a gone Output is not refused.
      val restore = UpdateOutputRequest(None, Some(JsObject("reads" -> JsObject("outputs" -> JsArray(JsString("long-gone"))))))
      await(outputService.update(insight.id, restore, owner, OutputConfigWritePolicy.RestorePriorStored)) shouldBe a[Right[_, _]]
      // ...while the same value through the validating path is refused.
      val changedReads = UpdateOutputRequest(None, Some(JsObject("reads" -> JsObject("outputs" -> JsArray(JsString("long-gone-2"))))))
      await(outputService.update(insight.id, changedReads, owner)) shouldBe a[Left[_, _]]
    }

    "let an editor grantee create an Output (200/201)" in {
      val pipelineId = newSharedPipeline()
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "table", "Grantee Output", None)) ~> routesFor(grantee) ~> check {
        status shouldBe StatusCodes.Created
      }
    }

    // HEL-1002: AccessChecker.requireAccess answers an AUTHENTICATED caller with no grant on a real
    // resource exactly like an absent one (404, existence not leaked); only a viewer grantee is 403.
    "404 an unrelated authenticated caller with no pipeline grant" in {
      val pipelineId = newSharedPipeline()
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "table", "Other Output", None)) ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "400 a create with an unknown fieldMapping slot name, naming the valid slots (HEL-892)" in {
      val pipelineId = newSharedPipeline()
      val config = JsObject("fieldMapping" -> JsObject("bogusSlot" -> JsString("amount")))
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "metric", "Bad Metric", Some(config))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        val message = responseAs[ErrorResponse].message
        message should include("bogusSlot")
        message should include("value")
      }
    }

    // HEL-1139: a slotless kind's rejection must say so, not "Valid slots: " followed by nothing.
    "400 a markdown create carrying fieldMapping.content, saying markdown has no fieldMapping slots (HEL-1139)" in {
      val pipelineId = newSharedPipeline()
      val config = JsObject("content" -> JsString(""), "fieldMapping" -> JsObject("content" -> JsString("notes")))
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "markdown", "Bad Markdown", Some(config))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        val message = responseAs[ErrorResponse].message
        message should include("'markdown' has no fieldMapping slots")
        message should include("config.content")
        message should not include "Valid slots:"
      }
    }

    "400 a table create carrying a fieldMapping key gets the same kind-parametrised slotless message (HEL-1139)" in {
      val pipelineId = newSharedPipeline()
      val config = JsObject("fieldMapping" -> JsObject("anything" -> JsString("notes")))
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "table", "Bad Table", Some(config))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("'table' has no fieldMapping slots")
      }
    }

    "400 a markdown PATCH carrying fieldMapping.content, saying markdown has no fieldMapping slots, and writes nothing (HEL-1139)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "md-out", OutputKind.Markdown, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val patch = JsObject("fieldMapping" -> JsObject("content" -> JsString("notes")))
      Patch(s"/outputs/${output.id.value}", UpdateOutputRequest(None, Some(patch))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include("'markdown' has no fieldMapping slots")
      }
      await(outputRepo.findConfigById(output.id, owner)).map(_.fields.keySet) shouldBe Some(Set.empty)
    }

    "200/201 a create whose fieldMapping uses only valid slots for the kind (HEL-892)" in {
      val pipelineId = newSharedPipeline()
      val config = JsObject("fieldMapping" -> JsObject("value" -> JsString("amount"), "label" -> JsString("category")))
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "metric", "Good Metric", Some(config))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.Created
      }
    }

    // HEL-946 Bug B: the create response used to hardcode `config: {}` via
    // `outputResponseFrom`'s defaulting single-arg overload, even though the
    // request body carried a real config and the DB write itself was
    // correct — a save "vanished" on the very response that confirmed it.
    "returns the config the request body carried, not an empty object (HEL-946)" in {
      val pipelineId = newSharedPipeline()
      // HEL-1313: was a `legend` key (a dead key, now 400); contract change, same echo assertion.
      val config = JsObject("chartType" -> JsString("bar"))
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "chart", "Chart Output", Some(config))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.Created
        responseAs[OutputResponse].config shouldBe config
      }
    }

    // HEL-913 task 5.8a: an Output can be bound to a NON-FIRST root, naming it explicitly.
    "creates a root-bound Output on a caller-named SECOND root, not silently on the first (task 5.8a)" in {
      val pipelineId = newSharedPipeline()
      val secondSrc = await(dataSourceRepo.insert(
        DatasetSource(DataSourceId(UUID.randomUUID().toString), "src2", owner.id, Instant.now(), Instant.now()), owner
      ))
      val secondRoot = await(pipelineRootRepo.add(pipelineId, secondSrc.id, owner))
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "table", "Second Root Output", None, rootId = Some(secondRoot.id.value))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.Created
        responseAs[OutputResponse].rootId shouldBe Some(secondRoot.id.value)
      }
    }

    "400s a rootId that belongs to a DIFFERENT pipeline, naming it (task 5.8a)" in {
      val pipelineId = newSharedPipeline()
      val otherPipelineId = newSharedPipeline()
      val foreignRoots = await(pipelineRootRepo.list(otherPipelineId, owner))
      val foreignRootId = foreignRoots.head.id.value
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(None, "table", "Cross-Pipeline Root Output", None, rootId = Some(foreignRootId))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
        responseAs[ErrorResponse].message should include(foreignRootId)
      }
    }

    "400s a create naming BOTH nodeStepId and rootId (mutually exclusive, task 5.8a)" in {
      val pipelineId = newSharedPipeline()
      val step = await(pipelineStepRepo.insertRootStep(pipelineId, "rename", RenameConfig(Map("a" -> "b")), owner))
      Post(s"/pipelines/${pipelineId.value}/outputs", CreateOutputRequest(Some(step.id.value), "table", "Both Output", None, rootId = Some("some-root"))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }
  }

  "GET /pipelines/:id/outputs" should {
    "list for the owner and the editor grantee, but 404 for an unrelated authenticated caller" in {
      val pipelineId = newSharedPipeline()
      await(outputRepo.insertInternal(pipelineId, None, owner.id, "out-1", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Get(s"/pipelines/${pipelineId.value}/outputs") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[OutputsResponse].items should have size 1
      }
      Get(s"/pipelines/${pipelineId.value}/outputs") ~> routesFor(grantee) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[OutputsResponse].items should have size 1
      }
      Get(s"/pipelines/${pipelineId.value}/outputs") ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    // HEL-946 Bug B: this is the route the Pipeline page hits on EVERY mount
    // -- it used to hardcode `config: {}` for every Output regardless of what
    // was actually persisted, via `outputResponseFrom`'s defaulting
    // single-arg overload, so a saved edit appeared to "vanish" on refresh.
    // Batched (`OutputService.configsFor`), not fetched per-row.
    "returns each Output's real persisted config, batched (HEL-946)" in {
      val pipelineId = newSharedPipeline()
      val config1 = JsObject("legend" -> JsObject("show" -> JsBoolean(true)))
      val config2 = JsObject("format" -> JsString("percent"))
      val out1 = await(outputRepo.insertInternal(pipelineId, None, owner.id, "out-1", OutputKind.Chart, config1, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val out2 = await(outputRepo.insertInternal(pipelineId, None, owner.id, "out-2", OutputKind.Metric, config2, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Get(s"/pipelines/${pipelineId.value}/outputs") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val byId = responseAs[OutputsResponse].items.map(o => o.id -> o.config).toMap
        byId(out1.id.value) shouldBe config1
        byId(out2.id.value) shouldBe config2
      }
    }
  }

  // HEL-1579 (design.md D13): the per-pipeline list carries `panelCount` (one batched count), so the pipeline page's
  // OUTPUTS section needs no `GET /outputs/:id/panels` per Output. Same visibility as `listPanels`: owner and editor
  // grantee see the count; an unrelated caller gets the same 404 as before.
  "GET /pipelines/:id/outputs panelCount (HEL-1579)" should {
    "carry each Output's panelCount for the owner and the editor grantee, 0 when unbound" in {
      val pipelineId    = newSharedPipeline()
      val boundOutput   = await(outputRepo.insertInternal(pipelineId, None, owner.id, "bound-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val unboundOutput = await(outputRepo.insertInternal(pipelineId, None, owner.id, "unbound-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
      val (dashboard, _) = await(dashboardService.create(DashboardService.CreateDashboardInput(Some("count-dash-1579")), owner))
      val config = JsObject("outputId" -> JsString(boundOutput.id.value))
      await(panelService.create(CreatePanelRequest(Some(dashboard.id.value), None, Some("output"), Some(config)), owner))
      await(panelService.create(CreatePanelRequest(Some(dashboard.id.value), None, Some("output"), Some(config)), owner))

      for (caller <- Seq(owner, grantee))
        Get(s"/pipelines/${pipelineId.value}/outputs") ~> routesFor(caller) ~> check {
          status shouldBe StatusCodes.OK
          val items = responseAs[OutputsResponse].items
          items.find(_.id == boundOutput.id.value).flatMap(_.panelCount) shouldBe Some(2)
          items.find(_.id == unboundOutput.id.value).flatMap(_.panelCount) shouldBe Some(0)
        }
      Get(s"/pipelines/${pipelineId.value}/outputs") ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "GET /outputs/:id" should {
    "200 for the owner and the editor grantee (sharing-aware RLS select), 404 for an unrelated caller" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "shared-out", OutputKind.Metric, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Get(s"/outputs/${output.id.value}") ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
      }
      Get(s"/outputs/${output.id.value}") ~> routesFor(grantee) ~> check {
        status shouldBe StatusCodes.OK
      }
      Get(s"/outputs/${output.id.value}") ~> routesFor(other) ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }
  }

  "PATCH /outputs/:id" should {
    "let the owner rename the Output, but 404 for a non-owner grantee (owner-only RLS)" in {
      val pipelineId = newSharedPipeline()
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "old-name", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      Patch(s"/outputs/${output.id.value}", UpdateOutputRequest(Some("new-name"), None)) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        responseAs[OutputResponse].name shouldBe "new-name"
      }
      Patch(s"/outputs/${output.id.value}", UpdateOutputRequest(Some("hijacked"), None)) ~> routesFor(grantee) ~> check {
        status shouldBe StatusCodes.NotFound
      }
      await(outputRepo.findByIdInternal(output.id)).map(_.name) shouldBe Some("new-name")
    }

    // HEL-1313 supersedes HEL-877's one-level deep merge of legend/tooltip/seriesColors/axisLabels:
    // no renderer reads them, so they are unknown config keys (contract change, not a fixture edit).
    "shallow-merge a config patch: named keys replace, absent keys are kept (HEL-877/HEL-1313)" in {
      val pipelineId = newSharedPipeline()
      val initialConfig = JsObject("chartType" -> JsString("bar"), "chartOptions" -> JsObject("line" -> JsObject("smooth" -> JsBoolean(true))))
      val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "chart-out", OutputKind.Chart, config = initialConfig, explicitRootId = None, actor = AuthenticatedUser(owner.id)))

      val patch = JsObject("chartOptions" -> JsObject("bar" -> JsObject("stacking" -> JsString("stacked"))))
      Patch(s"/outputs/${output.id.value}", UpdateOutputRequest(None, Some(patch))) ~> routesFor(owner) ~> check {
        status shouldBe StatusCodes.OK
        val config = responseAs[OutputResponse].config.asJsObject
        config.fields("chartType") shouldBe JsString("bar")
        config.fields("chartOptions") shouldBe JsObject("bar" -> JsObject("stacking" -> JsString("stacked")))
      }
    }
  }
}
