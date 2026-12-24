package com.helio.services.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.StoredColumns
import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{UpdatePipelineRequest, UpdatePipelineStepRequest}
import com.helio.api.protocols.dashboards.UpdateDashboardRequest
import com.helio.api.protocols.panels.{PanelResponse, UpdatePanelRequest}
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.api.protocols.pipelines.PipelineSummaryResponse
import com.helio.api.protocols.sources.DataSourceResponse
import com.helio.services.patchsets.PatchSetApplyService
import org.apache.pekko.actor.typed.scaladsl.adapter._
import com.helio.api.JsonProtocols
import com.helio.domain.model._
import com.helio.domain.panels._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

/** HEL-1975: the create-option, rollback, embedded-reference and priorState/resultingState tests of [[PatchSetApplyServiceSpec]];
 *  same subject, shared setup in [[PatchSetApplyServiceSupport]]. */
class PatchSetApplyServiceReferencesAndStateSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with JsonProtocols with TempDirectorySupport with PatchSetApplyServiceSupport {


  "PatchSetApplyService.apply" should {

    "reject a dashboard-create edit whose createPatch sets ifExists (7.6)" in {
      val createPatch = JsObject("name" -> JsString("Should not be created"), "ifExists" -> JsString("return"))
      val edit = Edit(EditTarget("dashboard", None), "create", None, None, None, None, None, Some(createPatch))
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Left(ServiceError.BadRequest(_)) => succeed
        case other                              => fail(s"expected BadRequest, got $other")
      }
    }


    // HEL-904 task 3.3: rewritten onto a `dataSource` delete (also
    // unconditionally "unrecoverable" per `PatchSetApplyRollback` -- design.md
    // D1: cascades to pipelines) -- `dataType` is no longer a valid
    // target.kind at all, so it can no longer stand in for this scenario.
    "report an unrecoverable delete rollback honestly, not silently hidden (7.7)" in {
      val standaloneSourceId = seedDatasetSource(userA, "Standalone")
      val dashboard               = seedDashboard(userA)

      val edits = Vector(
        Edit(EditTarget("dataSource", Some(standaloneSourceId.value)), "delete", None, None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      )
      val response = await(service.apply(PatchSet(None, edits), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected Right, got Left($err)")
      }
      response.failure shouldBe defined
      val dsOutcome = response.edits.find(_.index == 0).getOrElse(fail("missing dataSource edit outcome"))
      dsOutcome.status shouldBe "unrecoverable"
      dsOutcome.resultingState shouldBe None

      await(dataSourceRepo.findByIdInternal(standaloneSourceId)) shouldBe None
    }

    // ── 7.9 (design.md D2a): embedded cross-resource reference checks ─────

    "reject a patch set with a panel-create targeting an inaccessible dashboard, touching nothing (7.9a)" in {
      val dashboard        = seedDashboard(userA)
      val panelToDelete    = seedPanel(dashboard.id, userA, "Should survive")
      val foreignDashboard = seedDashboard(userB)

      val createPatch = JsObject(
        "dashboardId" -> JsString(foreignDashboard.id.value),
        "title"       -> JsString("Sneaky"),
        "type"        -> JsString("divider")
      )
      val edits = Vector(
        Edit(EditTarget("panel", Some(panelToDelete.id.value)), "delete", None, None, None, None, None, None),
        Edit(EditTarget("panel", None), "create", None, None, None, None, None, Some(createPatch))
      )
      val result = await(service.apply(PatchSet(None, edits), userA))
      result shouldBe a[Left[_, _]]
      await(panelRepo.findByIdInternal(panelToDelete.id)) shouldBe defined
    }

    // HEL-904 task 4.1: 7.9b (companion-DataType rejection) and its negative
    // removed outright, alongside `metricId` cross-owner rejection (7.9c) --
    // no panel can carry a `dataTypeId`/`metricId` binding anymore
    // (Text/Markdown's data-bound "Source mode" and metrics are both
    // removed).

    "reject a pipelineStep-update edit referencing a foreign-owned JoinConfig secondaryInput dataSourceId (7.9d)" in {
      val sourceId = seedDatasetSource(userA, "Pipeline source")
      val rightSourceId = seedDatasetSource(userA, "Right source")
      val foreignSourceId = seedDatasetSource(userB, "Foreign source")
      val pipeline              = seedPipeline(userA, sourceId, "Join pipeline")
      val joinConfig = JsObject(
        "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(rightSourceId.value)),
        "joinKey"            -> JsString("value"),
        "joinType"           -> JsString("inner")
      )
      val step = seedPipelineStep(PipelineId(pipeline.id), userA, "join", joinConfig)

      val updatedJoinConfig = JsObject(
        "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(foreignSourceId.value)),
        "joinKey"            -> JsString("value"),
        "joinType"           -> JsString("inner")
      )
      val edit = Edit(EditTarget("pipelineStep", Some(step.id)), "update",
        None, None, None, None, Some(UpdatePipelineStepRequest(None, Some(updatedJoinConfig), None)), None)
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Left(ServiceError.NotFound(_)) => succeed
        case other                            => fail(s"expected NotFound (data source not found), got $other")
      }
    }

    // HEL-950 (ticket.md AC6a, RED-first live probe recorded verbatim in
    // execution-progress.md): the patch-set surface is where the empty-id join/union bug is
    // actually reachable today -- HEL-620's union fix never reached this file. This MUST
    // succeed with the second source left unset, mirroring lookup's pre-existing behavior
    // (this file had NO existing test asserting an empty second-source id per the design
    // gate's grep, so this is new coverage, not a modified assertion).
    "accept a pipelineStep-update edit clearing JoinConfig.secondaryInput dataSourceId to empty (HEL-950)" in {
      val sourceId = seedDatasetSource(userA, "Pipeline source")
      val rightSourceId = seedDatasetSource(userA, "Right source")
      val pipeline = seedPipeline(userA, sourceId, "Join pipeline")
      val joinConfig = JsObject(
        "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(rightSourceId.value)),
        "joinKey"           -> JsString("value"),
        "joinType"          -> JsString("inner")
      )
      val step = seedPipelineStep(PipelineId(pipeline.id), userA, "join", joinConfig)

      val emptiedJoinConfig = JsObject(
        "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")),
        "joinKey"           -> JsString("value"),
        "joinType"          -> JsString("inner")
      )
      val edit = Edit(EditTarget("pipelineStep", Some(step.id)), "update",
        None, None, None, None, Some(UpdatePipelineStepRequest(None, Some(emptiedJoinConfig), None)), None)
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(_)  => succeed
        case Left(err) => fail(s"expected success (empty id skips the ACL check), got Left($err)")
      }
    }

    "reject a pipelineStep-update edit referencing a foreign-owned UnionConfig.secondaryInput dataSourceId (HEL-950, the cell HEL-620 missed)" in {
      val sourceId = seedDatasetSource(userA, "Pipeline source")
      val otherSourceId = seedDatasetSource(userA, "Other source")
      val foreignSourceId = seedDatasetSource(userB, "Foreign source")
      val pipeline = seedPipeline(userA, sourceId, "Union pipeline")
      val unionConfig = JsObject(
        "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(otherSourceId.value)),
        "mode"              -> JsString("byPosition")
      )
      val step = seedPipelineStep(PipelineId(pipeline.id), userA, "union", unionConfig)

      val updatedUnionConfig = JsObject(
        "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(foreignSourceId.value)),
        "mode"              -> JsString("byPosition")
      )
      val edit = Edit(EditTarget("pipelineStep", Some(step.id)), "update",
        None, None, None, None, Some(UpdatePipelineStepRequest(None, Some(updatedUnionConfig), None)), None)
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Left(ServiceError.NotFound(_)) => succeed
        case other                            => fail(s"expected NotFound (data source not found), got $other")
      }
    }

    "accept a pipelineStep-update edit clearing UnionConfig.secondaryInput dataSourceId to empty (HEL-950, the cell HEL-620 missed)" in {
      val sourceId = seedDatasetSource(userA, "Pipeline source")
      val otherSourceId = seedDatasetSource(userA, "Other source")
      val pipeline = seedPipeline(userA, sourceId, "Union pipeline")
      val unionConfig = JsObject(
        "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(otherSourceId.value)),
        "mode"              -> JsString("byPosition")
      )
      val step = seedPipelineStep(PipelineId(pipeline.id), userA, "union", unionConfig)

      val emptiedUnionConfig = JsObject(
        "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")),
        "mode"              -> JsString("byPosition")
      )
      val edit = Edit(EditTarget("pipelineStep", Some(step.id)), "update",
        None, None, None, None, Some(UpdatePipelineStepRequest(None, Some(emptiedUnionConfig), None)), None)
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(_)  => succeed
        case Left(err) => fail(s"expected success (empty id skips the ACL check), got Left($err)")
      }
    }


    "populate a panel-update edit's priorState with the existing PanelResponse shape, field-for-field (7.10a)" in {
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA, "Original")
      val edit = Edit(EditTarget("panel", Some(panel.id.value)), "update",
        Some(UpdatePanelRequest(Some("Changed"), None, None, None)), None, None, None, None, None)
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(response) =>
          val priorJson = response.edits.head.priorState.getOrElse(fail("expected priorState"))
          panelResponseNormalized(priorJson) shouldBe panelResponseNormalized(PanelResponse.fromDomain(panel).toJson)
        case Left(err) => fail(s"expected success, got $err")
      }
    }

    "leave priorState absent for a panel-create edit (7.10b)" in {
      val dashboard = seedDashboard(userA)
      val createPatch = JsObject(
        "dashboardId" -> JsString(dashboard.id.value),
        "title"       -> JsString("New panel"),
        "type"        -> JsString("divider")
      )
      val edit = Edit(EditTarget("panel", None), "create", None, None, None, None, None, Some(createPatch))
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(response) => response.edits.head.priorState shouldBe None
        case Left(err)         => fail(s"expected success, got $err")
      }
    }

    // HEL-904 task 3.3: rewritten onto a `dataSource` delete -- see 7.7's
    // identical note; `dataType` is no longer a valid target.kind.
    "still populate priorState for an unrecoverable dataSource-delete edit (7.10c)" in {
      val standaloneSourceId = seedDatasetSource(userA, "StandaloneForPriorState")
      val standaloneSource        = await(StoredColumns.attach(dataSourceRepo, await(dataSourceRepo.findByIdInternal(standaloneSourceId)))(executor)).getOrElse(fail("source missing"))
      val dashboard               = seedDashboard(userA)
      val edits = Vector(
        Edit(EditTarget("dataSource", Some(standaloneSourceId.value)), "delete", None, None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      )
      await(service.apply(PatchSet(None, edits), userA)) match {
        case Right(response) =>
          val dsOutcome = response.edits.find(_.index == 0).getOrElse(fail("missing outcome"))
          dsOutcome.status shouldBe "unrecoverable"
          val priorJson = dsOutcome.priorState.getOrElse(fail("expected priorState"))
          priorJson shouldBe dataSourceResponseFormat.write(DataSourceResponse.fromDomain(standaloneSource, standaloneSource.inferredSchema))
        case Left(err) => fail(s"expected Right, got Left($err)")
      }
    }

    "populate a pipeline-update edit's priorState with the joined PipelineSummaryResponse shape (7.10d)" in {
      val sourceId = seedDatasetSource(userA, "PipelineSrcForPriorState")
      val pipeline        = seedPipeline(userA, sourceId, "MyPipeline")
      val edit = Edit(EditTarget("pipeline", Some(pipeline.id)), "update",
        None, None, None, Some(UpdatePipelineRequest(name = "Renamed pipeline")), None, None)
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(response) =>
          val priorJson = response.edits.head.priorState.getOrElse(fail("expected priorState"))
          val prior     = priorJson.convertTo[PipelineSummaryResponse]
          prior.roots.map(_.dataSourceName) shouldBe Vector("PipelineSrcForPriorState")
          prior.name shouldBe "MyPipeline"
        case Left(err) => fail(s"expected success, got $err")
      }
    }


    "populate a panel-create edit's resultingState with the created panel's PanelResponse, including its new id (7.11a)" in {
      val dashboard = seedDashboard(userA)
      val createPatch = JsObject(
        "dashboardId" -> JsString(dashboard.id.value),
        "title"       -> JsString("Created panel"),
        "type"        -> JsString("divider")
      )
      val edit = Edit(EditTarget("panel", None), "create", None, None, None, None, None, Some(createPatch))
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(response) =>
          val outcome = response.edits.head
          val newId   = outcome.newId.getOrElse(fail("expected newId"))
          val created = await(panelRepo.findByIdInternal(PanelId(newId))).getOrElse(fail("panel not found"))
          val resultingJson = outcome.resultingState.getOrElse(fail("expected resultingState"))
          panelResponseNormalized(resultingJson) shouldBe panelResponseNormalized(PanelResponse.fromDomain(created).toJson)
          resultingJson.asJsObject.fields("id") shouldBe JsString(newId)
        case Left(err) => fail(s"expected success, got $err")
      }
    }

    "populate a panel-update edit's resultingState with the panel's PanelResponse AFTER the update (7.11b)" in {
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA, "Before")
      val edit = Edit(EditTarget("panel", Some(panel.id.value)), "update",
        Some(UpdatePanelRequest(Some("After"), None, None, None)), None, None, None, None, None)
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(response) =>
          val updated = await(panelRepo.findByIdInternal(panel.id)).getOrElse(fail("panel not found"))
          response.edits.head.resultingState shouldBe Some(PanelResponse.fromDomain(updated).toJson)
        case Left(err) => fail(s"expected success, got $err")
      }
    }

    "leave resultingState absent for a plain (non-rolled-back) panel-delete edit (7.11c)" in {
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA)
      val edit = Edit(EditTarget("panel", Some(panel.id.value)), "delete", None, None, None, None, None, None)
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(response) => response.edits.head.resultingState shouldBe None
        case Left(err)         => fail(s"expected success, got $err")
      }
    }

    "populate a recreated delete-rollback's resultingState with the newly-recreated panel's PanelResponse (7.11d)" in {
      val dashboard      = seedDashboard(userA)
      val panelToDelete  = seedPanel(dashboard.id, userA, "Recreate me")
      val edits = Vector(
        Edit(EditTarget("panel", Some(panelToDelete.id.value)), "delete", None, None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      )
      await(service.apply(PatchSet(None, edits), userA)) match {
        case Right(response) =>
          val outcome = response.edits.find(_.index == 0).getOrElse(fail("missing outcome"))
          outcome.status shouldBe "recreated"
          val newId     = outcome.newId.getOrElse(fail("expected newId"))
          val recreated = await(panelRepo.findByIdInternal(PanelId(newId))).getOrElse(fail("recreated panel not found"))
          val resultingJson = outcome.resultingState.getOrElse(fail("expected resultingState"))
          panelResponseNormalized(resultingJson) shouldBe panelResponseNormalized(PanelResponse.fromDomain(recreated).toJson)
          resultingJson.asJsObject.fields("id") shouldBe JsString(newId)
        case Left(err) => fail(s"expected Right, got Left($err)")
      }
    }

  }
}
