package com.helio.services.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{OutputResponse, UpdateOutputRequest}
import com.helio.api.protocols.dashboards.UpdateDashboardRequest
import com.helio.api.protocols.panels.{CreatePanelRequest, UpdatePanelRequest}
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.PanelService
import com.helio.services.patchsets.PatchSetApplyService
import com.helio.services.pipelines.OutputService
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.NodeSnapshotRepository
import org.apache.pekko.actor.typed.scaladsl.adapter._
import com.helio.api.JsonProtocols
import com.helio.api.http.{ResourceType => AclResourceType}
import com.helio.api.http.{AccessCheckerImpl, ResourceTypeRegistry}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.domain.panels._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._

/** HEL-1975: the journal and output-edit tests of [[PatchSetApplyServiceSpec]]; same subject, shared setup in [[PatchSetApplyServiceSupport]]. */
class PatchSetApplyServiceJournalAndOutputSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with JsonProtocols with TempDirectorySupport with PatchSetApplyServiceSupport {


  "PatchSetApplyService.apply" should {

    "journal a fully successful apply and return its applicationId (HEL-413 5.1a)" in {
      val dashboard = seedDashboard(userA)
      val panel     = seedPanel(dashboard.id, userA, "Journaled")
      val edit = Edit(EditTarget("panel", Some(panel.id.value)), "update",
        Some(UpdatePanelRequest(Some("Journaled - updated"), None, None, None)), None, None, None, None, None)
      val response = await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected success, got $err")
      }
      response.failure shouldBe None
      val applicationId = response.applicationId.getOrElse(fail("expected applicationId"))

      val record = await(applicationRepo.findById(PatchSetApplicationId(applicationId), userA)).getOrElse(fail("journal row missing"))
      record.edits.map(_.index) shouldBe Vector(0)
      record.edits.head.targetKind shouldBe "panel"
      record.edits.head.op shouldBe "update"
      record.edits.head.resultingState shouldBe defined
    }

    "journal nothing and return no applicationId for a partially-rolled-back apply (HEL-413 5.1b)" in {
      val dashboard     = seedDashboard(userA, "Original")
      val panelToUpdate = seedPanel(dashboard.id, userA, "Original title")
      val edits = Vector(
        Edit(EditTarget("panel", Some(panelToUpdate.id.value)), "update",
          Some(UpdatePanelRequest(Some("Changed"), None, None, None)), None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None)
      )
      val response = await(service.apply(PatchSet(None, edits), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected Right, got Left($err)")
      }
      response.failure shouldBe defined
      response.applicationId shouldBe None
    }

    "prune journal rows beyond the 20 most-recent per owner (HEL-413 5.1c)" in {
      val dashboard = seedDashboard(userA, "Retention dashboard")
      val applicationIds = (1 to 21).map { i =>
        val edit = Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(s"Retention $i"), None, None)), None, None, None, None)
        await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
          case Right(r)  => r.applicationId.getOrElse(fail("expected applicationId"))
          case Left(err) => fail(s"expected success, got $err")
        }
      }
      await(applicationRepo.findById(PatchSetApplicationId(applicationIds.head), userA)) shouldBe None
      await(applicationRepo.findById(PatchSetApplicationId(applicationIds.last), userA)) shouldBe defined
    }

    // HEL-904: the metricId-binding materialization regression this test
    // covered (HEL-413 5.1d) was removed outright -- metrics, and the
    // dataTypeId materialization they drove, no longer exist.

    // ── output (HEL-907 task 1.2) ─────────────────────────────────────────

    "apply an output update edit, renaming it (task 1.2)" in {
      val sourceId = seedDatasetSource(userA, "Output-update source")
      val pipeline = seedPipeline(userA, sourceId, "Output-update pipeline")
      val output   = seedOutput(PipelineId(pipeline.id), userA, "Original name")

      val edit = Edit(EditTarget("output", Some(output.id.value)), "update",
        None, None, None, None, None, None, Some(UpdateOutputRequest(name = Some("Renamed output"), config = None)))

      val response = await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected success, got $err")
      }
      response.failure shouldBe None
      response.edits.map(_.status) shouldBe Vector("applied")
      response.edits.head.resultingState.map(_.convertTo[OutputResponse].name) shouldBe Some("Renamed output")
    }

    // HEL-1307 task 4.2: apply forwards through OutputService.update's write validation, so an invalid
    // `conditionalFormats` list is refused and nothing is persisted; a valid list is stored.
    "reject an output update edit carrying an invalid conditionalFormats list, leaving the stored config unchanged (HEL-1307)" in {
      val sourceId = seedDatasetSource(userA, "Output-1307 source")
      val pipeline = seedPipeline(userA, sourceId, "Output-1307 pipeline")
      val output   = await(outputRepo.insertInternal(PipelineId(pipeline.id), None, userA.id, "CF output", OutputKind.Metric, explicitRootId = None, actor = AuthenticatedUser(userA.id)))
      val badRules  = """[{"op":"lt","value":50,"tone":"error"},{"op":"lt","value":"x","tone":"warning"}]""".parseJson
      val goodRules = """[{"op":"lt","value":50,"tone":"error","label":"Low"}]""".parseJson
      def edit(rules: JsValue) = Edit(EditTarget("output", Some(output.id.value)), "update",
        None, None, None, None, None, None,
        Some(UpdateOutputRequest(name = None, config = Some(JsObject("conditionalFormats" -> rules)))))
      def stored = await(outputRepo.findConfigsByIdsInternal(Vector(output.id.value)))(output.id.value)
      val before = stored

      val rejected = await(service.apply(PatchSet(None, Vector(edit(badRules))), userA))
      val reason = rejected match {
        case Left(ServiceError.BadRequest(msg)) => msg
        case Right(r)                           => r.failure.getOrElse(fail(s"expected a failure, got $r"))
        case other                              => fail(s"expected a rejection, got $other")
      }
      reason should include("conditionalFormats[1]")
      stored shouldBe before
      stored.fields.get("conditionalFormats") shouldBe None

      val accepted = await(service.apply(PatchSet(None, Vector(edit(goodRules))), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected success, got $err")
      }
      accepted.failure shouldBe None
      stored.fields("conditionalFormats") shouldBe goodRules
    }

    "reject an output update edit from a non-owner (viewer grantee), leaving it unchanged (task 1.2)" in {
      val sourceId = seedDatasetSource(userA, "Output-acl source")
      val pipeline = seedPipeline(userA, sourceId, "Output-acl pipeline")
      val output   = seedOutput(PipelineId(pipeline.id), userA, "Owner's output")
      grantRole("pipeline", pipeline.id, userBId, "viewer")

      val edit = Edit(EditTarget("output", Some(output.id.value)), "update",
        None, None, None, None, None, None, Some(UpdateOutputRequest(name = Some("Hijacked"), config = None)))

      val result = await(service.apply(PatchSet(None, Vector(edit)), userB))
      result shouldBe a[Left[_, _]]
      await(outputRepo.findById(output.id, userA)).map(_.name) shouldBe Some("Owner's output")
    }

    "roll back an output update edit when a later edit in the same patch set fails, restoring its original name (task 1.2)" in {
      val sourceId  = seedDatasetSource(userA, "Output-rollback source")
      val pipeline  = seedPipeline(userA, sourceId, "Output-rollback pipeline")
      val output    = seedOutput(PipelineId(pipeline.id), userA, "Original name")
      val dashboard = seedDashboard(userA, "Output-rollback dashboard")

      val edits = Vector(
        Edit(EditTarget("output", Some(output.id.value)), "update",
          None, None, None, None, None, None, Some(UpdateOutputRequest(name = Some("Renamed output"), config = None))),
        // Passes pre-validation (target exists, patch present) but fails at DashboardService.
        // update's own real validation -- a genuine forward-apply-only failure, mirroring 7.3's
        // own established trick above, so the output edit above DID already apply in forward
        // order and rollback is genuinely exercised, not short-circuited at pre-validation.
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None, None)
      )

      val response = await(service.apply(PatchSet(None, edits), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected Right (atomicity honored, not an HTTP error), got Left($err)")
      }
      response.failure shouldBe defined
      response.edits.find(_.index == 0).map(_.status) shouldBe Some("rolledBack")
      await(outputRepo.findById(output.id, userA)).map(_.name) shouldBe Some("Original name")
    }

    // HEL-1313 D9: rollback re-sends the full prior config, which may hold a value today's rules
    // reject (an editor-made scatter chart WITH an aggregation) -- restoring must not be refused.
    "roll back an output config edit restoring a scatter chart that carries an aggregation, and drops a stored V94 dead key as V117 would (HEL-1313, HEL-1409)" in {
      val sourceId  = seedDatasetSource(userA, "Output-1313 source")
      val pipeline  = seedPipeline(userA, sourceId, "Output-1313 pipeline")
      val dashboard = seedDashboard(userA, "Output-1313 dashboard")
      val agg       = JsObject("groupBy" -> JsString("region"), "agg" -> JsString("sum"), "yField" -> JsString("amount"))
      val stored    = JsObject("chartType" -> JsString("scatter"), "aggregation" -> agg, "metricLabel" -> JsString("legacy"))
      val output    = await(outputRepo.insertInternal(PipelineId(pipeline.id), None, userA.id, "Scatter", OutputKind.Chart, stored, explicitRootId = None, actor = AuthenticatedUser(userA.id)))

      val edits = Vector(
        Edit(EditTarget("output", Some(output.id.value)), "update",
          None, None, None, None, None, None, Some(UpdateOutputRequest(name = None, config = Some(JsObject("chartType" -> JsString("bar")))))),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None, None)
      )

      val response = await(service.apply(PatchSet(None, edits), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected Right, got Left($err)")
      }
      response.failure shouldBe defined
      response.edits.find(_.index == 0).map(_.status) shouldBe Some("rolledBack")
      // HEL-1409: the restore is still not refused, but a stored V94 dead key (`metricLabel` on a chart
      // is kind-inapplicable) is written as V117 would have written it -- dropped, not resurrected.
      await(outputRepo.findConfigById(output.id, userA)) shouldBe Some(JsObject(stored.fields - "metricLabel"))
    }

    "mark an output delete edit unrecoverable on rollback, matching the dashboard/dataSource/pipeline delete precedent (task 1.2)" in {
      val sourceId  = seedDatasetSource(userA, "Output-delete-rollback source")
      val pipeline  = seedPipeline(userA, sourceId, "Output-delete-rollback pipeline")
      val output    = seedOutput(PipelineId(pipeline.id), userA, "To delete")
      val dashboard = seedDashboard(userA, "Output-delete-rollback dashboard")

      val edits = Vector(
        Edit(EditTarget("output", Some(output.id.value)), "delete", None, None, None, None, None, None, None),
        Edit(EditTarget("dashboard", Some(dashboard.id.value)), "update",
          None, Some(UpdateDashboardRequest(Some(""), None, None)), None, None, None, None, None)
      )

      val response = await(service.apply(PatchSet(None, edits), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected Right, got Left($err)")
      }
      response.failure shouldBe defined
      response.edits.find(_.index == 0).map(_.status) shouldBe Some("unrecoverable")
      // The Output really is gone -- "unrecoverable" is an honest report, not a silent no-op.
      await(outputRepo.findById(output.id, userA)) shouldBe None
    }

    "reject an output create edit -- no parent-pipeline-id field to target one (task 1.2)" in {
      val edit = Edit(EditTarget("output", None), "create", None, None, None, None, None,
        Some(JsObject("name" -> JsString("New Output"), "kind" -> JsString("table"))))

      val result = await(service.apply(PatchSet(None, Vector(edit)), userA))
      result shouldBe a[Left[_, _]]
    }

    // ── HEL-670 (task 1.6/5.11): full-stack proof that a create edit's target and a same-patch-set
    //    follow-up edit's target.id never fabricate/alias onto an unrelated real resource --
    //    complements RefinementEditShapeSpec's protocol-layer decode proof with the actual
    //    PatchSetApplyResolvers/PatchSetApplyForward resolution+apply behavior.

    "apply a create edit alongside a same-patch-set update edit targeting a DIFFERENT, pre-existing panel -- the update touches ONLY its own real target, never the newly-created one (HEL-670, task 1.6/5.11)" in {
      val dashboard = seedDashboard(userA, "HEL-670 dashboard")
      val existingPanel = seedPanel(dashboard.id, userA, "Pre-existing panel")

      val createEdit = Edit(EditTarget("panel", None), "create", None, None, None, None, None,
        Some(CreatePanelRequest(
          dashboardId = Some(dashboard.id.value), title = Some("Newly created panel"), `type` = Some("divider"), config = None
        ).toJson))
      val updateEdit = Edit(EditTarget("panel", Some(existingPanel.id.value)), "update",
        Some(UpdatePanelRequest(Some("Renamed pre-existing panel"), None, None, None)), None, None, None, None, None)

      val response = await(service.apply(PatchSet(None, Vector(createEdit, updateEdit)), userA)) match {
        case Right(r)  => r
        case Left(err) => fail(s"expected success, got $err")
      }
      response.failure shouldBe None
      response.edits.map(_.status) shouldBe Vector("applied", "applied")

      val newPanelId = response.edits.head.newId.getOrElse(fail("expected the create edit's newId"))
      newPanelId should not be existingPanel.id.value

      // The update edit's REAL target (the pre-existing panel) was renamed -- and ONLY it.
      await(panelRepo.findByIdInternal(existingPanel.id)).map(_.title) shouldBe Some("Renamed pre-existing panel")
      // The newly-created panel kept its OWN title from the create edit's own patch -- the update
      // edit never touched it, proving the two edits resolved against two genuinely independent
      // targets rather than one aliasing onto the other.
      await(panelRepo.findByIdInternal(PanelId(newPanelId))).map(_.title) shouldBe Some("Newly created panel")
    }

    // HEL-1193 C6: a patch set's panelPatch.config.controls is validated only when the edit is
    // APPLIED (PanelService.update -> OutputControlsValidator); the preview stage adds no rule.
    // Needs a PanelService wired with the output/snapshot repos, unlike the shared fixture's.
    "surface the defined control-not-eligible error at apply and roll the earlier edit back (HEL-1193)" in {
      import PostgresProfile.api._
      val validatingPanelService = new PanelService(
        panelRepo, new AccessCheckerImpl(permissionRepo, new ResourceTypeRegistry(
          AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))),
          AclResourceType("panel", id => panelRepo.findByIdInternal(PanelId(id)).map(_.map(_.ownerId.value)))
        )), dashboardRepo, null, outputRepo, null, null, null, new NodeSnapshotRepository(new DbContext(db, db))
      )
      val validatingService = new PatchSetApplyService(
        validatingPanelService, dashboardService, dataSourceService, pipelineService,
        panelRepo, dashboardRepo, dataSourceRepo, pipelineRepo, pipelineStepRepo,
        new AccessCheckerImpl(permissionRepo, new ResourceTypeRegistry(
          AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))),
          AclResourceType("panel", id => panelRepo.findByIdInternal(PanelId(id)).map(_.map(_.ownerId.value)))
        )), applicationRepo, outputRepo, outputService
      )
      val dashboard = seedDashboard(userA, "Controls dashboard")
      val pipeline  = seedPipeline(userA, seedDatasetSource(userA, "Controls source"), "Controls pipeline")
      val output = await(outputRepo.insertInternal(
        PipelineId(pipeline.id), None, userA.id, "Controls output", OutputKind.Table,
        schema = Vector(SchemaField("region", "string")), explicitRootId = None, actor = AuthenticatedUser(userA.id)
      ))
      val outputPanel = await(validatingPanelService.create(
        CreatePanelRequest(Some(dashboard.id.value), Some("Out"), Some("output"), Some(JsObject("outputId" -> JsString(output.id.value)))), userA
      )) match {
        case Right((p, _)) => p
        case Left(e)       => fail(s"output panel create failed: $e")
      }
      val plain = seedPanel(dashboard.id, userA, "Original title")
      val badControls = JsObject("controls" -> JsArray(JsObject(
        "id" -> JsString("c1"), "kind" -> JsString("date-range"), "column" -> JsString("region"), "label" -> JsString("R")
      )))

      val edits = Vector(
        Edit(EditTarget("panel", Some(plain.id.value)), "update", Some(UpdatePanelRequest(Some("Changed title"), None, None, None)), None, None, None, None, None),
        Edit(EditTarget("panel", Some(outputPanel.id.value)), "update", Some(UpdatePanelRequest(None, None, None, Some(badControls))), None, None, None, None, None)
      )
      // HEL-1638 D3: the update's own validation chain now runs at resolve, so the same message surfaces BEFORE any edit
      // applies (it used to surface as a mid-set failure after the first edit was applied and rolled back).
      await(validatingService.apply(PatchSet(None, edits), userA)) match {
        case Left(ServiceError.BadRequest(msg)) => msg shouldBe "edit 1: control not eligible: column 'region', kind 'date-range'"
        case other                              => fail(s"expected a resolve-time 400, got $other")
      }
      await(panelRepo.findByIdInternal(plain.id)).map(_.title) shouldBe Some("Original title")
    }
  }
}
