package com.helio.api.routes.pipelines

import com.helio.testsupport.UserSeeding
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.{PipelineId, PipelineStepId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.api._
import com.helio.api.protocols.pipelines.{PipelineStepResponse, RenameStepResponse}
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

/** HEL-1977: the enabled flag, duplicate and the typed-config 422s (same subjects as the original [[PipelineStepRoutesSpec]]); shared setup in [[PipelineStepRoutesSupport]]. */
class PipelineStepRoutesEnabledDuplicateSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineStepRoutesSupport {

  "PipelineStepRoutes" should {

    "POST without enabled creates an enabled step" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[PipelineStepResponse].enabled shouldBe true
      }
    }

    "POST with enabled: false creates a disabled step" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/$pid/steps", reqWithEnabled(renameReq(), enabled = false)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[PipelineStepResponse].enabled shouldBe false
      }
    }

    "PATCH enabled toggles and round-trips across a re-GET" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        stepId = responseAs[PipelineStepResponse].id
      }

      Patch(s"/pipeline-steps/$stepId", JsObject("enabled" -> JsBoolean(false))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PipelineStepResponse].enabled shouldBe false
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        responseAs[Vector[PipelineStepResponse]].head.enabled shouldBe false
      }

      Patch(s"/pipeline-steps/$stepId", JsObject("enabled" -> JsBoolean(true))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PipelineStepResponse].enabled shouldBe true
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        responseAs[Vector[PipelineStepResponse]].head.enabled shouldBe true
      }
    }

    "PATCH config only leaves enabled unchanged" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      Post(s"/pipelines/$pid/steps", reqWithEnabled(renameReq(), enabled = false)) ~> routes ~> check {
        stepId = responseAs[PipelineStepResponse].id
      }
      val patchBody = JsObject("config" -> JsObject("renames" -> JsObject("foo" -> JsString("bar"))))
      Patch(s"/pipeline-steps/$stepId", patchBody) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[PipelineStepResponse].enabled shouldBe false
      }
    }


    "POST /pipeline-steps/:id/duplicate clones the step directly after the original" in {
      cleanSteps(); val pid = seedPipeline()
      // HEL-904 cycle-9: flat ROOT siblings seeded directly via SQL.
      val idA = seedRootStep(pid, "rename", """{"renames":{}}""", 0)
      val idB = seedRootStep(pid, "filter", """{"combinator":"AND","conditions":[]}""", 1)

      var cloneId = ""
      Post(s"/pipeline-steps/$idA/duplicate") ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.`type` shouldBe "rename"
        resp.enabled shouldBe true
        // HEL-904 cycle-7 fix: sibling-scoped position -- the clone splices
        // in as idA's trunk-continuation child (position 0 within idA's own,
        // previously-empty, child group), not whole-pipeline index 1. This
        // is the exact "response position doesn't match the persisted row"
        // regression round-4 skeptic Finding 1 flagged: the response MUST
        // report what actually persisted, verified independently below.
        resp.position shouldBe 0
        cloneId = resp.id
        cloneId should not be idA
        // HEL-913 task 7.6a-i: the duplicate response also carries the clone's real root id.
        resp.rootId shouldBe Some(pid)
      }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        val steps = responseAs[Vector[PipelineStepResponse]]
        // Order: the clone lands directly after the original (not appended
        // to the end, which was round-4 skeptic Finding 1's reproduced bug).
        steps.map(_.id) shouldBe Vector(idA, cloneId, idB)
        steps.map(_.position) shouldBe Vector(0, 0, 1)
      }

      // Read the row back independently of the create response, per the
      // coordinator's explicit two-part test requirement: (a) correct
      // sibling-scoped splice position [asserted above via the ordered GET],
      // (b) the response's reported position equals what is ACTUALLY
      // persisted, read back via a separate repository call rather than
      // trusting the create response's own echo.
      val persisted = await(stepRepo.findByIdInternal(PipelineStepId(cloneId)))
      persisted.map(_.position) shouldBe Some(0)
    }

    // ── HEL-904 cycle-7 fix (round-4 skeptic Finding 1) ───────────────────
    //
    // Reproduces the reported bug on a MIGRATED (parent-chained) pipeline
    // shape -- a real `parent_step_id` chain seeded directly via SQL, NOT
    // built through the API (which only ever produces flat root siblings
    // today, ordinary sibling group == whole pipeline, the exact reason the
    // pre-existing flat-pipeline coverage above never caught this). Before
    // the fix, `duplicateStep` computed a whole-pipeline `executionOrder`
    // index and passed it straight to `insertAtInternal`'s sibling-scoped
    // (root-group-only) index space, silently appending the clone to the
    // very end instead of splicing it in after the original, while the
    // response still echoed the REQUESTED (wrong) position.
    "POST /pipeline-steps/:id/duplicate on a migrated (parent-chained) pipeline splices the clone directly after the original, and the response position matches the persisted row" in {
      import PostgresProfile.api._
      cleanSteps(); val pid = seedPipeline()
      val aId = UUID.randomUUID().toString
      val bId = UUID.randomUUID().toString
      val cId = UUID.randomUUID().toString
      val dId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
               VALUES ($aId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), NULL, $pid)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($bId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($cId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), $bId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($dId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), $cId)"""
      )))
      // Pre-condition: a pure 4-step trunk chain, execution order a,b,c,d.
      val before = await(stepRepo.listByPipelineInternal(PipelineId(pid))).map(_.id.value)
      before shouldBe Vector(aId, bId, cId, dId)

      var cloneId = ""
      var reportedPosition = -1
      Post(s"/pipeline-steps/$bId/duplicate") ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        cloneId = resp.id
        reportedPosition = resp.position
      }

      // (a) Correct sibling-scoped splice position: the clone lands directly
      // after `b` in execution order (a, b, CLONE, c, d) -- not appended to
      // the end (a, b, c, d, CLONE), which was the reproduced bug.
      val after = await(stepRepo.listByPipelineInternal(PipelineId(pid))).map(_.id.value)
      after shouldBe Vector(aId, bId, cloneId, cId, dId)

      // (b) The response's reported position equals what is ACTUALLY
      // persisted, read back independently of the response object (never
      // trusting the create response's own echo).
      val persisted = await(stepRepo.findByIdInternal(PipelineStepId(cloneId)))
      persisted.map(_.position) shouldBe Some(reportedPosition)
    }

    "POST /pipeline-steps/:id/duplicate on a migrated (parent-chained) pipeline WITH a tail-bearing anchor splices the clone directly after the original, before the pre-existing tail (HEL-904 cycle-8, round-5 skeptic Finding 1)" in {
      // Shape: trunk a -> b (b is the trunk-last step, NO position-0 child),
      // plus a `position = 1` child of b -- exactly what V94 produces for a
      // trunk step whose migrated aggregate tail is its only child. The
      // round-5 report proved the pure-chain tests above (a->b->c->d, no
      // tails) provably cannot catch this class of defect.
      import PostgresProfile.api._
      cleanSteps(); val pid = seedPipeline()
      val aId = UUID.randomUUID().toString
      val bId = UUID.randomUUID().toString
      val tailId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
               VALUES ($aId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), NULL, $pid)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($bId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($tailId, $pid, 1, 'rename', '{"renames":{}}', true, now(), now(), $bId)"""
      )))
      val before = await(stepRepo.listByPipelineInternal(PipelineId(pid))).map(_.id.value)
      before shouldBe Vector(aId, bId, tailId)

      var cloneId = ""
      Post(s"/pipeline-steps/$bId/duplicate") ~> routes ~> check {
        status shouldBe StatusCodes.Created
        cloneId = responseAs[PipelineStepResponse].id
      }

      // The clone lands directly after `b`, BEFORE the pre-existing tail
      // (a, b, CLONE, tail) -- not after it (a, b, tail, CLONE), which is
      // the exact misplacement the round-5 report reproduced on 3 real
      // migrated pipelines.
      val after = await(stepRepo.listByPipelineInternal(PipelineId(pid))).map(_.id.value)
      after shouldBe Vector(aId, bId, cloneId, tailId)

      // The tail is now the clone's child, not `b`'s -- `b` has exactly one
      // child (the clone).
      val allSteps = await(stepRepo.listByPipelineInternal(PipelineId(pid)))
      stepRepo.childrenOf(allSteps, Some(PipelineStepId(bId))).map(_.id.value) shouldBe Vector(cloneId)
    }

    "POST /pipeline-steps/:id/duplicate on a disabled step yields a disabled clone" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      Post(s"/pipelines/$pid/steps", reqWithEnabled(renameReq(), enabled = false)) ~> routes ~> check {
        stepId = responseAs[PipelineStepResponse].id
      }

      Post(s"/pipeline-steps/$stepId/duplicate") ~> routes ~> check {
        status shouldBe StatusCodes.Created
        responseAs[PipelineStepResponse].enabled shouldBe false
      }
    }

    "POST /pipeline-steps/:id/duplicate preserves the original's config" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      val patchedConfig = JsObject("renames" -> JsObject("foo" -> JsString("bar")))
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        stepId = responseAs[PipelineStepResponse].id
      }
      Patch(s"/pipeline-steps/$stepId", JsObject("config" -> patchedConfig)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }

      Post(s"/pipeline-steps/$stepId/duplicate") ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val clone = responseAs[PipelineStepResponse].asInstanceOf[RenameStepResponse]
        clone.config.renames shouldBe Map("foo" -> "bar")
      }
    }

    "POST /pipeline-steps/:id/duplicate returns 404 for an unknown step id" in {
      Post("/pipeline-steps/nonexistent-id/duplicate") ~> routes ~> check {
        status shouldBe StatusCodes.NotFound
      }
    }

    "POST /pipeline-steps/:id/duplicate returns 403 for a viewer grantee" in {
      cleanSteps(); val pid = seedPipeline()
      var stepId = ""
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check {
        stepId = responseAs[PipelineStepResponse].id
      }
      grantViewer(pid)

      Post(s"/pipeline-steps/$stepId/duplicate") ~> routesFor(viewerUser) ~> check {
        status shouldBe StatusCodes.Forbidden
      }
    }

    // ── HEL-860: reject mistyped cast/rename config (AC1, AC2, AC5) ─────────

    "POST /pipelines/:id/steps returns 422 for a list-shaped casts config and creates no step (4.1)" in {
      cleanSteps(); val pid = seedPipeline()
      val badReq = JsObject(
        "type"   -> JsString("cast"),
        "config" -> JsObject("casts" -> JsArray(JsObject("field" -> JsString("stats.adp_ppr"), "to" -> JsString("float"))))
      )
      Post(s"/pipelines/$pid/steps", badReq) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val msg = responseAs[ErrorResponse].message
        msg should include("casts")
        msg should include("object mapping field name to type name")
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[Vector[PipelineStepResponse]] shouldBe empty
      }
    }

    "POST /pipelines/:id/steps returns 422 for a casts object with non-string values and creates no step (4.2)" in {
      cleanSteps(); val pid = seedPipeline()
      val badReq = JsObject(
        "type"   -> JsString("cast"),
        "config" -> JsObject("casts" -> JsObject("amount" -> JsNumber(1)))
      )
      Post(s"/pipelines/$pid/steps", badReq) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val msg = responseAs[ErrorResponse].message
        msg should include("casts")
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[Vector[PipelineStepResponse]] shouldBe empty
      }
    }

    "POST /pipelines/:id/steps returns 422 for a list-shaped renames config and creates no step (4.3)" in {
      cleanSteps(); val pid = seedPipeline()
      val badReq = JsObject(
        "type"   -> JsString("rename"),
        "config" -> JsObject("renames" -> JsArray(JsString("order_id")))
      )
      Post(s"/pipelines/$pid/steps", badReq) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val msg = responseAs[ErrorResponse].message
        msg should include("renames")
        // evaluation-1.md CR-1: `renames` is a from-field-name -> to-field-name
        // map, NOT a field -> type map — the two kinds must NOT share wording.
        // A caller following "type name" guidance for `renames` would send
        // {"renames":{"amount":"double"}}, which this validator ACCEPTS and
        // which silently renames the column `amount` to the string "double"
        // — the exact green-run/wrong-result shape this ticket exists to
        // prevent, now reachable through the rejection message itself.
        msg should include("from-field-name to to-field-name")
        msg should not include "type name"
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[Vector[PipelineStepResponse]] shouldBe empty
      }
    }

    // ── HEL-888: reject a statically unparseable compute expression on write ──

    // PROOF (task 2.2). Run on unmodified `main`: 200s and stores the step —
    // the production defect (measured on v0.7.6). Uses the real step-create
    // route + real Postgres-backed repository, not a direct companion call.
    "POST /pipelines/:id/steps returns 422 for an unparseable compute expression and creates no step" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/$pid/steps", computeReq("value_vs_adp", "stats.adp_ppr - stats.pts_ppr")) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val msg = responseAs[ErrorResponse].message
        msg should include("expression")
        msg should include("Invalid number literal")
      }
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[Vector[PipelineStepResponse]] shouldBe empty
      }
    }
  }
}
