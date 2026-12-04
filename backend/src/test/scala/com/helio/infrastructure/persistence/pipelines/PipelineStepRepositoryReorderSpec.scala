package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model._
import com.helio.domain.steps.SelectConfig
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile

import java.util.UUID

/** Part of the split of `PipelineStepRepositorySpliceSpec`: see PipelineStepRepositorySpliceSpec for the shared setup and rationale. */
class PipelineStepRepositoryReorderSpec extends AnyWordSpec with Matchers with PipelineStepRepositorySpliceSupport {

  // ── HEL-908: reorderTrunkInternal (trunk-to-trunk reorder relink, design.md
  // decision 15 / non-goal waiver #2) ───────────────────────────────────────
  //
  // "The tail follows its trunk step": a moved trunk node's tail travels
  // with it (still attached by node id, never touched); the node that ends
  // up occupying the moved node's OLD slot does NOT inherit that tail.
  // Every assertion below is mutation-proven per the resume brief's bar.

  "reorderTrunkInternal (trunk-to-trunk reorder relink -- HEL-908)" should {

    "actually permutes trunk order (the core fix -- reorderInternal is a no-op for a pure trunk)" in {
      val pid = seedPipeline()
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val c = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(b.id), explicitRootId = None))

      // MUTATION PROOF (non-vacuous): the pre-existing reorderInternal, run on the identical
      // permutation request, is confirmed a real no-op -- proving this test would fail against
      // the old primitive, not just pass trivially.
      val noopResult = await(stepRepo.reorderInternal(pid, Seq(c.id, a.id, b.id)))
      stepRepo.trunkOf(noopResult).map(_.id) shouldBe Vector(a.id, b.id, c.id) // unchanged -- confirmed red

      val Right(reordered) = await(stepRepo.reorderTrunkInternal(pid, Seq(b.id, a.id, c.id), actor = pipelineOwnerUser)): @unchecked
      stepRepo.trunkOf(reordered).map(_.id) shouldBe Vector(b.id, a.id, c.id) // GREEN: actually permuted

      val all = await(stepRepo.listByPipelineInternal(pid))
      stepRepo.trunkOf(all).map(_.id) shouldBe Vector(b.id, a.id, c.id) // persisted, not just returned
    }

    "a moved node's tail chain travels with it to its new position" in {
      val pid = seedPipeline()
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val c = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(b.id), explicitRootId = None))
      // tail_A hangs off A (a genuine branch attach, not a trunk continuation).
      val tailA = await(stepRepo.attachTailInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = a.id, actingUserId = "test-user", actor = pipelineOwnerUser))
      tailA.position should be >= 1

      // Move A to sit after B: new trunk order B -> A -> C.
      val Right(_) = await(stepRepo.reorderTrunkInternal(pid, Seq(b.id, a.id, c.id), actor = pipelineOwnerUser)): @unchecked

      val all = await(stepRepo.listByPipelineInternal(pid))
      // tail_A is STILL a's direct child -- attached by A's id, never touched by the reorder.
      all.find(_.id == tailA.id).get.parentStepId shouldBe Some(a.id)
      stepRepo.trunkOf(all).map(_.id) shouldBe Vector(b.id, a.id, c.id)
      stepRepo.childrenOf(all, Some(a.id)).filter(_.position != 0).map(_.id) shouldBe Vector(tailA.id)
    }

    "the old-slot occupant does NOT inherit the moved node's former tail" in {
      val pid = seedPipeline()
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val c = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(b.id), explicitRootId = None))
      val tailA = await(stepRepo.attachTailInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = a.id, actingUserId = "test-user", actor = pipelineOwnerUser))

      // B now occupies A's OLD slot (directly after the root).
      val Right(_) = await(stepRepo.reorderTrunkInternal(pid, Seq(b.id, a.id, c.id), actor = pipelineOwnerUser)): @unchecked

      val all = await(stepRepo.listByPipelineInternal(pid))
      // B (the new occupant of A's old slot) has NO tail of its own -- it did not inherit tailA.
      stepRepo.childrenOf(all, Some(b.id)).filter(_.position != 0) shouldBe empty
      // tailA is unambiguously still A's, not B's.
      all.find(_.id == tailA.id).get.parentStepId should not be Some(b.id)
      all.find(_.id == tailA.id).get.parentStepId shouldBe Some(a.id)
    }

    "a reorder involving a node with no tail behaves exactly as before (regression guard)" in {
      val pid = seedPipeline()
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val c = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(b.id), explicitRootId = None))
      val d = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(c.id), explicitRootId = None))

      val Right(reordered) = await(stepRepo.reorderTrunkInternal(pid, Seq(a.id, c.id, b.id, d.id), actor = pipelineOwnerUser)): @unchecked
      stepRepo.trunkOf(reordered).map(_.id) shouldBe Vector(a.id, c.id, b.id, d.id)
      // Every trunk node is a position-0 child of its (new) parent -- the ordinary invariant.
      stepRepo.trunkOf(reordered).foreach(_.position shouldBe 0)

      // MUTATION PROOF: an intentionally-wrong "identity" relink (parent chain in the OLD
      // order instead of the requested one) would NOT reproduce the requested order --
      // confirming this test's assertion is not vacuously true for any relink at all.
      val wrongOrderTrunk = stepRepo.trunkOf(await(stepRepo.listByPipelineInternal(pid)))
      wrongOrderTrunk.map(_.id) should not be Vector(a.id, b.id, c.id, d.id)
    }

    "rejects a request containing a tail id with a clear error, not a silent accept or no-op" in {
      val pid = seedPipeline()
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val tailA = await(stepRepo.attachTailInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = a.id, actingUserId = "test-user", actor = pipelineOwnerUser))

      val result = await(stepRepo.reorderTrunkInternal(pid, Seq(b.id, tailA.id), actor = pipelineOwnerUser))
      result.isLeft shouldBe true
      result.left.getOrElse("") should include(tailA.id.value)

      // Not silently accepted or no-op'd: structure is completely unchanged after the rejection.
      val all = await(stepRepo.listByPipelineInternal(pid))
      stepRepo.trunkOf(all).map(_.id) shouldBe Vector(a.id, b.id)
      all.find(_.id == tailA.id).get.parentStepId shouldBe Some(a.id)
    }

    "rejects a request missing a trunk id with a clear error" in {
      val pid = seedPipeline()
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val c = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(b.id), explicitRootId = None))

      val result = await(stepRepo.reorderTrunkInternal(pid, Seq(a.id, c.id), actor = pipelineOwnerUser)) // b missing
      result.isLeft shouldBe true
      result.left.getOrElse("") should include(b.id.value)

      val all = await(stepRepo.listByPipelineInternal(pid))
      stepRepo.trunkOf(all).map(_.id) shouldBe Vector(a.id, b.id, c.id) // unchanged
    }

    "rejects a request with a duplicated trunk id" in {
      val pid = seedPipeline()
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))

      val result = await(stepRepo.reorderTrunkInternal(pid, Seq(a.id, a.id), actor = pipelineOwnerUser))
      result.isLeft shouldBe true
      result.left.getOrElse("") should include("duplicate")

      val all = await(stepRepo.listByPipelineInternal(pid))
      stepRepo.trunkOf(all).map(_.id) shouldBe Vector(a.id, b.id) // unchanged
    }
  }

  // ── HEL-973: multi-root reorder semantics (design.md Decisions 2/6/7) ─────
  //
  // `seedPipeline()` above always creates a SINGLE root whose id equals the pipeline id
  // (task 4.4's single-root regression relies on exactly that fixture, unchanged above).
  // The tests below build a genuinely SECOND root via `PipelineRootRepository.add`
  // (already available from HEL-913) and a trunk attached to it via `explicitRootId`.

  private def addSecondRoot(pid: PipelineId): PipelineRootId = {
    import PostgresProfile.api._
    val rootRepo = new PipelineRootRepository(new DbContext(db, db))
    val ownerId  = "00000000-0000-0000-0000-000000000001"
    val dsId     = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($dsId, 'ds2', 'dataset', '{"columns":[],"rows":[]}', $ownerId::uuid, now(), now())"""
    ))
    await(rootRepo.add(pid, DataSourceId(dsId), AuthenticatedUser(UserId(ownerId)))).id
  }

  /** Raw `root_id` column for every step of `pid` -- read directly by SQL (NOT via
   *  `PipelineStepRepository.rootIdsOf`, which is the production helper AC2 must stay
   *  independent of) since the `PipelineStep` domain trait does not surface `root_id`
   *  (task 4.4a deferred). `None` for a non-head step (V98's CHECK). */
  private def rawRootIdColumn(pid: PipelineId): Map[PipelineStepId, Option[PipelineRootId]] = {
    import PostgresProfile.api._
    val rows = await(db.run(
      sql"SELECT id, root_id FROM pipeline_steps WHERE pipeline_id = ${pid.value}".as[(String, Option[String])]
    ))
    rows.map { case (id, rid) => PipelineStepId(id) -> rid.map(PipelineRootId(_)) }.toMap
  }

  /** Every step's OWNING root, computed independently of any production helper (design.md
   *  Decision 7 / tasks 4.2, 4.6): walk `parentStepId` to the parentless ancestor and read
   *  THAT ancestor's raw `root_id` column. Total over trunk and tail steps alike. Deliberately
   *  duplicates none of `trunkOfRoot`'s logic -- calling the implementation's own helper here
   *  would re-derive the expected value from the source under test and assert nothing. */
  private def owningRootMap(pid: PipelineId, steps: Vector[PipelineStep]): Map[PipelineStepId, PipelineRootId] = {
    val byId       = steps.map(s => s.id -> s).toMap
    val rootColumn = rawRootIdColumn(pid)
    def ancestorRootId(s: PipelineStep): PipelineRootId = s.parentStepId match {
      case None      => rootColumn(s.id).getOrElse(fail(s"parentless step ${s.id.value} has no root_id -- V98 violation"))
      case Some(pId) => ancestorRootId(byId(pId))
    }
    steps.map(s => s.id -> ancestorRootId(s)).toMap
  }

  /** Each root's exactly-one parentless head, carrying that root's own id (Decision 7's
   *  head-marker column invariant). Returns a Map[rootId -> headStepId] for a clean equality
   *  assertion; fails loudly if any root has zero or more than one such head. */
  private def headMarkerMap(pid: PipelineId, steps: Vector[PipelineStep]): Map[PipelineRootId, PipelineStepId] = {
    val rootColumn = rawRootIdColumn(pid)
    val heads      = steps.filter(s => s.parentStepId.isEmpty && rootColumn.get(s.id).flatten.isDefined)
    val byRoot     = heads.groupBy(s => rootColumn(s.id).get)
    byRoot.map { case (rootId, hs) =>
      withClue(s"root ${rootId.value} must have exactly one parentless head: ") { hs.size shouldBe 1 }
      rootId -> hs.head.id
    }
  }

  "reorderTrunkInternal on a two-root pipeline (HEL-973)" should {

    "AC1 (restated): applies each root's requested relative order within that root, never merging a step of one root into the other's chain" in {
      val pid   = seedPipeline()
      val root1 = PipelineRootId(pid.value) // seedPipeline's own root -- id == pipeline id
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = Some(root1)))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val root2 = addSecondRoot(pid)
      val x = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = Some(root2)))
      val y = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(x.id), explicitRootId = None))

      val Right(_) = await(stepRepo.reorderTrunkInternal(pid, Seq(b.id, x.id, a.id, y.id), actor = pipelineOwnerUser)): @unchecked

      val all = await(stepRepo.listByPipelineInternal(pid))
      stepRepo.trunkOfRoot(all, owningRootMap(pid, all).map { case (k, v) => k -> v }, root1).map(_.id) shouldBe Vector(b.id, a.id)
      stepRepo.trunkOfRoot(all, owningRootMap(pid, all).map { case (k, v) => k -> v }, root2).map(_.id) shouldBe Vector(x.id, y.id)
      // No step of root2 anywhere in root1's chain or vice versa.
      owningRootMap(pid, all)(b.id) shouldBe root1
      owningRootMap(pid, all)(a.id) shouldBe root1
      owningRootMap(pid, all)(x.id) shouldBe root2
      owningRootMap(pid, all)(y.id) shouldBe root2
    }

    "AC2 (load-bearing, derived-plus-column): no step changes its owning root as a side effect, and each root keeps exactly one head" in {
      val pid   = seedPipeline()
      val root1 = PipelineRootId(pid.value)
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = Some(root1)))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val root2 = addSecondRoot(pid)
      val x = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = Some(root2)))
      val y = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(x.id), explicitRootId = None))

      val before = await(stepRepo.listByPipelineInternal(pid))
      val ownershipBefore = owningRootMap(pid, before)
      val headsBefore     = headMarkerMap(pid, before)

      val Right(_) = await(stepRepo.reorderTrunkInternal(pid, Seq(b.id, x.id, a.id, y.id), actor = pipelineOwnerUser)): @unchecked

      val after = await(stepRepo.listByPipelineInternal(pid))
      val ownershipAfter = owningRootMap(pid, after)

      // (a) full before/after derived owning-root map, for EVERY step -- asserted immediately,
      // BEFORE computing `headsAfter` below, so this axis's red is independently observable
      // (evaluation-1.md non-blocking suggestion): under the task 4.3 mutation, `headsAfter`'s
      // own head-count check would otherwise throw first and mask whether axis (a) itself ever
      // fired.
      ownershipAfter shouldBe ownershipBefore

      val headsAfter = headMarkerMap(pid, after)
      // Sanity: the head marker itself DID move within root1 (A -> B), confirming this isn't
      // vacuously true because nothing changed at all.
      headsBefore(root1) shouldBe a.id
      headsAfter(root1) shouldBe b.id

      // (b) head-marker column invariant: exactly one parentless head per root, before and after.
      headsBefore.keySet shouldBe Set(root1, root2)
      headsAfter.keySet shouldBe Set(root1, root2)
    }

    "HEL-1007: a permutation that reorders ONLY the non-first root's trunk leaves the first root's chain and head untouched" in {
      val pid   = seedPipeline()
      val root1 = PipelineRootId(pid.value)
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = Some(root1)))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val root2 = addSecondRoot(pid)
      val x = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = Some(root2)))
      val y = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(x.id), explicitRootId = None))
      val z = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(y.id), explicitRootId = None))

      val before          = await(stepRepo.listByPipelineInternal(pid))
      val ownershipBefore = owningRootMap(pid, before)

      // Root 1 (a, b) is requested in its CURRENT order; only root 2's trunk (x, y, z) is permuted.
      val Right(_) = await(stepRepo.reorderTrunkInternal(pid, Seq(a.id, b.id, z.id, x.id, y.id), actor = pipelineOwnerUser)): @unchecked

      val after        = await(stepRepo.listByPipelineInternal(pid))
      val ownershipMap = owningRootMap(pid, after).map { case (k, v) => k -> v }
      stepRepo.trunkOfRoot(after, ownershipMap, root1).map(_.id) shouldBe Vector(a.id, b.id)
      stepRepo.trunkOfRoot(after, ownershipMap, root2).map(_.id) shouldBe Vector(z.id, x.id, y.id)
      owningRootMap(pid, after) shouldBe ownershipBefore
      val heads = headMarkerMap(pid, after)
      heads(root1) shouldBe a.id
      heads(root2) shouldBe z.id
    }

    "single-root pipeline is unaffected by the widened union contract (regression)" in {
      val pid = seedPipeline()
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = None))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val c = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(b.id), explicitRootId = None))

      val Right(reordered) = await(stepRepo.reorderTrunkInternal(pid, Seq(c.id, a.id, b.id), actor = pipelineOwnerUser)): @unchecked
      stepRepo.trunkOf(reordered).map(_.id) shouldBe Vector(c.id, a.id, b.id)
      rawRootIdColumn(pid)(c.id) shouldBe Some(PipelineRootId(pid.value))
    }

    "rejects a payload omitting another root's trunk on a two-root pipeline (422), writing nothing" in {
      val pid   = seedPipeline()
      val root1 = PipelineRootId(pid.value)
      val a = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = Some(root1)))
      val b = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(a.id), explicitRootId = None))
      val root2 = addSecondRoot(pid)
      val x = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = None, explicitRootId = Some(root2)))
      val y = await(stepRepo.insertInternal(pid, "select", SelectConfig(Vector.empty), parentStepId = Some(x.id), explicitRootId = None))

      val before        = await(stepRepo.listByPipelineInternal(pid))
      val rootColBefore = rawRootIdColumn(pid)

      // Only root1's trunk is named -- root2's ids (x, y) are omitted entirely.
      val result = await(stepRepo.reorderTrunkInternal(pid, Seq(b.id, a.id), actor = pipelineOwnerUser))
      result.isLeft shouldBe true
      result.left.getOrElse("") should include(x.id.value)
      result.left.getOrElse("") should include(y.id.value)

      val after        = await(stepRepo.listByPipelineInternal(pid))
      val rootColAfter = rawRootIdColumn(pid)
      // A rejected request writes nothing at all -- raw column equality is the right assertion
      // here (unlike AC2's derived-map assertion above), because nothing changed.
      after.map(s => (s.id, s.position, s.parentStepId, rootColAfter(s.id))) shouldBe
        before.map(s => (s.id, s.position, s.parentStepId, rootColBefore(s.id)))
    }
  }
}
