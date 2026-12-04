package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model._
import com.helio.domain.steps.SelectConfig
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile

import java.util.UUID

/** HEL-904 task 1.6/1.7 (DB-backed remainder): sibling-scoped
 *  `insertInternal`/`insertAtInternal`/`reorderInternal` and splice-on-delete
 *  for `deleteInternal`, now that the real `parent_step_id` column exists
 *  (V94, task 2.2). See `PipelineStepRepositoryTreeOrderingSpec` for the
 *  pure-function `trunkOf`/`childrenOf`/`tailsOf` coverage this complements. */
class PipelineStepRepositorySpliceSpec extends AnyWordSpec with Matchers with PipelineStepRepositorySpliceSupport {

  "insertInternal / insertAtInternal (sibling-scoped positions)" should {

    "position root inserts among ONLY the root sibling group, ignoring a branch's positions" in {
      val pid    = seedPipeline()
      val root0  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      // A branch off root0 with its own sibling positions 0, 1 -- must not
      // influence the next ROOT insert's position.
      await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))

      val root1 = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      root1.position shouldBe 1 // second ROOT sibling, unaffected by the 2 branch children also at position 0/1
      root1.parentStepId shouldBe None
    }

    "insertAtInternal splices within one sibling group only, leaving other groups' positions untouched" in {
      val pid   = seedPipeline()
      val root0 = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val branchA = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      val branchB = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      branchA.position shouldBe 0
      branchB.position shouldBe 1

      // Splice a new step at index 1 within root0's children -- should NOT
      // touch root0 itself (a different sibling group: the pipeline root).
      val spliced = await(stepRepo.insertAtInternal(pid, "select", SelectConfig(Vector.empty), index = 1, parentStepId = Some(root0.id)))
      spliced.position shouldBe 1
      spliced.parentStepId shouldBe Some(root0.id)

      val all = await(stepRepo.listByPipelineInternal(pid))
      all.find(_.id == root0.id).get.position shouldBe 0 // untouched
      all.find(_.id == branchA.id).get.position shouldBe 0
      all.find(_.id == spliced.id).get.position shouldBe 1
      all.find(_.id == branchB.id).get.position shouldBe 2 // pushed down by the splice
    }
  }

  "deleteInternal (splice-on-delete)" should {

    "re-parent the position-0 child into the deleted step's slot, preserving the trunk" in {
      val pid   = seedPipeline()
      val root0 = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      // root1 is root0's ONLY child (position-0 -- part of the trunk)
      val root1 = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      // child is root1's ONLY child (the trunk continuation)
      val child = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root1.id), explicitRootId = None))

      val removed = await(stepRepo.deleteInternal(root1.id, actor = pipelineOwnerUser))
      removed shouldBe Some(0) // no tail subtree -- only the head child, which is re-parented, not deleted

      val remaining = await(stepRepo.listByPipelineInternal(pid))
      remaining.map(_.id) should not contain root1.id
      val reparentedChild = remaining.find(_.id == child.id).get
      reparentedChild.parentStepId shouldBe Some(root0.id) // took over root1's former parent slot
      reparentedChild.position shouldBe root1.position // took over root1's former position

      // The trunk is unbroken: root0 -> child (via trunkOf).
      val trunk = stepRepo.trunkOf(remaining)
      trunk.map(_.id) shouldBe Vector(root0.id, reparentedChild.id)
    }

    "delete every OTHER child (a tail) and its full descendant subtree, reporting the removed count" in {
      val pid   = seedPipeline()
      val root0 = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val head  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      val tailRoot  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      val tailChild = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(tailRoot.id), explicitRootId = None))

      val removed = await(stepRepo.deleteInternal(root0.id, actor = pipelineOwnerUser))
      removed shouldBe Some(2) // tailRoot + tailChild, NOT counting root0 itself or the re-parented head

      val remaining = await(stepRepo.listByPipelineInternal(pid))
      remaining.map(_.id) should contain theSameElementsAs Vector(head.id)
      remaining.map(_.id) should not contain tailRoot.id
      remaining.map(_.id) should not contain tailChild.id
      remaining.find(_.id == head.id).get.parentStepId shouldBe None // re-parented to root0's own parent (the pipeline root)
    }

    "return None for a step that does not exist" in {
      val pid = seedPipeline()
      val removed = await(stepRepo.deleteInternal(PipelineStepId(UUID.randomUUID().toString), actor = pipelineOwnerUser))
      removed shouldBe None
      val _ = pid
    }
  }

  // ── HEL-904 cycle-8, round-5 skeptic Finding 1 ────────────────────────────
  //
  // spliceInsertAtInternal must reparent ALL of the anchor's existing
  // children (not just the position-0 trunk continuation) onto the new
  // step, so a tail-bearing anchor's tails end up emitted AFTER the new
  // step in executionOrder, not before it.

  "spliceInsertAtInternal (tail-bearing anchor -- HEL-904 cycle-8 fix)" should {

    "reparent a tail-only anchor's tail onto the new step, so exec order is anchor, new, tail" in {
      // Shape: root0 -> anchor (trunk-last, NO position-0 child) -> tail (position 1, its ONLY child).
      // This is exactly what V94 produces for a trunk step whose migrated
      // aggregate tail is its only child (e.g. "cast->datebucket->sort->limit, tail: aggregate").
      val pid    = seedPipeline()
      val root0  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val anchor = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      // Force the sole child onto a non-zero position -- a real tail, not a trunk continuation
      // (mirrors V94's `GREATEST(..., 1)` tail-attachment DML).
      import PostgresProfile.api._
      val tailId = UUID.randomUUID().toString
      await(db.run(sqlu"""INSERT INTO pipeline_steps
             (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
             VALUES ($tailId, ${pid.value}, 1, 'select', '{"columns":[]}', true, now(), now(), ${anchor.id.value})"""))

      val spliced = await(stepRepo.spliceInsertAtInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(anchor.id), explicitRootId = None, actingUserId = "test-user", actor = pipelineOwnerUser))
      spliced.parentStepId shouldBe Some(anchor.id)
      spliced.position shouldBe 0

      val all = await(stepRepo.listByPipelineInternal(pid))
      // The tail is now a child of the NEW step, not of the anchor.
      all.find(_.id.value == tailId).get.parentStepId shouldBe Some(spliced.id)
      all.find(_.id.value == tailId).get.position shouldBe 1 // its own position is preserved

      // executionOrder places NEW directly after anchor, BEFORE the tail --
      // this is the exact defect reproduced against real migrated data by
      // the round-5 skeptic report.
      val order = stepRepo.executionOrder(all)
      val idxAnchor  = order.indexWhere(_.id == anchor.id)
      val idxNew     = order.indexWhere(_.id == spliced.id)
      val idxTail    = order.indexWhere(_.id.value == tailId)
      idxNew shouldBe (idxAnchor + 1)
      idxTail should be > idxNew
    }

    "reparent BOTH the old trunk continuation and an existing tail onto the new step" in {
      val pid    = seedPipeline()
      val root0  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val anchor = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      val oldTrunkChild = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(anchor.id), explicitRootId = None))
      import PostgresProfile.api._
      val tailId = UUID.randomUUID().toString
      await(db.run(sqlu"""INSERT INTO pipeline_steps
             (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
             VALUES ($tailId, ${pid.value}, 1, 'select', '{"columns":[]}', true, now(), now(), ${anchor.id.value})"""))

      val spliced = await(stepRepo.spliceInsertAtInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(anchor.id), explicitRootId = None, actingUserId = "test-user", actor = pipelineOwnerUser))

      val all = await(stepRepo.listByPipelineInternal(pid))
      all.find(_.id == oldTrunkChild.id).get.parentStepId shouldBe Some(spliced.id)
      all.find(_.id == oldTrunkChild.id).get.position shouldBe 0
      all.find(_.id.value == tailId).get.parentStepId shouldBe Some(spliced.id)
      all.find(_.id.value == tailId).get.position shouldBe 1

      // anchor now has exactly one child: the new step.
      stepRepo.childrenOf(all, Some(anchor.id)).map(_.id) shouldBe Vector(spliced.id)

      val trunk = stepRepo.trunkOf(all)
      trunk.map(_.id) shouldBe Vector(root0.id, anchor.id, spliced.id, oldTrunkChild.id)
    }

    "MUTATION PROOF: reverting to position-0-only reparenting reproduces the misplacement" in {
      // Not a literal code revert (that would require duplicating repo internals) --
      // this proves the OLD behavior (reparent only the position==0 occupant) is
      // what the round-5 report reproduced, by directly exercising the old logic
      // inline and confirming it DOES misplace, then confirming the real (fixed)
      // method does not.
      val pid    = seedPipeline()
      val root0  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val anchor = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      import PostgresProfile.api._
      val tailId = UUID.randomUUID().toString
      await(db.run(sqlu"""INSERT INTO pipeline_steps
             (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
             VALUES ($tailId, ${pid.value}, 1, 'select', '{"columns":[]}', true, now(), now(), ${anchor.id.value})"""))

      // OLD logic: only reparent the position==0 occupant (there is none here --
      // the tail is at position 1) -- so a naive port of the pre-fix method
      // would leave the tail as anchor's direct child.
      val newId = UUID.randomUUID().toString
      await(db.run(sqlu"""INSERT INTO pipeline_steps
             (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
             VALUES ($newId, ${pid.value}, 0, 'select', '{"columns":[]}', true, now(), now(), ${anchor.id.value})"""))
      val beforeFix = await(stepRepo.listByPipelineInternal(pid))
      val orderBeforeFix = stepRepo.executionOrder(beforeFix)
      // Confirmed RED: under the old (position==0-only) reparenting, the tail
      // is STILL anchor's direct child, so it is emitted BEFORE the new step.
      orderBeforeFix.indexWhere(_.id.value == tailId) should be < orderBeforeFix.indexWhere(_.id.value == newId)

      // Restore: delete the manually-inserted row and use the REAL (fixed)
      // method instead -- confirmed GREEN.
      await(db.run(sqlu"DELETE FROM pipeline_steps WHERE id = $newId"))
      val spliced = await(stepRepo.spliceInsertAtInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(anchor.id), explicitRootId = None, actingUserId = "test-user", actor = pipelineOwnerUser))
      val afterFix = await(stepRepo.listByPipelineInternal(pid))
      val orderAfterFix = stepRepo.executionOrder(afterFix)
      orderAfterFix.indexWhere(_.id == spliced.id) should be < orderAfterFix.indexWhere(_.id.value == tailId)
    }
  }
}
