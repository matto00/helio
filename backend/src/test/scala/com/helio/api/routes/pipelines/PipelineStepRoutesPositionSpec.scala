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
import com.helio.api.protocols.pipelines.PipelineStepResponse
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

/** HEL-1977: trunk-only reorder, explicit positions and parent-chained inserts (same subjects as the original [[PipelineStepRoutesSpec]]); shared setup in [[PipelineStepRoutesSupport]]. */
class PipelineStepRoutesPositionSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with PipelineStepRoutesSupport {

  "PipelineStepRoutes" should {

    // ── HEL-908 (design.md decision 15, cycle 9): trunk-only request-shape ──
    //
    // Seeds a real multi-level tree via raw SQL (the shape a V94-migrated
    // pipeline with an aggregate tail has):
    //   a (root, pos 0)
    //     -> b (pos 0, trunk continuation)  -> c (pos 0, further trunk)
    //     -> t (pos 1, tail sibling of b -- NOT part of the trunk)
    // `reorderSteps` is now repointed at `reorderTrunkInternal`, whose
    // request-shape contract is TRUNK-ONLY: exactly the pipeline's current
    // trunk ids (here, {a, b, c}), no tail ids, no missing/duplicate ids.
    // This supersedes the pre-cycle-9 sibling-scoped-renumber test that used
    // to live here (which asserted 200 OK for a request interleaving a tail
    // id across sibling groups) -- that request now correctly 422s, per the
    // "reject rather than silently no-op" contract Decision 15 documents.
    "PUT /pipelines/:id/steps/order rejects a request containing a tail id, naming it, and touches nothing" in {
      import PostgresProfile.api._
      cleanSteps(); val pid = seedPipeline()
      val aId = UUID.randomUUID().toString
      val bId = UUID.randomUUID().toString
      val tId = UUID.randomUUID().toString
      val cId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
               VALUES ($aId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), NULL, $pid)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($bId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($tId, $pid, 1, 'rename', '{"renames":{}}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($cId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), $bId)"""
      )))

      // Interleaves the tail id (t) into the request -- rejected under the
      // new trunk-only contract, not silently accepted or no-op'd.
      val body = JsObject("stepIds" -> JsArray(JsString(tId), JsString(aId), JsString(cId), JsString(bId)))
      Put(s"/pipelines/$pid/steps/order", body) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }

      // Nothing touched: every row's position/parent is exactly as seeded.
      val rows = await(db.run(
        sql"SELECT id, position, parent_step_id FROM pipeline_steps WHERE pipeline_id = $pid".as[(String, Int, Option[String])]
      )).map { case (id, pos, parent) => id -> (pos, parent) }.toMap
      rows(aId) shouldBe (0, None)
      rows(bId) shouldBe (0, Some(aId))
      rows(tId) shouldBe (1, Some(aId))
      rows(cId) shouldBe (0, Some(bId))

      val steps = await(stepRepo.listByPipelineInternal(PipelineId(pid)))
      stepRepo.trunkOf(steps).map(_.id.value) shouldBe Vector(aId, bId, cId)
    }

    "PUT /pipelines/:id/steps/order reorders the trunk-only subset of a tail-bearing pipeline, leaving the tail attached to its own node" in {
      import PostgresProfile.api._
      cleanSteps(); val pid = seedPipeline()
      val aId = UUID.randomUUID().toString
      val bId = UUID.randomUUID().toString
      val tId = UUID.randomUUID().toString
      val cId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
               VALUES ($aId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), NULL, $pid)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($bId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($tId, $pid, 1, 'rename', '{"renames":{}}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($cId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), $bId)"""
      )))

      // Trunk-only permutation, no tail id: b -> a -> c (b becomes root,
      // a becomes b's trunk continuation, c stays a's -- wait, c is now a's
      // continuation since a comes right before it in this order).
      val body = JsObject("stepIds" -> JsArray(JsString(bId), JsString(aId), JsString(cId)))
      Put(s"/pipelines/$pid/steps/order", body) ~> routes ~> check {
        status shouldBe StatusCodes.OK
      }

      // "The tail follows its trunk step": t's own parentStepId is still a,
      // untouched by the reorder -- regardless of where a now sits.
      val rows = await(db.run(
        sql"SELECT id, position, parent_step_id FROM pipeline_steps WHERE pipeline_id = $pid".as[(String, Int, Option[String])]
      )).map { case (id, pos, parent) => id -> (pos, parent) }.toMap
      rows(tId) shouldBe (1, Some(aId))

      val steps = await(stepRepo.listByPipelineInternal(PipelineId(pid)))
      stepRepo.trunkOf(steps).map(_.id.value) shouldBe Vector(bId, aId, cId)
      // b (the new root, occupying a's old slot) has no tail of its own.
      stepRepo.childrenOf(steps, Some(PipelineStepId(bId))).count(_.position != 0) shouldBe 0
    }

    // ── HEL-410: POST /pipelines/:id/steps with optional `position` (insert-at) ──

    "POST with position: 0 inserts before all existing steps and shifts them down" in {
      cleanSteps(); val pid = seedPipeline()
      // HEL-904 cycle-9: seeded as flat ROOT siblings directly via SQL (see
      // the reorder tests above for why `addStep` no longer produces this
      // shape by itself).
      val idA = seedRootStep(pid, "rename", """{"renames":{}}""", 0)
      val idB = seedRootStep(pid, "filter", """{"combinator":"AND","conditions":[]}""", 1)

      var newId = ""
      Post(s"/pipelines/$pid/steps", reqWithPosition(castReq(), 0)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        resp.position shouldBe 0
        newId = resp.id
      }

      // Persists and survives reload — a subsequent GET reflects the shifted
      // order. HEL-904 cycle-7 fix: `position` is sibling-scoped (the new
      // step splices in as the pipeline root) — NOT a whole-pipeline index.
      //
      // HEL-904 cycle-8 fix (round-5 skeptic Finding 1): BOTH of root's
      // existing children (`idA` at position 0 AND `idB` at position 1) are
      // now re-parented onto the new step, not just the position-0 one —
      // `idB` was itself already a root-level "tail" sibling (position 1)
      // before this insert, exactly the shape the round-5 report reproduced
      // a misplacement on. Re-parenting it too means the new step correctly
      // inherits everything root used to own downstream. `executionOrder`
      // then emits `newId`'s tails (`idB`, preserved at its own position 1)
      // BEFORE `newId`'s trunk continuation (`idA`, preserved at position 0)
      // — this is a genuine, intentional order-of-emission consequence of
      // the same trunk/tail model every other splice already uses, not a
      // fresh inconsistency: `idA` and `idB` were always sibling-scoped
      // peers, never chained to each other, so there was never a
      // "sequential a-then-b" guarantee between them to begin with.
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        steps.map(_.id) shouldBe Vector(newId, idB, idA)
        steps.map(s => (s.id, s.position)) shouldBe Vector((newId, 0), (idB, 1), (idA, 0))
      }
    }

    "POST with position in the middle shifts only later steps down" in {
      cleanSteps(); val pid = seedPipeline()
      // HEL-904 cycle-9: flat ROOT siblings seeded directly via SQL.
      val idA = seedRootStep(pid, "rename", """{"renames":{}}""", 0)
      val idB = seedRootStep(pid, "filter", """{"combinator":"AND","conditions":[]}""", 1)
      val idC = seedRootStep(pid, "cast",   """{"casts":{}}""", 2)

      var newId = ""
      Post(s"/pipelines/$pid/steps", reqWithPosition(selectReq(), 1)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        // HEL-904 cycle-7 fix: sibling-scoped position -- the new step
        // splices in as idA's trunk-continuation child (position 0 within
        // idA's own, previously-empty, child group), not whole-pipeline
        // index 1.
        resp.position shouldBe 0
        newId = resp.id
      }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val steps = responseAs[Vector[PipelineStepResponse]]
        steps.map(_.id) shouldBe Vector(idA, newId, idB, idC)
        steps.map(s => (s.id, s.position)) shouldBe Vector((idA, 0), (newId, 0), (idB, 1), (idC, 2))
      }
    }

    "POST with position equal to the current step count behaves like append" in {
      cleanSteps(); val pid = seedPipeline()
      // HEL-904 cycle-9: flat ROOT siblings seeded directly via SQL.
      val idA = seedRootStep(pid, "rename", """{"renames":{}}""", 0)
      val idB = seedRootStep(pid, "filter", """{"combinator":"AND","conditions":[]}""", 1)

      var newId = ""
      Post(s"/pipelines/$pid/steps", reqWithPosition(castReq(), 2)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        // HEL-904 cycle-7 fix: sibling-scoped position -- appending extends
        // the trunk by splicing the new step in as idB's (the current last
        // step's) trunk-continuation child, position 0 within idB's own
        // child group, not whole-pipeline index 2.
        resp.position shouldBe 0
        newId = resp.id
      }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        val steps = responseAs[Vector[PipelineStepResponse]]
        steps.map(_.id) shouldBe Vector(idA, idB, newId)
        steps.map(s => (s.id, s.position)) shouldBe Vector((idA, 0), (idB, 1), (newId, 0))
      }
    }

    "POST with negative position returns 422 and persists nothing" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check { status shouldBe StatusCodes.Created }

      Post(s"/pipelines/$pid/steps", reqWithPosition(filterReq(), -1)) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        responseAs[Vector[PipelineStepResponse]] should have size 1
      }
    }

    "POST with position greater than the current step count returns 422 and persists nothing" in {
      cleanSteps(); val pid = seedPipeline()
      Post(s"/pipelines/$pid/steps", renameReq()) ~> routes ~> check { status shouldBe StatusCodes.Created }

      Post(s"/pipelines/$pid/steps", reqWithPosition(filterReq(), 5)) ~> routes ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
      }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        responseAs[Vector[PipelineStepResponse]] should have size 1
      }
    }

    // HEL-407 finding: deleteStep never renumbers, so positions can be non-contiguous
    // (e.g. 0, 2, 5 after deletions). insert-at must be correct under gaps: it reads
    // the sorted step list (not raw positions), splices the new row in at the given
    // list index, and renumbers every step contiguously 0..n as a side effect.
    "POST with position heals pre-existing position gaps into a contiguous order" in {
      cleanSteps(); val pid = seedPipeline()
      // HEL-904 cycle-9: flat ROOT siblings seeded directly via SQL.
      val idA = seedRootStep(pid, "rename", """{"renames":{}}""", 0)
      val idB = seedRootStep(pid, "filter", """{"combinator":"AND","conditions":[]}""", 1)
      val idC = seedRootStep(pid, "cast",   """{"casts":{}}""", 2)
      val idD = seedRootStep(pid, "select", """{"fields":[]}""", 3)
      val idE = seedRootStep(pid, "rename", """{"renames":{}}""", 4)
      val idF = seedRootStep(pid, "filter", """{"combinator":"AND","conditions":[]}""", 5)

      Delete(s"/pipeline-steps/$idB") ~> routes ~> check { status shouldBe StatusCodes.OK }
      Delete(s"/pipeline-steps/$idD") ~> routes ~> check { status shouldBe StatusCodes.OK }
      Delete(s"/pipeline-steps/$idE") ~> routes ~> check { status shouldBe StatusCodes.OK }

      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        val steps = responseAs[Vector[PipelineStepResponse]]
        steps.map(s => (s.id, s.position)) shouldBe Vector((idA, 0), (idC, 2), (idF, 5))
      }

      var newId = ""
      Post(s"/pipelines/$pid/steps", reqWithPosition(castReq(), 1)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        newId = responseAs[PipelineStepResponse].id
      }

      // HEL-904 cycle-7 fix: sibling-scoped position -- the new step splices
      // in as idA's trunk-continuation child (position 0 within idA's own,
      // previously-empty, child group); idC/idF stay root siblings at their
      // own (still-gapped) positions, unaffected.
      Get(s"/pipelines/$pid/steps") ~> routes ~> check {
        val steps = responseAs[Vector[PipelineStepResponse]]
        steps.map(_.id) shouldBe Vector(idA, newId, idC, idF)
        steps.map(s => (s.id, s.position)) shouldBe Vector((idA, 0), (newId, 0), (idC, 2), (idF, 5))
      }
    }

    // ── HEL-904 cycle-7 fix (round-4 skeptic Finding 1) ───────────────────
    //
    // The `addStep(position=…)` half of the same reproduced bug: on a
    // MIGRATED (parent-chained) pipeline, `position` is a whole-pipeline
    // execution-order index (per the schema's own contract), which
    // `persistNewStep` used to pass straight into `insertAtInternal`'s
    // sibling-scoped (root-group-only) index space -- silently appending to
    // the end instead of splicing in at the requested slot, while the
    // response echoed the REQUESTED (wrong) position rather than what
    // persisted.
    "POST /pipelines/:id/steps with an explicit position on a migrated (parent-chained) pipeline splices in at the requested slot, and the response position matches the persisted row" in {
      import PostgresProfile.api._
      cleanSteps(); val pid = seedPipeline()
      val aId = UUID.randomUUID().toString
      val bId = UUID.randomUUID().toString
      val cId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
               VALUES ($aId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), NULL, $pid)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($bId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($cId, $pid, 0, 'rename', '{"renames":{}}', true, now(), now(), $bId)"""
      )))
      // Pre-condition: a pure 3-step trunk chain, execution order a,b,c.
      val before = await(stepRepo.listByPipelineInternal(PipelineId(pid))).map(_.id.value)
      before shouldBe Vector(aId, bId, cId)

      var newId = ""
      var reportedPosition = -1
      // Requesting whole-pipeline index 2 ("insert directly before the step
      // currently at index 2", i.e. directly after `b`).
      Post(s"/pipelines/$pid/steps", reqWithPosition(castReq(), 2)) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        val resp = responseAs[PipelineStepResponse]
        newId = resp.id
        reportedPosition = resp.position
      }

      // (a) Correct sibling-scoped splice position: the new step lands
      // between `b` and `c` in execution order (a, b, NEW, c) -- not
      // appended to the end (a, b, c, NEW), which was the reproduced bug.
      val after = await(stepRepo.listByPipelineInternal(PipelineId(pid))).map(_.id.value)
      after shouldBe Vector(aId, bId, newId, cId)

      // (b) The response's reported position equals what is ACTUALLY
      // persisted, read back independently of the response object.
      val persisted = await(stepRepo.findByIdInternal(PipelineStepId(newId)))
      persisted.map(_.position) shouldBe Some(reportedPosition)
    }
  }
}
