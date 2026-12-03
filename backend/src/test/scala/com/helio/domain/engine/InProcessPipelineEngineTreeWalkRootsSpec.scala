package com.helio.domain.engine

import com.helio.domain.model.{AssertionSink, PipelineRootId, PipelineStepId, TruncationSink}
import com.helio.domain.steps.{SecondaryInput, StringOpsConfig, StringOpsStep, UnionConfig, UnionStep}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import scala.concurrent.duration.DurationInt
import scala.concurrent.Await

/** Multi-root walks and the lane path in failures (split out of InProcessPipelineEngineTreeWalkSpec). */
class InProcessPipelineEngineTreeWalkRootsSpec extends AnyWordSpec with Matchers with InProcessPipelineEngineTreeWalkSupport {

  // HEL-913 design.md R4/R10 -- genuinely exercises N > 1 roots, which every other test in this
  // file (and the whole pre-existing suite) never does, since no route creates a second root
  // yet. Constructed directly via `executeTree`'s multi-root parameters rather than through the
  // API/repository layer.
  "executeTree with more than one root (HEL-913 R4/R10)" should {

    val rootAId = "root-a"
    val rootBId = "root-b"

    "seed each root's own frame and walk each root's trunk independently" in {
      // Root A's trunk: a1 (rename name->fromA). Root B's trunk: b1 (rename name->fromB).
      // Attached to DIFFERENT roots via rootIdOfStep -- NOT via position/parentStepId, which is
      // exactly the ambiguity R4 exists to remove.
      val a1 = rename("a1", "name", "fromA", 0)
      val b1 = rename("b1", "name", "fromB", 0)
      val rootIdOfStep = Map(a1.id -> PipelineRootId(rootAId), b1.id -> PipelineRootId(rootBId))
      val rootFrames = Vector(
        (rootAId, Seq(Map("name" -> "alice"))),
        (rootBId, Seq(Map("name" -> "bob")))
      )
      val result = Await.result(
        engine.executeTree(rootFrames, Vector(a1, b1), stepRepo, rootIdOfStep, dsRepo, new AssertionSink, new TruncationSink),
        5.seconds
      )
      // Each root's own step evaluated against ITS OWN seeded frame, never the other root's.
      result.nodeOutcomes(StepKey("a1")).rows shouldBe Seq(Map("fromA" -> "alice"))
      result.nodeOutcomes(StepKey("b1")).rows shouldBe Seq(Map("fromB" -> "bob"))
      result.nodeOutcomes.keySet should contain(RootKey(rootAId))
      result.nodeOutcomes.keySet should contain(RootKey(rootBId))
    }

    // The required test, per design.md R10: "rows, trunkOf(...).lastOption, and the binary-ref
    // key must all be derived from the SAME root and the SAME node" -- constructed so a naive
    // "whichever root evaluates last" or "pick an arbitrary root" implementation WOULD disagree
    // with `stepRepo.trunkOfRoot` on the lowest-positioned root, and therefore FAILS this test.
    // A test merely asserting the run succeeded would not catch that divergence (lesson 8).
    "result.rows agrees with trunkOfRoot(lowestPositionedRoot).lastOption, never an arbitrary root's terminal frame" in {
      val a1 = rename("a1", "name", "fromA", 0)
      val b1 = rename("b1", "name", "fromB", 0)
      val rootIdOfStep = Map(a1.id -> PipelineRootId(rootAId), b1.id -> PipelineRootId(rootBId))
      // rootFrames ORDERED with root B first, deliberately the OPPOSITE of alphabetical/creation
      // order, so a naive "rootFrames.last" or "whichever root's step structuralRank sorts
      // highest" implementation would disagree with the true lowest-POSITIONED root -- position
      // ordering is the caller's contract (R3), asserted here by literally violating id-order.
      val rootFrames = Vector(
        (rootBId, Seq(Map("name" -> "bob"))),   // lowest position (index 0 -- this is "the" root)
        (rootAId, Seq(Map("name" -> "alice")))
      )
      val result = Await.result(
        engine.executeTree(rootFrames, Vector(a1, b1), stepRepo, rootIdOfStep, dsRepo, new AssertionSink, new TruncationSink),
        5.seconds
      )
      val expectedTrunkTerminalId = stepRepo.trunkOfRoot(Vector(a1, b1), rootIdOfStep, PipelineRootId(rootBId)).lastOption.map(_.id.value)
      expectedTrunkTerminalId shouldBe Some("b1")
      // result.rows MUST be b1's frame (the lowest-positioned root's trunk terminal), never a1's.
      result.rows shouldBe Seq(Map("fromB" -> "bob"))
      result.rows should not be Seq(Map("fromA" -> "alice"))
      result.nodeOutcomes(StepKey(expectedTrunkTerminalId.get)).rows shouldBe result.rows
    }

    "a lane rejoin can cross roots: a step in root B can reference a lane step in root A" in {
      val a1 = rename("a1", "name", "fromA", 0)
      val rejoin = UnionStep(PipelineStepId("rejoin"), pipelineId, 0, UnionConfig(SecondaryInput.Lane("a1"), "byPosition"), now, now, parentStepId = None)
      val rootIdOfStep = Map(a1.id -> PipelineRootId(rootAId), rejoin.id -> PipelineRootId(rootBId))
      val rootFrames = Vector(
        (rootAId, Seq(Map("name" -> "alice"))),
        (rootBId, Seq(Map("name" -> "bob")))
      )
      val result = Await.result(
        engine.executeTree(rootFrames, Vector(a1, rejoin), stepRepo, rootIdOfStep, dsRepo, new AssertionSink, new TruncationSink),
        5.seconds
      )
      // rejoin's own root frame (bob) unioned with a1's cross-root lane frame (fromA=alice).
      result.nodeOutcomes(StepKey("rejoin")).rows should contain allOf (Map("name" -> "bob"), Map("fromA" -> "alice"))
    }

  }

  // HEL-913 (design.md R5/R11, task 6.4): the lane path composed into a real execution failure.
  "the lane path (design.md R5/R11)" should {

    def badStep(id: String, position: Int, parent: Option[String]): StringOpsStep =
      StringOpsStep(
        PipelineStepId(id), pipelineId, position,
        StringOpsConfig("regexExtract", "name", "extracted", None, None, None, None),
        now, now, parent.map(PipelineStepId(_))
      )

    "single-root chain: names every ancestor id from the root to the failing step" in {
      val s1 = rename("s1", "name", "renamed", 0)
      val fail = badStep("fail", 0, parent = Some("s1"))
      val ex = intercept[StepExecutionException] { run(Vector(s1, fail)) }
      ex.lanePath shouldBe s"root:${pipelineId.value} > s1 > fail"
    }

    "failure in the second of two sibling lanes: the path names the FAILING lane, not the first sibling" in {
      val trunk = rename("trunk", "name", "renamed", 0)
      val laneA = rename("laneA", "renamed", "a", 1, parent = Some("trunk"))
      val laneB = badStep("laneB", 2, parent = Some("trunk"))
      val ex = intercept[StepExecutionException] { run(Vector(trunk, laneA, laneB)) }
      ex.stepId shouldBe "laneB"
      ex.lanePath shouldBe s"root:${pipelineId.value} > trunk > laneB"
      ex.lanePath should not include "laneA"
    }

    "failure in the second root's own lane names THAT root, not the first root" in {
      val rootAId = "path-root-a"
      val rootBId = "path-root-b"
      val a1 = rename("a1", "name", "fromA", 0)
      val b1 = badStep("b1", 0, parent = None)
      val rootIdOfStep = Map(a1.id -> PipelineRootId(rootAId), b1.id -> PipelineRootId(rootBId))
      val rootFrames = Vector(
        (rootAId, Seq(Map("name" -> "alice"))),
        (rootBId, Seq(Map("name" -> "bob")))
      )
      val ex = intercept[StepExecutionException] {
        Await.result(
          engine.executeTree(rootFrames, Vector(a1, b1), stepRepo, rootIdOfStep, dsRepo, new AssertionSink, new TruncationSink),
          5.seconds
        )
      }
      ex.stepId shouldBe "b1"
      ex.lanePath shouldBe s"root:$rootBId > b1"
      ex.lanePath should not include rootAId
    }

    // Task 6.2a: the path builder must traverse a rejoin's LANE edge, not only `parentStepId` --
    // a rejoin step failing while its lane input comes from a LOWER-positioned root must name
    // that root as canonical (R5), which a parentStepId-only builder could never discover since
    // the rejoin's OWN parentStepId chain never touches the lane-referenced root at all.
    "a failing rejoin step's path traverses its LANE edge when the lane's root is lower-positioned than its own (task 6.2a)" in {
      val rootAId = "lane-root-a" // lowest position (index 0) -- the lane source's root
      val rootBId = "lane-root-b" // the rejoin's own attachment root
      val laneSource = rename("laneSource", "name", "fromA", 0)
      // "exact" is not a supported union mode (only byPosition/byName) -- `UnionStep.evaluate`
      // reliably raises `IllegalArgumentException("Unsupported union mode...")`, a real runtime
      // failure attributed to the rejoin itself, regardless of the two frames' row shapes.
      val failingUnion = UnionStep(PipelineStepId("rejoin"), pipelineId, 0, UnionConfig(SecondaryInput.Lane("laneSource"), "exact"), now, now, parentStepId = None)
      val rootIdOfStep = Map(laneSource.id -> PipelineRootId(rootAId), failingUnion.id -> PipelineRootId(rootBId))
      val rootFrames = Vector(
        (rootAId, Seq(Map("name" -> "alice"))),
        (rootBId, Seq(Map("name" -> "bob")))
      )
      val ex = intercept[StepExecutionException] {
        Await.result(
          engine.executeTree(rootFrames, Vector(laneSource, failingUnion), stepRepo, rootIdOfStep, dsRepo, new AssertionSink, new TruncationSink),
          5.seconds
        )
      }
      // The rejoin's OWN attachment root is rootB, but its LANE root (rootA) is lower-positioned
      // (index 0 in rootFrames) -- the canonical path must go through rootA's chain, per R5. A
      // parentStepId-only path builder could never produce this (the rejoin's parentStepId is
      // None; its own chain never touches rootA at all) -- this is exactly task 6.2a's point.
      ex.lanePath shouldBe s"root:$rootAId > laneSource > rejoin"
    }

    "single-root parity: a one-root pipeline's walk is byte-identical whether passed as a Vector of one or via the legacy single-frame shape (5.5a)" in {
      val s1 = rename("s1", "name", "renamed", 0)
      val s2 = rename("s2", "renamed", "finalName", 0, parent = Some("s1"))
      val steps = Vector(s1, s2)
      val singleRootResult = run(steps) // uses the spec's own `run` helper (one root, `onlyRootId`)
      val explicitRootIdOfStep = Map(s1.id -> onlyRootId)
      val explicitResult = Await.result(
        engine.executeTree(
          Vector((pipelineId.value, Seq(Map("name" -> "alice"), Map("name" -> "bob")))),
          steps, stepRepo, explicitRootIdOfStep, dsRepo, new AssertionSink, new TruncationSink
        ),
        5.seconds
      )
      singleRootResult.rows shouldBe explicitResult.rows
      singleRootResult.stepCounts shouldBe explicitResult.stepCounts
      singleRootResult.nodeOutcomes.keySet shouldBe explicitResult.nodeOutcomes.keySet
    }
  }
}
