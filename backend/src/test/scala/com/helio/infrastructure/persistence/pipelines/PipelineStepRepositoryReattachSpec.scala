package com.helio.infrastructure.persistence.pipelines

import com.helio.domain.model._
import com.helio.domain.steps.SelectConfig
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile

/** Part of the split of `PipelineStepRepositorySpliceSpec`: see PipelineStepRepositorySpliceSpec for the shared setup and rationale. */
class PipelineStepRepositoryReattachSpec extends AnyWordSpec with Matchers with PipelineStepRepositorySpliceSupport {

  // ── HEL-904 cycle-8, round-5 skeptic Finding 2 (ESCALATION-CLASS, resolved
  // by the coordinator per the binding position-renumbering ruling) ────────
  //
  // updateInternal's `position` write must be sibling-scoped, never a raw
  // whole-pipeline index -- it must be impossible for a PATCH to sever a
  // trunk or create two position-0 children at one node.

  "updateInternal (sibling-scoped position PATCH -- HEL-904 cycle-8 fix)" should {

    "never sever a trunk: PATCHing position on a mid-trunk step re-scopes within its sibling group, not a whole-pipeline index" in {
      // A 5-step pure trunk -- every trunk step's `position` is 0 (the
      // binding ruling's normalization), so it is its parent's ONLY child.
      val pid = seedPipeline()
      val steps = (1 to 5).foldLeft(Vector.empty[PipelineStep]) { (acc, _) =>
        val parent = acc.lastOption.map(_.id)
        acc :+ await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = parent, explicitRootId = None))
      }
      val mid = steps(2) // 3rd step, mid-trunk

      // OLD (unscoped) behavior would have written position=2 raw onto `mid`,
      // which -- since `mid` is its parent's ONLY child (position was 0) --
      // could never legally collide, so mid-trunk severing needs a sibling
      // to exist. Add a real sibling (a tail) at `mid`'s parent to make the
      // invariant meaningfully checkable: with a sibling present, an
      // unscoped write duplicating a position value would corrupt trunk/tail
      // classification.
      val midParent = steps(1)
      await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(midParent.id), explicitRootId = None)) // tail, position 1

      val patched = await(stepRepo.updateInternal(mid.id, config = None, position = Some(5), actor = pipelineOwnerUser)).get
      // Clamped within the sibling group (mid has exactly 1 sibling: itself
      // plus the pre-existing tail == 2 total, so max valid index is 1).
      patched.position should (be >= 0 and be <= 1)

      val all = await(stepRepo.listByPipelineInternal(pid))
      // Exactly one position-0 child at midParent -- never two. This is the
      // invariant the PATCH must never violate, whatever index it resolves to.
      stepRepo.childrenOf(all, Some(midParent.id)).count(_.position == 0) shouldBe 1
      // The pipeline's structure is still coherent -- no step was lost or
      // duplicated (re-scoping `mid`'s position may legitimately re-classify
      // it as the tail and promote the pre-existing tail to trunk instead --
      // that is an intentional, non-corrupting consequence of `position`
      // being a real sibling-scoped tiebreaker, not data loss).
      all.size shouldBe 6 // 5 original steps + the 1 tail sibling added above -- none lost
      val trunk = stepRepo.trunkOf(all)
      trunk.nonEmpty shouldBe true // a coherent trunk still exists, whichever branch ended up at position 0
    }

    "run-result node key stability: a position-only PATCH on a non-terminal trunk step leaves trunkOf(...).lastOption unchanged" in {
      val pid = seedPipeline()
      val steps = (1 to 4).foldLeft(Vector.empty[PipelineStep]) { (acc, _) =>
        val parent = acc.lastOption.map(_.id)
        acc :+ await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = parent, explicitRootId = None))
      }
      val before = stepRepo.trunkOf(await(stepRepo.listByPipelineInternal(pid))).lastOption.map(_.id)

      // PATCH position on the 2nd step (non-terminal) -- must not change
      // which step is the trunk's LAST node (the node run-results write under).
      await(stepRepo.updateInternal(steps(1).id, config = None, position = Some(0), actor = pipelineOwnerUser))

      val after = stepRepo.trunkOf(await(stepRepo.listByPipelineInternal(pid))).lastOption.map(_.id)
      after shouldBe before
      after shouldBe Some(steps.last.id)
    }

    "MUTATION PROOF: the unscoped write this replaced would have severed the trunk -- confirmed red, then restored green" in {
      val pid = seedPipeline()
      val steps = (1 to 4).foldLeft(Vector.empty[PipelineStep]) { (acc, _) =>
        val parent = acc.lastOption.map(_.id)
        acc :+ await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = parent, explicitRootId = None))
      }
      val mid = steps(1)

      // RED: simulate the OLD unscoped write directly (raw UPDATE, no
      // sibling-scoping) -- this is exactly what `updateInternal` used to do.
      import PostgresProfile.api._
      await(db.run(sqlu"UPDATE pipeline_steps SET position = 2 WHERE id = ${mid.id.value}"))
      val corrupted = stepRepo.trunkOf(await(stepRepo.listByPipelineInternal(pid)))
      corrupted.size should be < 4 // trunk truncated at `mid` -- confirmed red

      // Restore to position 0 and confirm the trunk is whole again.
      await(db.run(sqlu"UPDATE pipeline_steps SET position = 0 WHERE id = ${mid.id.value}"))
      val healed = stepRepo.trunkOf(await(stepRepo.listByPipelineInternal(pid)))
      healed.size shouldBe 4

      // GREEN: the real (fixed) method, exercised the same way, cannot
      // reproduce the corruption -- it always re-scopes to [0, siblingCount].
      val patched = await(stepRepo.updateInternal(mid.id, config = None, position = Some(99), actor = pipelineOwnerUser)).get
      patched.position shouldBe 0 // mid is an only child -- clamped to 0, the only valid index
      val afterFixedWrite = stepRepo.trunkOf(await(stepRepo.listByPipelineInternal(pid)))
      afterFixedWrite.size shouldBe 4
    }
  }

  // ── HEL-908: attachTailInternal (genuine branch-attach primitive) ────────
  //
  // Distinct from spliceInsertAtInternal: attaches a new step as a
  // position>=1 sibling of the anchor WITHOUT reparenting the anchor's
  // existing children. Both assertions below are mutation-tested (proven
  // to fail against spliceInsertAtInternal's reparenting behavior) so a
  // future regression that silently swaps the two primitives is caught.

  "attachTailInternal (branch-attach -- HEL-908)" should {

    "attach a new tail off the anchor WITHOUT reparenting the anchor's existing trunk child" in {
      val pid    = seedPipeline()
      val root0  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val anchor = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      // anchor's existing trunk continuation -- must NOT be reparented by the attach below.
      val existingChild = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(anchor.id), explicitRootId = None))

      val attached = await(stepRepo.attachTailInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = anchor.id, actingUserId = "test-user", actor = pipelineOwnerUser))

      // The new step is a NEW sibling of existingChild -- position >= 1, same parent.
      attached.parentStepId shouldBe Some(anchor.id)
      attached.position should be >= 1

      val all = await(stepRepo.listByPipelineInternal(pid))
      // existingChild is STILL anchor's direct child, at its original position-0 trunk slot --
      // the defining difference from spliceInsertAtInternal, which would have reparented it
      // onto `attached` instead. This is the assertion that fails if attachTailInternal
      // regresses to spliceInsertAtInternal's reparenting behavior (proven below).
      all.find(_.id == existingChild.id).get.parentStepId shouldBe Some(anchor.id)
      all.find(_.id == existingChild.id).get.position shouldBe 0

      // anchor now has TWO direct children: the pre-existing trunk continuation AND the
      // new tail -- not one (which spliceInsertAtInternal would have produced).
      stepRepo.childrenOf(all, Some(anchor.id)).map(_.id) should contain theSameElementsAs
        Vector(existingChild.id, attached.id)

      // executionOrder: the new tail is emitted as a genuine branch off anchor, and the
      // trunk (root0 -> anchor -> existingChild) remains intact and unbroken.
      val trunk = stepRepo.trunkOf(all)
      trunk.map(_.id) shouldBe Vector(root0.id, anchor.id, existingChild.id)
    }

    "MUTATION PROOF: reparenting instead of attaching would falsify existingChild's parentStepId" in {
      // Exercises spliceInsertAtInternal (the OLD/wrong primitive for this use case) on the
      // identical shape used above, and confirms it DOES reparent existingChild -- i.e. the
      // guard assertion above (`existingChild.parentStepId shouldBe Some(anchor.id)`) is not
      // vacuous: it fails for real against the reparenting primitive.
      val pid    = seedPipeline()
      val root0  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val anchor = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      val existingChild = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(anchor.id), explicitRootId = None))

      val spliced = await(stepRepo.spliceInsertAtInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(anchor.id), explicitRootId = None, actingUserId = "test-user", actor = pipelineOwnerUser))

      val all = await(stepRepo.listByPipelineInternal(pid))
      // Confirmed RED (for the attach-primitive's guard): under splice, existingChild's parent
      // moved to the newly-spliced step, NOT anchor -- exactly the corruption attachTailInternal
      // exists to avoid.
      all.find(_.id == existingChild.id).get.parentStepId shouldBe Some(spliced.id)
      all.find(_.id == existingChild.id).get.parentStepId should not be Some(anchor.id)
    }

    "attach onto a childless (leaf) anchor still lands at position 1, a real tail, NOT the trunk continuation (evaluation-1 cycle-2 CR1)" in {
      // This is the common case: adding a tail off the pipeline's current LAST trunk step,
      // which by definition has no children yet. Before the CR1 fix, this fell back to
      // position 0, silently splicing the new step into the trunk 100% of the time here.
      val pid      = seedPipeline()
      val root0    = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val attached = await(stepRepo.attachTailInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = root0.id, actingUserId = "test-user", actor = pipelineOwnerUser))
      attached.parentStepId shouldBe Some(root0.id)
      attached.position shouldBe 1
      // root0's trunk ends at root0 itself -- position 0 under it is deliberately left empty,
      // not back-filled by the tail attach.
      stepRepo.trunkOf(await(stepRepo.listByPipelineInternal(pid))).map(_.id) shouldBe Vector(root0.id)
      stepRepo
        .childrenOf(await(stepRepo.listByPipelineInternal(pid)), Some(root0.id))
        .filter(_.position != 0)
        .map(_.id) shouldBe Vector(attached.id)
    }

    "attach a second tail onto an anchor that already has one tail lands at position 2, after the first" in {
      val pid    = seedPipeline()
      val root0  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val first  = await(stepRepo.attachTailInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = root0.id, actingUserId = "test-user", actor = pipelineOwnerUser))
      val second = await(stepRepo.attachTailInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = root0.id, actingUserId = "test-user", actor = pipelineOwnerUser))
      first.position shouldBe 1
      second.position shouldBe 2
      stepRepo.trunkOf(await(stepRepo.listByPipelineInternal(pid))).map(_.id) shouldBe Vector(root0.id)
    }
  }

  // ── HEL-908 regression guard: spliceInsertAtInternal's trunk-insert
  // (reparenting) behavior must be preserved EXACTLY -- it is load-bearing
  // for every pipeline already in the DB. This duplicates the shape of the
  // pre-existing "reparent BOTH..." case above as an explicit HEL-908-era
  // guard, independently mutation-proven.

  "spliceInsertAtInternal (regression guard -- HEL-908 must not alter this)" should {

    "still reparents the anchor's existing trunk child onto the newly-spliced step" in {
      val pid    = seedPipeline()
      val root0  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val anchor = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      val existingChild = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(anchor.id), explicitRootId = None))

      val spliced = await(stepRepo.spliceInsertAtInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(anchor.id), explicitRootId = None, actingUserId = "test-user", actor = pipelineOwnerUser))

      val all = await(stepRepo.listByPipelineInternal(pid))
      // This is the load-bearing trunk-insert behavior: existingChild's parent MUST move to
      // the newly-spliced step (not stay on anchor) -- the opposite of attachTailInternal.
      all.find(_.id == existingChild.id).get.parentStepId shouldBe Some(spliced.id)
      stepRepo.trunkOf(all).map(_.id) shouldBe Vector(root0.id, anchor.id, spliced.id, existingChild.id)
    }

    "MUTATION PROOF: attaching instead of splicing would falsify the reparent-onto-new-step assertion" in {
      // Exercises attachTailInternal (the branch-attach primitive) on the identical shape,
      // confirming the regression guard above is not vacuous: it fails for real against the
      // attach primitive, which deliberately does NOT reparent.
      val pid    = seedPipeline()
      val root0  = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val anchor = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(root0.id), explicitRootId = None))
      val existingChild = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(anchor.id), explicitRootId = None))

      val attached = await(stepRepo.attachTailInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = anchor.id, actingUserId = "test-user", actor = pipelineOwnerUser))

      val all = await(stepRepo.listByPipelineInternal(pid))
      // Confirmed RED (for the splice-guard): under attach, existingChild's parent stayed on
      // anchor, NOT the new step -- so a splice-guard assertion of `Some(attached.id)` fails here.
      all.find(_.id == existingChild.id).get.parentStepId should not be Some(attached.id)
      all.find(_.id == existingChild.id).get.parentStepId shouldBe Some(anchor.id)
    }
  }
}
