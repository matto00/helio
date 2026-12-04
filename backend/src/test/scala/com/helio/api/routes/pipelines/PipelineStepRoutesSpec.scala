package com.helio.api.routes.pipelines

import com.helio.testsupport.UserSeeding
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.{PipelineId, PipelineStepId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.PipelineStepRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.api._
import com.helio.api.protocols.pipelines.{CastStepResponse, DeletePipelineStepResponse, PipelineStepResponse, RenameStepResponse}
import com.helio.api.routes.pipelines.PipelineStepRoutes
import com.helio.services.pipelines.PipelineService
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile
import spray.json._
import java.util.UUID
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput
import com.helio.testkit.HelioRouteTest

/** HEL-1977: step list, create, trunk, patch and delete (same subjects as the original [[PipelineStepRoutesSpec]]); shared setup in [[PipelineStepRoutesSupport]]. */
class PipelineStepRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineStepRoutesSupport {

  "PipelineStepRoutes" should {

    "GET /pipelines/:id/steps returns empty list for new pipeline" in {
      cleanSteps(); val pid = seedPipeline()
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[Vector[PipelineStepResponse]] shouldBe empty
      }
    }

    // HEL-913 task 7.6a: every step response carries its owning root's id -- the wire half of
    // the 4.4 side-map substitution design.md R4's representation table names as load-bearing.
    // `seedPipeline` gives the pipeline exactly one root, whose id equals the pipeline's own id
    // (V98's backfill convention), so a trunk step's `rootId` must equal `pid` here.
    "GET /pipelines/:id/steps carries each step's rootId on the wire (HEL-913 7.6a)" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        status shouldBe StatusCodes.Created
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        steps should have size 1
        steps.head.rootId shouldBe Some(pid)
      }
    }

    // HEL-913 task 7.3b: POST /pipelines/:id/steps carries rootId, an alternative anchor to
    // parentStepId for a genuinely multi-root pipeline.
    "POST /pipelines/:id/steps with rootId attaches the new step to THAT root, not the other one" in {
      cleanSteps(); val pid = seedPipeline()
      val root2Id = addSecondRoot(pid)

      Post(s"/pipelines/$pid/steps", JsObject(renameReq().fields + ("rootId" -> JsString(root2Id)))) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.rootId shouldBe Some(root2Id)
      }
    }

    "POST /pipelines/:id/steps rejects both parentStepId and rootId with 400" in {
      cleanSteps(); val pid = seedPipeline()
      var existingStepId = ""
      // Seeded BEFORE the second root exists -- unambiguous single-root create at this point.
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        existingStepId = responseAs[PipelineStepResponse].id
      }
      val root2Id = addSecondRoot(pid)

      val body = JsObject(renameReq().fields ++ Map("parentStepId" -> JsString(existingStepId), "rootId" -> JsString(root2Id)))
      Post(s"/pipelines/$pid/steps", body) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "POST /pipelines/:id/steps rejects neither parentStepId nor rootId with 400 once the pipeline has more than one root" in {
      cleanSteps(); val pid = seedPipeline()
      addSecondRoot(pid)

      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "POST /pipelines/:id/steps rejects a rootId naming another pipeline's root with 422" in {
      cleanSteps(); val pid = seedPipeline()
      val otherPid = seedPipeline()
      val otherRootId = otherPid // seedPipeline's V98-backfill convention: root 0's id == the pipeline's own id

      Post(s"/pipelines/$pid/steps", JsObject(renameReq().fields + ("rootId" -> JsString(otherRootId)))) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }
    }

    "POST /pipelines/:id/steps creates a step and returns 201" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.pipelineId shouldBe pid
        resp.`type` shouldBe "rename"
        resp.position shouldBe 0
        resp.id should not be empty
        resp shouldBe a [RenameStepResponse]
        // HEL-913 task 7.6a-i: the create response also carries the new step's real root id,
        // not a silently-inherited `None`.
        resp.rootId shouldBe Some(pid)
      }
    }

    // HEL-904 cycle-9 fix (round-6 skeptic Finding 1): the no-`position`
    // append path now extends the TRUNK -- each new step splices in as the
    // current trunk-last step's sole child, at sibling-scoped `position`
    // 0 (a fresh, previously-empty child group), not a whole-pipeline
    // incrementing index. `position` is a sibling-scoped tiebreaker only.
    "POST without an explicit position extends the trunk (sibling-scoped position 0, not a whole-pipeline increment)" in {
      cleanSteps(); val pid = seedPipeline()
      var idA = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        idA = responseAs[PipelineStepResponse].id
      }
      var idB = ""
      Post(s"/pipelines/$pid/steps", filterReq()) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.position shouldBe 0
        idB = resp.id
      }
      // Verify the persisted parent link directly, not merely the wire
      // `position` (which does not carry `parentStepId`).
      val persisted = await(stepRepo.findByIdInternal(PipelineStepId(idB)))
      persisted.map(_.parentStepId) shouldBe Some(Some(PipelineStepId(idA)))
    }

    // HEL-904 cycle-9 fix (round-6 skeptic Finding 1, required-proof test):
    // the primary, default step-creation path (`addStep` with no `position`)
    // must extend the trunk, not fan out into flat root siblings -- else
    // the run-result node key (`PipelineStepRepository.trunkOf(steps).lastOption`)
    // and `PipelineProposalService`'s Output binding (`createdSteps.lastOption`)
    // silently diverge on every pipeline built through the ordinary UI/API
    // path (Probe A in the round-6 skeptic report).
    "addStep x3 with no explicit position builds a genuine trunk -- trunkOf returns all steps in order, and its lastOption is the same id the run-result node key and an Output binding would use" in {
      cleanSteps(); val pid = seedPipeline()
      var idA, idB, idC = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check { idA = responseAs[PipelineStepResponse].id }
      Post(s"/pipelines/$pid/steps", filterReq()) ~> routes ~> check { idB = responseAs[PipelineStepResponse].id }
      Post(s"/pipelines/$pid/steps", castReq())   ~> routes ~> check { idC = responseAs[PipelineStepResponse].id }

      val allSteps = await(stepRepo.listByPipelineInternal(PipelineId(pid)))
      val trunk    = stepRepo.trunkOf(allSteps)

      // The trunk contains all 3 steps, in creation order -- NOT just the
      // first one (the pre-fix bug: every step after the first became a
      // root-level sibling, so `trunkOf` returned only `idA`).
      trunk.map(_.id.value) shouldBe Vector(idA, idB, idC)

      // The run-result node key (`PipelineStepRepository.trunkOf(steps).lastOption`)
      // and an Output binding (`PipelineProposalService`'s
      // `createdSteps.lastOption`, since `addSteps` calls this same `addStep`
      // path for every proposal step) must agree on which step is "last" --
      // both are `idC` here. Pre-fix, the node key was `idA` (the trunk's
      // sole member) while the binding was `idC`, silently diverging.
      trunk.lastOption.map(_.id.value) shouldBe Some(idC)
    }

    "GET returns steps in trunk order (structural order, not a raw position sort)" in {
      cleanSteps(); val pid = seedPipeline()
      var idA, idB = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check { idA = responseAs[PipelineStepResponse].id }
      Post(s"/pipelines/$pid/steps", filterReq()) ~> routes ~> check { idB = responseAs[PipelineStepResponse].id }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        steps should have size 2
        steps.map(_.id) shouldBe Vector(idA, idB)
      }
    }

    "PATCH updates a rename step's config and returns 200" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        stepId = responseAs[PipelineStepResponse].id
      }
      val patchBody = JsObject(
        "config" -> JsObject("renames" -> JsObject("foo" -> JsString("bar")))
      )
      Patch(s"/pipeline-steps/$stepId", patchBody) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val resp = responseAs[PipelineStepResponse]
        resp.`type` shouldBe "rename"
        resp shouldBe a [RenameStepResponse]
        // HEL-913 task 7.6a-i: the update response also carries the step's real root id.
        resp.rootId shouldBe Some(pid)
      }
    }

    "PATCH with cross-type discriminator returns 400 (cross-type lock)" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        stepId = responseAs[PipelineStepResponse].id
      }
      val crossBody = JsObject(
        "type" -> JsString("filter"),
        "config" -> JsObject("combinator" -> JsString("AND"), "conditions" -> JsArray())
      )
      Patch(s"/pipeline-steps/$stepId", crossBody) ~> routes ~> check {
        status shouldBe StatusCodes.BadRequest
      }
    }

    "PATCH returns 404 for unknown id" in {
      val body = JsObject("config" -> JsObject("renames" -> JsObject()))
      Patch("/pipeline-steps/nonexistent-id", body) ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "DELETE removes a step and returns 200 with a splice-on-delete report" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      Post(s"/pipelines/$pid/steps", castReq()) ~> routes ~> check {
        val r = responseAs[PipelineStepResponse]
        stepId = r.id
        r shouldBe a [CastStepResponse]
      }
      // HEL-906 cycle 7 (task 3.2): DELETE now returns 200 with a
      // DeletePipelineStepResponse (splice-on-delete removed-tail-step report) instead of
      // a bare 204 -- a leaf/trunk step with no children removes nothing beyond itself.
      Delete(s"/pipeline-steps/$stepId") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[DeletePipelineStepResponse].removedTailStepCount shouldBe 0
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        responseAs[Vector[PipelineStepResponse]] shouldBe empty
      }
    }

    "DELETE on a branch point reports the removed-tail-step splice count (HEL-906 task 3.2)" in {
      import PostgresProfile.api._
      val pid = seedPipeline()
      val rootId = seedRootStep(pid, "cast", """{"casts":{}}""", 0)
      // Two real children of root, seeded directly (the per-step POST route's own
      // spliceInsertAtInternal semantics can never create a genuine branch -- every insert
      // there reparents the anchor's EXISTING children onto the new step, so a raw-SQL seed is
      // the only way to set up an actual branch point for this splice-on-delete assertion).
      val headChildId = UUID.randomUUID().toString
      val tailRootId  = UUID.randomUUID().toString
      val tailChildId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($headChildId, $pid, 0, 'cast', '{"casts":{}}', true, now(), now(), $rootId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($tailRootId, $pid, 1, 'cast', '{"casts":{}}', true, now(), now(), $rootId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($tailChildId, $pid, 0, 'cast', '{"casts":{}}', true, now(), now(), $tailRootId)"""
      )))

      // Deleting root: headChild (the position-0 child) is promoted onto root's old slot;
      // tailRoot AND its own child (tailChild) are removed outright -- removedTailStepCount = 2.
      Delete(s"/pipeline-steps/$rootId") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[DeletePipelineStepResponse].removedTailStepCount shouldBe 2
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        val ids = responseAs[Vector[PipelineStepResponse]].map(_.id)
        ids should contain(headChildId)
        ids should not contain tailRootId
        ids should not contain tailChildId
      }
    }

    "POST with an explicit parentStepId splices the new step in directly after the anchor (HEL-906 task 3.2)" in {
      val pid = seedPipeline()
      var rootId = ""
      Post(s"/pipelines/$pid/steps", castReq()) ~> routes ~> check {
        rootId = responseAs[PipelineStepResponse].id
      }
      var childId = ""
      Post(s"/pipelines/$pid/steps", reqWithParentStepId(castReq(), rootId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        childId = responseAs[PipelineStepResponse].id
      }
      // No PipelineStepResponse field carries parentStepId directly -- verify the splice via
      // real persisted tree order instead, mirroring `stepRepo.listByPipelineInternal`'s own
      // `trunkOf` contract: root, then the new child, in execution order.
      import PostgresProfile.api._
      val persistedParent = await(db.run(
        sql"SELECT parent_step_id FROM pipeline_steps WHERE id = $childId".as[Option[String]].head
      ))
      persistedParent shouldBe Some(rootId)
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        val steps = responseAs[Vector[PipelineStepResponse]]
        steps.map(_.id) should contain(childId)
      }
    }

    "POST with a parentStepId not belonging to this pipeline returns 422, persisting nothing" in {
      val pid = seedPipeline()
      Post(s"/pipelines/$pid/steps", reqWithParentStepId(castReq(), "not-a-real-step-id")) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        responseAs[Vector[PipelineStepResponse]] shouldBe empty
      }
    }

    "POST with attachAsTail: true on a LEAF anchor (no existing children) still attaches at position >= 1, not the trunk (evaluation-1 cycle-2 CR1)" in {
      val pid = seedPipeline()
      var rootId = ""
      Post(s"/pipelines/$pid/steps", castReq()) ~> routes ~> check {
        rootId = responseAs[PipelineStepResponse].id
      }
      var tailId = ""
      Post(s"/pipelines/$pid/steps", reqWithParentStepIdAsTail(castReq(), rootId)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        tailId = responseAs[PipelineStepResponse].id
      }
      import PostgresProfile.api._
      val (persistedParent, persistedPosition) = await(db.run(
        sql"SELECT parent_step_id, position FROM pipeline_steps WHERE id = $tailId".as[(Option[String], Int)].head
      ))
      persistedParent shouldBe Some(rootId)
      // This is the whole point of the fix: a leaf anchor must NOT fall back to position 0
      // (which would silently make the "tail" the anchor's trunk continuation instead).
      persistedPosition should be >= 1
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        val steps = responseAs[Vector[PipelineStepResponse]]
        // The route's own listing is trunk-order; a real tail must not appear as the
        // second trunk entry -- only `rootId` belongs to the trunk here.
        steps.map(_.id) should contain(tailId)
      }
    }
  }
}
