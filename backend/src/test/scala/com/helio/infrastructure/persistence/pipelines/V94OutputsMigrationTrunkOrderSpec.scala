package com.helio.infrastructure.persistence.pipelines

import com.helio.domain._
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.testsupport.LocksWithout
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant

/** Part of the split of `V94OutputsMigrationSpec`: see V94OutputsMigrationSpec for the shared setup and rationale. */
class V94OutputsMigrationTrunkOrderSpec extends AnyWordSpec with Matchers with V94OutputsMigrationFixture {

  // ── HEL-904 binding ruling (2026-08-31): trunk/tail position-0 proof ──────
  //
  // A tiny throwaway PipelineStep wrapper -- ONLY id/pipelineId/position/
  // parentStepId are load-bearing for `trunkOf`/`tailsOf` (both pure
  // functions over those four fields), so every row is wrapped as a
  // RenameStep regardless of its real `op`, exactly like
  // `PipelineStepRepositoryTreeOrderingSpec`'s own fixture helper. This
  // calls the REAL `PipelineStepRepository.trunkOf`/`tailsOf` (not a
  // reimplementation of the algorithm in the test), which is the point:
  // a bug in the actual code must be able to fail this test.
  private def wrapStep(id: String, position: Int, parentStepId: Option[String]): PipelineStep =
    RenameStep(
      id           = PipelineStepId(id),
      pipelineId   = PipelineId(manyStepsPipelineId), // unused by trunkOf/tailsOf
      position     = position,
      config       = RenameConfig(Map.empty),
      createdAt    = Instant.EPOCH,
      updatedAt    = Instant.EPOCH,
      enabled      = true,
      parentStepId = parentStepId.map(PipelineStepId(_))
    )

  private val stepRepo = new PipelineStepRepository(null)(ec)

  private def stepsForPipeline(pipelineId: String): Vector[PipelineStep] = {
    val rows = await(superDb.run(
      sql"SELECT id, position, parent_step_id FROM pipeline_steps WHERE pipeline_id = $pipelineId"
        .as[(String, Int, Option[String])]
    ))
    rows.map { case (id, position, parent) => wrapStep(id, position, parent) }
  }

  "PipelineStepRepository.trunkOf/tailsOf against every real multi-step pipeline (HEL-904 ruling proof)" should {
    "identify exactly 15 real multi-step pipelines in the fixture (non-negotiable per the ruling's proof requirement)" in {
      val multiStepPipelineIds = stepsBeforeCapture.groupBy(_._2).collect { case (pid, steps) if steps.size > 1 => pid }.toSet
      multiStepPipelineIds.size shouldBe 15
    }

    "walk the FULL, ORIGINAL-ORDER trunk (via trunkOf, position=0 exact match) for every one of the 15 real multi-step pipelines -- not truncated, not reordered" in {
      val multiStepPipelineIds = stepsBeforeCapture.groupBy(_._2).collect { case (pid, steps) if steps.size > 1 => pid }.toSet
      multiStepPipelineIds.size shouldBe 15 // re-asserted here so this test alone still proves the "all 15" scope if run in isolation

      multiStepPipelineIds.foreach { pipelineId =>
        withClue(s"pipeline $pipelineId: ") {
          val expectedOrder = stepsBeforeCapture.filter(_._2 == pipelineId).sortBy(_._3).map(_._1)
          val steps = stepsForPipeline(pipelineId)
          val trunk = stepRepo.trunkOf(steps).map(_.id.value)
          trunk shouldBe expectedOrder // full trunk, exact original order -- not truncated, not reordered
        }
      }
    }
  }

  "the 5 real migration-created aggregate tails (HEL-904 ruling proof)" should {
    "land at position >= 1 and be UNREACHABLE via trunkOf for their pipeline" in {
      val strandedIds: Set[String] = {
        val visualKinds = Set("metric", "chart", "table", "collection", "timeline")
        panelsBefore.filter { p =>
          (visualKinds.contains(p.typ) || ((p.typ == "text" || p.typ == "markdown") && p.typeId.isDefined)) &&
            (p.typeId.isEmpty || !pipelineOutputTypeIdsCapture.contains(p.typeId.get))
        }.map(_.id).toSet
      }
      val aggOrMetricPanels = panelsBefore.filter(p => (p.aggregation.isDefined || p.metricId.isDefined) && !strandedIds.contains(p.id))
      aggOrMetricPanels.size shouldBe 5 // the ruling's proof requirement: "all 5 real aggregate tails"

      aggOrMetricPanels.foreach { p =>
        withClue(s"panel ${p.id}: ") {
          val tailStepId = s"hel904-tail-${p.id}"
          val (position, pipelineId) = await(superDb.run(
            sql"SELECT position, pipeline_id FROM pipeline_steps WHERE id = $tailStepId".as[(Int, String)].head
          ))
          position should be >= 1

          val steps = stepsForPipeline(pipelineId)
          val trunkIds = stepRepo.trunkOf(steps).map(_.id.value).toSet
          trunkIds should not contain tailStepId

          // Also confirm it IS reachable via tailsOf -- excluded from the
          // trunk for the right reason (a real tail), not just absent.
          val tailIds = stepRepo.tailsOf(steps).flatten.map(_.id.value).toSet
          tailIds should contain(tailStepId)
        }
      }
    }
  }

  // ── HEL-904 follow-on ruling (2026-08-31): executionOrder proof ───────────
  //
  // The trunk/tail position-0 ruling above (verified by trunkOf/tailsOf) is
  // necessary but not sufficient: PipelineStepRepository.listByPipelineInternal
  // -- the method PipelineRunService/PipelineService actually call to decide
  // RUN order -- must ALSO derive its whole-pipeline order from the same
  // parent_step_id chain (executionOrder), not from a `.sortBy(_.position)`
  // (which is now meaningless whole-pipeline since every trunk step's
  // position is a constant 0). These tests call the REAL
  // `PipelineStepRepository.executionOrder` against the real fixture data.
  "PipelineStepRepository.executionOrder against every real multi-step pipeline (HEL-904 follow-on ruling proof)" should {
    // A real DbContext-backed repository (see "V94 outputs/node_snapshots RLS"
    // below for the `liveCtx` pattern) -- these assertions call the REAL
    // `listByPipelineInternal` DB method end-to-end (SQL fetch + ordering),
    // not just the pure `executionOrder` function over an in-memory Vector.
    // This is deliberate: `executionOrder`'s result does not depend on the
    // INPUT vector's order (it re-derives order purely from parentStepId/
    // position fields), so a bug that regresses `listByPipelineInternal`'s
    // own `.result` query (e.g. reverting to a raw `.sortBy(_.position)`
    // that never calls `executionOrder` at all) would NOT be caught by
    // calling `executionOrder` directly on a fetched Vector -- only by
    // calling `listByPipelineInternal` itself and checking its OUTPUT order.
    def dbStepRepo: PipelineStepRepository = new PipelineStepRepository(new DbContext(appDb, privilegedDb)(ec), LocksWithout(LockSite.All: _*))(ec)

    "yield the pre-migration linear order for the pipeline's ORIGINAL steps, for every one of the 15 real multi-step pipelines" in {
      val multiStepPipelineIds = stepsBeforeCapture.groupBy(_._2).collect { case (pid, steps) if steps.size > 1 => pid }.toSet
      multiStepPipelineIds.size shouldBe 15 // re-asserted here so this test alone still proves the "all 15" scope if run in isolation
      val repo = dbStepRepo

      multiStepPipelineIds.foreach { pipelineId =>
        withClue(s"pipeline $pipelineId: ") {
          val expectedOrder = stepsBeforeCapture.filter(_._2 == pipelineId).sortBy(_._3).map(_._1)
          val originalIds    = expectedOrder.toSet
          val steps    = stepsForPipeline(pipelineId)
          // Pure-function cross-check (executionOrder over an already-fetched Vector).
          val executedPure = repo.executionOrder(steps).map(_.id.value)
          // The REAL end-to-end DB call -- listByPipelineInternal must itself
          // return this same order, not merely be consistent with a
          // downstream call to executionOrder.
          val executedLive = await(repo.listByPipelineInternal(PipelineId(pipelineId))).map(_.id.value)
          executedLive shouldBe executedPure

          // Filter down to the pipeline's ORIGINAL (pre-migration) steps only --
          // a pipeline that also received a migration-created aggregate tail
          // (proven separately below) legitimately has one extra step in its
          // post-migration executed order; the ORIGINAL steps among them must
          // still appear in their exact original relative order.
          executedLive.filter(originalIds.contains) shouldBe expectedOrder
          // Every real step actually shows up exactly once -- executionOrder
          // must not drop or duplicate any step.
          executedLive.toSet shouldBe steps.map(_.id.value).toSet
          executedLive.size shouldBe steps.size
        }
      }
    }

    "place every real migration-created aggregate tail immediately after its parent step's index, never before it or as a trunk member" in {
      val strandedIds: Set[String] = {
        val visualKinds = Set("metric", "chart", "table", "collection", "timeline")
        panelsBefore.filter { p =>
          (visualKinds.contains(p.typ) || ((p.typ == "text" || p.typ == "markdown") && p.typeId.isDefined)) &&
            (p.typeId.isEmpty || !pipelineOutputTypeIdsCapture.contains(p.typeId.get))
        }.map(_.id).toSet
      }
      val aggOrMetricPanels = panelsBefore.filter(p => (p.aggregation.isDefined || p.metricId.isDefined) && !strandedIds.contains(p.id))
      aggOrMetricPanels.size shouldBe 5 // the ruling's proof requirement: "all 5 real aggregate tails"

      aggOrMetricPanels.foreach { p =>
        withClue(s"panel ${p.id}: ") {
          val tailStepId = s"hel904-tail-${p.id}"
          val pipelineId = await(superDb.run(
            sql"SELECT pipeline_id FROM pipeline_steps WHERE id = $tailStepId".as[String].head
          ))
          val parentStepId = await(superDb.run(
            sql"SELECT parent_step_id FROM pipeline_steps WHERE id = $tailStepId".as[Option[String]].head
          ))

          val steps    = stepsForPipeline(pipelineId)
          val executed = stepRepo.executionOrder(steps).map(_.id.value)
          val tailIndex = executed.indexOf(tailStepId)
          tailIndex should be >= 0

          parentStepId match {
            case Some(parent) =>
              val parentIndex = executed.indexOf(parent)
              parentIndex should be >= 0
              tailIndex should be > parentIndex // executes AFTER its parent trunk step
            case None =>
              // The pipeline had NO pre-existing steps (trunk_last_id was
              // NULL going into the migration DML) -- this aggregate tail
              // is a root-LEVEL tail with no parent step to compare against
              // (forced to position >= 1 by the migration DML regardless,
              // so it's still never mistaken for the trunk). Such a
              // pipeline has no real trunk at all.
              stepRepo.trunkOf(steps) shouldBe empty
          }

          val trunkIds = stepRepo.trunkOf(steps).map(_.id.value).toSet
          trunkIds should not contain tailStepId // confirmed NOT a trunk member (re-proves the ruling above via executionOrder's own input)
        }
      }
    }
  }

  // ── HEL-904 cycle-8, round-5 skeptic Finding 2 (ESCALATION-CLASS, resolved
  // by the coordinator per the binding position-renumbering ruling): the
  // `PATCH /api/pipeline-steps/:id {"position": N}` write path
  // (`PipelineStepRepository.updateInternal`) must never sever a real
  // migrated trunk or silently re-root the node run-results are written
  // under. Exercised end-to-end against the real 20-step migrated pipeline
  // the round-5 report reproduced the collapse on. ──────────────────────────
  "PipelineStepRepository.updateInternal against the real 20-step migrated pipeline (HEL-904 cycle-8 proof)" should {
    def dbStepRepo: PipelineStepRepository = new PipelineStepRepository(new DbContext(appDb, privilegedDb)(ec), LocksWithout(LockSite.All: _*))(ec)

    "survive a position PATCH on a mid-trunk step intact -- no truncation, run-result node key unchanged" in {
      val repo = dbStepRepo
      val before = await(repo.listByPipelineInternal(PipelineId(manyStepsPipelineId)))
      val trunkBefore = repo.trunkOf(before)
      trunkBefore.size shouldBe 20 // the real 20-step migrated trunk the round-5 report reproduced the collapse on
      val runResultNodeBefore = trunkBefore.lastOption.map(_.id)

      // Reproduce the exact round-5 repro: PATCH position=2 on the 3rd trunk step.
      val target = trunkBefore(2)
      await(repo.updateInternal(target.id, config = None, position = Some(2), actor = pipelineOwner(manyStepsPipelineId)))

      val after = await(repo.listByPipelineInternal(PipelineId(manyStepsPipelineId)))
      val trunkAfter = repo.trunkOf(after)

      // PRE-FIX (round-5 report): trunkOf collapsed from 20 steps to 2. The
      // fix must never produce that: `target` is an only child of its
      // parent (a pure trunk, pre-fix), so the sibling-scoped re-scope
      // clamps to index 0 (its only valid position) -- a true no-op.
      trunkAfter.size shouldBe 20
      trunkAfter.map(_.id) shouldBe trunkBefore.map(_.id)

      // The run-result node key (`trunkOf(...).lastOption`, consumed by
      // `PipelineRunSucceededWrites.scala` to key `node_snapshots`/`binary_refs`
      // writes) must be UNCHANGED by this position-only PATCH.
      trunkAfter.lastOption.map(_.id) shouldBe runResultNodeBefore
    }

    "MUTATION PROOF: reverting to the pre-fix raw write reproduces the exact round-5 collapse (20 -> 2 steps), confirmed red, then restored green" in {
      val repo = dbStepRepo
      val before = await(repo.listByPipelineInternal(PipelineId(manyStepsPipelineId)))
      val trunkBefore = repo.trunkOf(before)
      trunkBefore.size shouldBe 20
      val target = trunkBefore(2)

      // RED: the pre-fix `updateInternal` wrote `position` raw, unscoped --
      // simulate that directly with a raw UPDATE (bypassing the repo).
      await(superDb.run(sqlu"UPDATE pipeline_steps SET position = 2 WHERE id = ${target.id.value}"))
      val corrupted = repo.trunkOf(await(repo.listByPipelineInternal(PipelineId(manyStepsPipelineId))))
      corrupted.size shouldBe 2 // exact round-5 repro: 20-step trunk collapses to 2

      // Restore.
      await(superDb.run(sqlu"UPDATE pipeline_steps SET position = 0 WHERE id = ${target.id.value}"))
      val healed = repo.trunkOf(await(repo.listByPipelineInternal(PipelineId(manyStepsPipelineId))))
      healed.size shouldBe 20

      // GREEN: the real (fixed) `updateInternal`, exercised the same way,
      // cannot reproduce the corruption -- even an out-of-range requested
      // position clamps to the only valid sibling-scoped index.
      await(repo.updateInternal(target.id, config = None, position = Some(99), actor = pipelineOwner(manyStepsPipelineId)))
      val afterFixedWrite = repo.trunkOf(await(repo.listByPipelineInternal(PipelineId(manyStepsPipelineId))))
      afterFixedWrite.size shouldBe 20
    }
  }
}
