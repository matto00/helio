package com.helio.services.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{UpdatePipelineRequest, UpdatePipelineStepRequest}
import com.helio.api.protocols.panels.UpdatePanelRequest
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.services.patchsets.PatchSetApplyService
import org.apache.pekko.actor.typed.scaladsl.adapter._
import com.helio.api.JsonProtocols
import com.helio.domain.model._
import com.helio.domain.panels._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.time.Instant
import java.util.UUID

/** HEL-1975: the `pipelineStep` create/update validation tests of [[PatchSetApplyServiceSpec]]; same subject, shared setup in [[PatchSetApplyServiceSupport]]. */
class PatchSetApplyServicePipelineStepSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with JsonProtocols with TempDirectorySupport with PatchSetApplyServiceSupport {


  "PatchSetApplyService.apply" should {

    // HEL-914 task 5.1/5.2 (patch-set-apply spec, "pipelineStep is no longer in this rejection
    // list"): `pipelineStep` create is now accepted, naming its parent PIPELINE via
    // `target.parentId` -- the reason it used to be rejected (no field on EditTarget carried the
    // parent id) is resolved.
    "reject a pipelineStep create with no target.parentId, naming the missing parent" in {
      val stepCreate = Edit(EditTarget("pipelineStep", None), "create", None, None, None, None, None,
        Some(JsObject("type" -> JsString("limit"), "config" -> JsObject("count" -> JsNumber(1)))))
      await(service.apply(PatchSet(None, Vector(stepCreate)), userA)) match {
        case Left(ServiceError.BadRequest(msg)) => msg.toLowerCase should include("parentid")
        case other                                => fail(s"expected BadRequest, got $other")
      }
    }

    "reject a panel-update edit carrying target.parentId -- rejected, not ignored" in {
      val dashboard = seedDashboard(userA)
      val panel = seedPanel(dashboard.id, userA)
      val edit = Edit(EditTarget("panel", Some(panel.id.value), Some("some-parent")), "update",
        Some(UpdatePanelRequest(title = Some("x"), appearance = None, `type` = None, config = None)),
        None, None, None, None, None)
      await(service.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Left(ServiceError.BadRequest(msg)) => msg.toLowerCase should include("parentid")
        case other                                => fail(s"expected BadRequest, got $other")
      }
    }

    // patch-set-contract spec, "A create edit naming a pipeline the caller cannot write is refused".
    "reject a pipelineStep create naming a pipeline owned by another user, creating nothing" in {
      val sourceId = seedDatasetSource(userA)
      val pipeline = seedPipeline(userA, sourceId)
      val createPatch = JsObject("type" -> JsString("limit"), "config" -> JsObject("count" -> JsNumber(1)))
      val stepCreate = Edit(EditTarget("pipelineStep", None, Some(pipeline.id)), "create", None, None, None, None, None, Some(createPatch))

      await(service.apply(PatchSet(None, Vector(stepCreate)), userB)) match {
        case Left(ServiceError.Forbidden(_)) | Left(ServiceError.NotFound(_)) => succeed
        case other                                                              => fail(s"expected Forbidden/NotFound, got $other")
      }
      await(pipelineStepRepo.listByPipelineInternal(PipelineId(pipeline.id))) shouldBe empty
    }

    "accept a pipelineStep create naming an existing, writable parent pipeline, and create the step" in {
      val sourceId = seedDatasetSource(userA)
      val pipeline = seedPipeline(userA, sourceId)
      val createPatch = JsObject("type" -> JsString("limit"), "config" -> JsObject("count" -> JsNumber(1)))
      val stepCreate = Edit(EditTarget("pipelineStep", None, Some(pipeline.id)), "create", None, None, None, None, None, Some(createPatch))

      val result = await(service.apply(PatchSet(None, Vector(stepCreate)), userA))
      result match {
        case Right(resp) =>
          resp.failure shouldBe None
          resp.edits.head.status shouldBe "applied"
          resp.edits.head.newId shouldBe defined
          val createdId = PipelineStepId(resp.edits.head.newId.get)
          await(pipelineStepRepo.findByIdInternal(createdId)) shouldBe defined
        case Left(err) => fail(s"expected Right, got $err")
      }
    }

    // HEL-1310: aggregate write-time validation on the patch-set create and update paths.
    "reject an invalid aggregate on pipelineStep create and update, accept a valid percentile (HEL-1310)" in {
      def aggConfig(item: JsObject) = JsObject("groupBy" -> JsArray(), "aggregations" -> JsArray(item))
      def item(fn: String, p: Option[Double]) =
        JsObject(Map("alias" -> JsString("a"), "fn" -> JsString(fn), "field" -> JsString("v")) ++ p.map(x => "p" -> JsNumber(x)))
      val sourceId = seedDatasetSource(userA)
      val pipeline = seedPipeline(userA, sourceId)
      def create(cfg: JsObject) = Edit(EditTarget("pipelineStep", None, Some(pipeline.id)), "create", None, None, None, None, None,
        Some(JsObject("type" -> JsString("aggregate"), "config" -> cfg)))

      // HEL-1417: a rejected step-create config is now a resolve-time 422 `edit 0: <msg>`, not a 200 + failure.
      await(service.apply(PatchSet(None, Vector(create(aggConfig(item("percentile", None))))), userA)) match {
        case Left(ServiceError.UnprocessableEntity(msg)) => msg should (startWith("edit 0: ") and include("requires 'p'"))
        case other                                         => fail(s"expected 422, got $other")
      }
      await(pipelineStepRepo.listByPipelineInternal(PipelineId(pipeline.id))) shouldBe empty

      val good = await(service.apply(PatchSet(None, Vector(create(aggConfig(item("percentile", Some(90)))))), userA)).getOrElse(fail("expected Right"))
      good.failure shouldBe None
      val stepId = good.edits.head.newId.getOrElse(fail("no newId"))

      val upd = Edit(EditTarget("pipelineStep", Some(stepId)), "update", None, None, None, None,
        Some(UpdatePipelineStepRequest(None, Some(aggConfig(item("percentile", Some(120)))), None)), None)
      await(service.apply(PatchSet(None, Vector(upd)), userA)) match {
        case Left(ServiceError.UnprocessableEntity(msg)) => msg should include("between 0 and 100")
        case other                                         => fail(s"expected 422, got $other")
      }
    }

    // HEL-1416: fillnull/window/pivot enum rejection on the patch-set create and update paths.
    "reject invalid fillnull/window/pivot enum values on pipelineStep create and update (HEL-1416)" in {
      val sourceId = seedDatasetSource(userA)
      val pipeline = seedPipeline(userA, sourceId)
      def create(kind: String, cfg: JsObject) = Edit(EditTarget("pipelineStep", None, Some(pipeline.id)), "create", None, None, None, None, None,
        Some(JsObject("type" -> JsString(kind), "config" -> cfg)))
      val bad = Seq(
        ("fillnull", JsObject("columns" -> JsArray(JsString("a")), "strategy" -> JsString("average")), "Unsupported fillnull strategy: 'average'"),
        ("window", JsObject("function" -> JsString("lag"), "field" -> JsString("f"), "offset" -> JsNumber(0), "outputColumn" -> JsString("o")), "requires a positive 'offset'"),
        ("pivot", JsObject("column" -> JsString("c"), "values" -> JsString("v"), "agg" -> JsString("median")), "Unsupported pivot aggregation function: 'median'")
      )
      for ((kind, cfg, msg) <- bad) {
        withClue(kind) {
          await(service.apply(PatchSet(None, Vector(create(kind, cfg))), userA)) match {
            case Left(ServiceError.UnprocessableEntity(m)) => m should (startWith("edit 0: ") and include(msg))
            case other                                       => fail(s"expected 422, got $other")
          }
        }
      }
      await(pipelineStepRepo.listByPipelineInternal(PipelineId(pipeline.id))) shouldBe empty

      // Update edits: one valid step per kind, then an invalid enum value patched onto each.
      val valid = Seq(
        ("fillnull", JsObject("columns" -> JsArray(JsString("a")), "strategy" -> JsString("mean")),
          JsObject("columns" -> JsArray(JsString("a")), "strategy" -> JsString("average")), "Unsupported fillnull strategy"),
        ("window", JsObject("function" -> JsString("row_number"), "outputColumn" -> JsString("o")),
          JsObject("function" -> JsString("ntile"), "outputColumn" -> JsString("o")), "Unsupported window function"),
        ("pivot", JsObject("column" -> JsString("c"), "values" -> JsString("v"), "agg" -> JsString("sum")),
          JsObject("column" -> JsString("c"), "values" -> JsString("v"), "agg" -> JsString("median")), "Unsupported pivot aggregation function")
      )
      for ((kind, goodCfg, badCfg, frag) <- valid) {
        val good = await(service.apply(PatchSet(None, Vector(create(kind, goodCfg))), userA)).getOrElse(fail("expected Right"))
        good.failure shouldBe None
        val stepId = good.edits.head.newId.getOrElse(fail("no newId"))
        val upd = Edit(EditTarget("pipelineStep", Some(stepId)), "update", None, None, None, None,
          Some(UpdatePipelineStepRequest(None, Some(badCfg), None)), None)
        await(service.apply(PatchSet(None, Vector(upd)), userA)) match {
          case Left(ServiceError.UnprocessableEntity(msg)) => withClue(kind)(msg should include(frag))
          case other                                         => fail(s"$kind: expected 422, got $other")
        }
      }
    }

    // HEL-1722: `addStep`'s upsert-target check now runs at resolve time, so the refusal is a 422 `edit 1: ...` before ANY edit applies (it
    // used to be a reported failure that rolled the earlier edit back); the rename never happens either way.
    "refuse an upsertsource create targeting a non-dataset source before applying the earlier edit (HEL-1265, HEL-1722)" in {
      val sourceId = seedDatasetSource(userA)
      val pipeline = seedPipeline(userA, sourceId, "Before upsert refusal")
      val now      = Instant.now()
      val csv = await(dataSourceRepo.insert(
        CsvSource(DataSourceId(UUID.randomUUID().toString), "upsert-refused-csv", userA.id, now, now, CsvSourceConfig("csv/x.csv")), userA
      ))
      val rename = Edit(EditTarget("pipeline", Some(pipeline.id)), "update", None, None, None, Some(UpdatePipelineRequest("After upsert refusal")), None, None)
      val createPatch = JsObject(
        "type"   -> JsString("upsertsource"),
        "config" -> JsObject(
          "target" -> JsObject("kind" -> JsString("existingSource"), "dataSourceId" -> JsString(csv.id.value)),
          "mode"   -> JsString("append")
        )
      )
      val stepCreate = Edit(EditTarget("pipelineStep", None, Some(pipeline.id)), "create", None, None, None, None, None, Some(createPatch))

      await(service.apply(PatchSet(None, Vector(rename, stepCreate)), userA)) match {
        case Left(ServiceError.UnprocessableEntity(msg)) => msg should (startWith("edit 1: ") and include(csv.id.value) and include("csv"))
        case other                                         => fail(s"expected a 422 at resolve time, got $other")
      }
      await(pipelineRepo.findByIdInternal(PipelineId(pipeline.id))).map(_.name) shouldBe Some("Before upsert refusal")
      await(pipelineStepRepo.listByPipelineInternal(PipelineId(pipeline.id))) shouldBe empty
    }

    // patch-set-lane-edits spec, "A create edit naming a parent that already has a child produces
    // a sibling": a pipelineStep create's `patch.parentStepId` naming an EXISTING step that
    // already has one child must add a SECOND child (a sibling lane), never reparent the
    // existing child under the new one. This is `addStep`'s own pre-existing sibling semantics
    // (HEL-911/912) -- this test proves the patch-set wiring delegates to it unmodified, rather
    // than re-deriving lane placement itself.
    "accept a pipelineStep create naming an existing step with a child, producing a sibling (not a reparent)" in {
      val sourceId = seedDatasetSource(userA)
      val pipeline = seedPipeline(userA, sourceId)
      val parent = seedPipelineStep(PipelineId(pipeline.id), userA, "limit", JsObject("count" -> JsNumber(10)))
      val existingChild = seedPipelineStep(PipelineId(pipeline.id), userA, "limit", JsObject("count" -> JsNumber(5)), parentStepId = Some(parent.id))

      // HEL-908: `attachAsTail: true` uses the branch-attach primitive (new sibling, no
      // reparenting) -- the PLAIN parentStepId anchor (attachAsTail absent/false) is a SPLICE
      // insert that reparents the anchor's existing children onto the new step instead, which
      // is a different (trunk-insertion) op, not a lane/sibling add.
      val createPatch = JsObject(
        "type"         -> JsString("limit"),
        "config"       -> JsObject("count" -> JsNumber(1)),
        "parentStepId" -> JsString(parent.id),
        "attachAsTail" -> JsBoolean(true)
      )
      val stepCreate = Edit(EditTarget("pipelineStep", None, Some(pipeline.id)), "create", None, None, None, None, None, Some(createPatch))

      val result = await(service.apply(PatchSet(None, Vector(stepCreate)), userA))
      result match {
        case Right(resp) =>
          resp.failure shouldBe None
          val newSiblingId    = resp.edits.head.newId.get
          val allSteps        = await(pipelineStepRepo.listByPipelineInternal(PipelineId(pipeline.id)))
          val parentIdWrapped = PipelineStepId(parent.id)
          val childrenOfParent = allSteps.filter(_.parentStepId.contains(parentIdWrapped))
          childrenOfParent.map(_.id.value) should contain theSameElementsAs Vector(existingChild.id, newSiblingId)
          // Neither child is reparented under the other.
          allSteps.find(_.id.value == newSiblingId).get.parentStepId shouldBe Some(parentIdWrapped)
          allSteps.find(_.id.value == existingChild.id).get.parentStepId shouldBe Some(parentIdWrapped)
        case Left(err) => fail(s"expected Right, got $err")
      }
    }

    // patch-set-lane-edits spec, "Omitting attachAsTail splices rather than branching": the
    // NEGATIVE case proving the sibling behavior above is opt-in, not the default. Creating a
    // pipelineStep with `patch.parentStepId` naming a step that already has a child, but WITHOUT
    // `attachAsTail: true`, applies the pre-existing trunk-insert (splice) behavior instead --
    // the existing child is REPARENTED under the newly-created step, exactly the outcome the
    // sibling test above proves does NOT happen when the flag is set. Asserts the actual
    // splice/reparent outcome, not merely that the call succeeded -- a 200 alone would prove
    // nothing, since both the sibling and splice paths return 200.
    "accept a pipelineStep create naming an existing step with a child, WITHOUT attachAsTail, splicing and reparenting the existing child" in {
      val sourceId = seedDatasetSource(userA)
      val pipeline = seedPipeline(userA, sourceId)
      val parent = seedPipelineStep(PipelineId(pipeline.id), userA, "limit", JsObject("count" -> JsNumber(10)))
      val existingChild = seedPipelineStep(PipelineId(pipeline.id), userA, "limit", JsObject("count" -> JsNumber(5)), parentStepId = Some(parent.id))

      // `attachAsTail` is deliberately OMITTED here -- this is the whole point of the test.
      val createPatch = JsObject(
        "type"         -> JsString("limit"),
        "config"       -> JsObject("count" -> JsNumber(1)),
        "parentStepId" -> JsString(parent.id)
      )
      val stepCreate = Edit(EditTarget("pipelineStep", None, Some(pipeline.id)), "create", None, None, None, None, None, Some(createPatch))

      val result = await(service.apply(PatchSet(None, Vector(stepCreate)), userA))
      result match {
        case Right(resp) =>
          resp.failure shouldBe None
          val newStepId       = resp.edits.head.newId.get
          val allSteps        = await(pipelineStepRepo.listByPipelineInternal(PipelineId(pipeline.id)))
          val parentIdWrapped = PipelineStepId(parent.id)
          val newStepIdWrapped = PipelineStepId(newStepId)
          // The anchor now has exactly ONE child -- the new step -- not two.
          val childrenOfParent = allSteps.filter(_.parentStepId.contains(parentIdWrapped))
          childrenOfParent.map(_.id.value) shouldBe Vector(newStepId)
          // The previously-existing child is REPARENTED under the new step, not left under the
          // original anchor -- this is the splice/reparent outcome, not a sibling.
          allSteps.find(_.id.value == existingChild.id).get.parentStepId shouldBe Some(newStepIdWrapped)
        case Left(err) => fail(s"expected Right, got $err")
      }
    }

    // HEL-914 (peer-approved fix, found during the 6b.5/7.6 title-diff sweep): a pipelineStep
    // CREATE whose config references a foreign-owned second source is now rejected at
    // PRE-VALIDATION time (same as pipelineStep update, above), creating nothing -- not merely
    // caught later by forward-apply's own atomic rollback.
    "reject a pipelineStep create referencing a foreign-owned JoinConfig secondaryInput dataSourceId, creating nothing" in {
      val sourceId = seedDatasetSource(userA, "Pipeline source")
      val foreignSourceId = seedDatasetSource(userB, "Foreign source")
      val pipeline = seedPipeline(userA, sourceId, "Join pipeline")
      val joinConfig = JsObject(
        "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(foreignSourceId.value)),
        "joinKey"        -> JsString("value"),
        "joinType"       -> JsString("inner")
      )
      val createPatch = JsObject("type" -> JsString("join"), "config" -> joinConfig)
      val stepCreate = Edit(EditTarget("pipelineStep", None, Some(pipeline.id)), "create", None, None, None, None, None, Some(createPatch))

      await(service.apply(PatchSet(None, Vector(stepCreate)), userA)) match {
        case Left(ServiceError.NotFound(_)) => succeed
        case other                            => fail(s"expected NotFound (data source not found), got $other")
      }
      await(pipelineStepRepo.listByPipelineInternal(PipelineId(pipeline.id))) shouldBe empty
    }

    // Peer-requested confirmation (patch-set-apply spec's create-side scenarios): an empty
    // dataSourceId is an incomplete draft, not a reference -- no lookup, no 404, on create either.
    "accept a pipelineStep create whose JoinConfig.secondaryInput dataSourceId is empty (an incomplete draft, not a reference)" in {
      val sourceId = seedDatasetSource(userA, "Pipeline source")
      val pipeline = seedPipeline(userA, sourceId, "Join pipeline")
      val joinConfig = JsObject(
        "secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")),
        "joinKey"        -> JsString("value"),
        "joinType"       -> JsString("inner")
      )
      val createPatch = JsObject("type" -> JsString("join"), "config" -> joinConfig)
      val stepCreate = Edit(EditTarget("pipelineStep", None, Some(pipeline.id)), "create", None, None, None, None, None, Some(createPatch))

      await(service.apply(PatchSet(None, Vector(stepCreate)), userA)) match {
        case Right(resp) => resp.failure shouldBe None
        case Left(err)   => fail(s"expected success (empty id skips the ACL check), got Left($err)")
      }
    }

  }
}
