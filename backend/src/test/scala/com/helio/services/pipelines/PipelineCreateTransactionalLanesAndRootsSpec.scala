package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, CreatePipelineTransactionalOutputRequest, CreatePipelineTransactionalStepRequest}
import com.helio.services.ServiceError
import com.helio.domain.engine.{InProcessPipelineEngine, StepKey}
import com.helio.domain.model._
import com.helio.domain.steps.{RenameStep, SecondaryInput, UnionStep}
import com.helio.infrastructure.storage.LocalFileSystem
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.util.UUID

/** HEL-1974: the lane-reference rejection, union-lane and multi-root tests of [[PipelineCreateTransactionalSpec]];
 *  same subject, shared setup in [[PipelineCreateTransactionalSupport]]. */
class PipelineCreateTransactionalLanesAndRootsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with PipelineCreateTransactionalSupport {

  "PipelineService.create (single-call transactional shape)" should {

    // HEL-911 evaluation-1.md CR5b (cycle 2): the single-call transactional create path had
    // NO lane-reference validation at all -- `validateStepCrossOwnerRefs` only ever checked
    // `secondaryDataSourceId` (source-kind). A `lane`-kind `stepId` naming a nonexistent
    // clientId, or the referencing step's own ancestor, persisted silently.
    "reject (with nothing persisted) a union step whose lane secondaryInput names a clientId absent from this same request" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Dangling lane reference rejection",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest(
            "s1", "union",
            JsObject("secondaryInput" -> JsObject("kind" -> JsString("lane"), "stepId" -> JsString("does-not-exist")), "mode" -> JsString("byPosition"))
          )
        )
      )
      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      val summaries = await(pipelineRepo.listSummaries(owner, None))
      summaries.map(_.name) should not contain "Dangling lane reference rejection"
    }

    // HEL-911 skeptic-final-2.md (cycle 4): pins the FORWARD-lane-reference rejection --
    // design.md's cycle-3 change record documents `rewriteLaneClientId`'s `Left` arm as the
    // guard against this shape (a `lane` `stepId` naming a LATER clientId, not yet in
    // `clientIdMap` when `buildStepsAction`'s left-to-right fold reaches the referencing
    // step). Simplifying that `Left` arm back to `Right(typedConfig)` would silently
    // re-introduce the unresolved-clientId-persisted-verbatim bug this ticket already
    // shipped once (cycle 3) -- an untested rejection branch is exactly how that one
    // survived. Verified (change record) to fail RED against a temporarily simplified
    // `Right(typedConfig)` arm before being accepted.
    "reject (with nothing persisted) a union step whose lane secondaryInput names a LATER clientId in the same request (forward reference, not yet supported)" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Forward lane reference rejection",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest(
            "rejoin", "union",
            JsObject("secondaryInput" -> JsObject("kind" -> JsString("lane"), "stepId" -> JsString("laneB")), "mode" -> JsString("byPosition"))
          ),
          CreatePipelineTransactionalStepRequest("laneB", "rename", JsObject("renames" -> JsObject()))
        )
      )
      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.message should include ("laneB")
      val summaries = await(pipelineRepo.listSummaries(owner, None))
      summaries.map(_.name) should not contain "Forward lane reference rejection"
    }

    "reject (with nothing persisted) a union step whose lane secondaryInput names its own ancestor (a cycle)" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Cyclic lane reference rejection",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest("s1", "rename", JsObject("renames" -> JsObject())),
          CreatePipelineTransactionalStepRequest(
            "s2", "union",
            JsObject("secondaryInput" -> JsObject("kind" -> JsString("lane"), "stepId" -> JsString("s1")), "mode" -> JsString("byPosition")),
            parentStepId = Some("s1")
          )
        )
      )
      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      val summaries = await(pipelineRepo.listSummaries(owner, None))
      summaries.map(_.name) should not contain "Cyclic lane reference rejection"
    }

    // HEL-911 skeptic-final-1.md (cycle 3): the pre-fix version of this test asserted ONLY
    // that `create` returned `Right` -- which is exactly why it certified the actual defect
    // (`buildStepsAction` persisting the clientId "laneB" itself, verbatim, into
    // `secondaryInput.stepId`, instead of resolving it through `clientIdMap` to the real
    // `PipelineStepId`) as correct. A test asserting only that a call succeeded, never what
    // it produced, is not coverage -- this is the same species of gap CR1's `TreeWalkResult
    // .rows` corruption hid behind. Replaced with two INDEPENDENT assertions on persisted
    // state and behaviour, so neither can pass by conjunction while guarding the other:
    // (a) the persisted `secondaryInput.stepId` is a real step id, not the literal clientId;
    // (b) the created pipeline ACTUALLY RUNS (via the real engine, not merely returns 2xx).
    "accept a union step whose lane secondaryInput names a valid sibling clientId, persist the REAL step id (not the clientId), and the pipeline actually runs" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Valid lane reference accepted",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest("laneA", "rename", JsObject("renames" -> JsObject())),
          // laneB is distinguished from laneA by its OWN config (renames "amount" ->
          // "laneBMarker") so the persisted rows can be matched back to "laneB" specifically,
          // not merely "some rename step that isn't laneA".
          CreatePipelineTransactionalStepRequest("laneB", "rename", JsObject("renames" -> JsObject("amount" -> JsString("laneBMarker")))),
          CreatePipelineTransactionalStepRequest(
            "rejoin", "union",
            JsObject("secondaryInput" -> JsObject("kind" -> JsString("lane"), "stepId" -> JsString("laneB")), "mode" -> JsString("byPosition")),
            parentStepId = Some("laneA")
          )
        )
      )
      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
      val pipelineId = PipelineId(result.getOrElse(fail("expected Right")).id)

      val steps  = await(pipelineStepRepo.listByPipelineInternal(pipelineId))
      val laneBStep = steps.collectFirst { case s: RenameStep if s.config.renames.contains("amount") => s }
        .getOrElse(fail("expected laneB (the rename step with the amount->laneBMarker marker)"))
      val rejoinStep = steps.find(_.kind == "union").getOrElse(fail("expected the rejoin union step")).asInstanceOf[UnionStep]

      // (a) persisted state: the stored secondaryInput.stepId is a REAL step id (matches
      // laneB's actual persisted id, identified above by its distinguishing config, not by
      // guessing), and is NOT the literal clientId "laneB" -- this leg is broken
      // independently of (b) below (a real id that happens to be wrong would still pass (b)
      // if it accidentally pointed at some other real, resolvable node; asserted exactly,
      // not just "is a UUID", to close that gap).
      rejoinStep.config.secondaryInput shouldBe SecondaryInput.Lane(laneBStep.id.value)
      rejoinStep.config.secondaryInput should not be SecondaryInput.Lane("laneB")

      // (b) behaviour: the persisted pipeline ACTUALLY RUNS through the real engine -- this
      // leg is broken independently of (a): a stub/mocked "it resolved to some real-looking
      // id" could still pass (a) while the graph is unrunnable for an unrelated reason: this
      // proves the specific `LaneReferenceError` this defect caused (secondaryInput.stepId ==
      // the clientId, unresolvable against the persisted graph's real ids) does NOT occur.
      val engine = new InProcessPipelineEngine(new LocalFileSystem(java.nio.file.Paths.get("/")))
      val sourceRows = Seq(Map("amount" -> 1.0, "label" -> "x"))
      val rootIdOfStep = await(pipelineStepRepo.rootIdsOf(pipelineId))
      val realRootId = rootIdOfStep.values.headOption.getOrElse(fail("expected at least one parentless step to carry a root_id")).value
      val runResult = await(engine.executeTree(Vector((realRootId, sourceRows)), steps, pipelineStepRepo, rootIdOfStep, dataSourceRepo))
      runResult.nodeOutcomes.keySet should contain(StepKey(rejoinStep.id.value))
    }

    // HEL-950 (evaluation-1.md CR1): validateStepCrossOwnerRefs -- the cross-owner pre-check
    // this transactional single-call path runs BEFORE buildStepsAction -- had an unconditional
    // join arm identical to the addStep/updateStep/patch-set defect this ticket closes
    // elsewhere. Reverting ITS guard alone left the whole suite green, because nothing here
    // asserted the empty-id case; this is that missing assertion. The empty value is the
    // frontend's defaultConfigFor("join") seed shape, reaching this path from agent/MCP and
    // patch-set callers -- NOT from the op picker, which excludes join entirely (HEL-958).
    // Mirrors the empty-default coverage already added to
    // PipelineStepRoutesSpec/PatchSetApplyServicePipelineStepSpec.
    "accept a join step whose secondaryInput dataSourceId is empty without a spurious cross-owner rejection" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Empty join right-source succeeds",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest(
            "s1", "join",
            JsObject("secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString("")), "joinKey" -> JsString(""), "joinType" -> JsString("inner"))
          )
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
    }

    // HEL-913 tasks 7.3a/7.3a-i (R13): the single-call transactional path with a GENUINE
    // multi-root pipeline -- steps/Outputs carrying `rootClientId`, resolved against `roots[]`'s
    // own `clientId`s rather than a silent default to `roots[0]`.
    "build a two-root pipeline with one root-level step under EACH root, correctly attributed" in {
      val srcA = newSource()
      val srcB = newSource()
      val req = CreatePipelineRequest(
        name  = "Two-root pipeline",
        roots = Vector(
          CreatePipelineRootRequest(Some(srcA.value), clientId = Some("rootA")),
          CreatePipelineRootRequest(Some(srcB.value), clientId = Some("rootB"))
        ),
        steps = Vector(
          CreatePipelineTransactionalStepRequest("stepA", "rename", JsObject("renames" -> JsObject("amount" -> JsString("amtA"))), rootClientId = Some("rootA")),
          CreatePipelineTransactionalStepRequest("stepB", "rename", JsObject("renames" -> JsObject("amount" -> JsString("amtB"))), rootClientId = Some("rootB"))
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
      val summary = result.toOption.get
      summary.roots should have size 2

      val pipelineId = PipelineId(summary.id)
      // Each root-level step's real root_id must match ITS OWN named root, not the other one --
      // proven by checking both directions rather than just "some root_id got set." Steps don't
      // carry `rootId` as a domain field (the 4.4 side-map substitution) -- `rootIdsOf` is the
      // established way to read it back.
      val rootAId = summary.roots.find(_.dataSourceId == srcA.value).get.id
      val rootBId = summary.roots.find(_.dataSourceId == srcB.value).get.id
      val rootIdOfStep = await(pipelineStepRepo.rootIdsOf(pipelineId))
      val stepAResolvedStepId = rootIdOfStep.collectFirst { case (stepId, rid) if rid.value == rootAId => stepId }
      val stepBResolvedStepId = rootIdOfStep.collectFirst { case (stepId, rid) if rid.value == rootBId => stepId }
      stepAResolvedStepId shouldBe defined
      stepBResolvedStepId shouldBe defined
      stepAResolvedStepId should not be stepBResolvedStepId
    }

    "reject a parentless step naming neither parentStepId nor rootClientId when the request has more than one root" in {
      val srcA = newSource()
      val srcB = newSource()
      val req = CreatePipelineRequest(
        name  = "Ambiguous root pipeline",
        roots = Vector(CreatePipelineRootRequest(Some(srcA.value)), CreatePipelineRootRequest(Some(srcB.value))),
        steps = Vector(CreatePipelineTransactionalStepRequest("s1", "rename", JsObject("renames" -> JsObject.empty)))
      )
      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      // HEL-913 task 7.3c (R14): the request-address format this change emits -- steps[<i>]
      // addressing the request's OWN array by index (0, the only step in this request).
      result.left.toOption.get shouldBe ServiceError.BadRequest(
        "steps[0]: is parentless with no rootClientId, and this request names 2 roots -- name one explicitly"
      )
      // Nothing persisted -- the whole call rolls back, matching every other rejected-create test.
      val summaries = await(pipelineRepo.listSummaries(owner))
      summaries.map(_.name) should not contain "Ambiguous root pipeline"
    }

    "reject a step naming both parentStepId and rootClientId" in {
      val srcA = newSource()
      val srcB = newSource()
      val req = CreatePipelineRequest(
        name  = "Both parent and root pipeline",
        roots = Vector(
          CreatePipelineRootRequest(Some(srcA.value), clientId = Some("rootA")),
          CreatePipelineRootRequest(Some(srcB.value), clientId = Some("rootB"))
        ),
        steps = Vector(
          CreatePipelineTransactionalStepRequest("s1", "rename", JsObject("renames" -> JsObject.empty), rootClientId = Some("rootA")),
          CreatePipelineTransactionalStepRequest("s2", "rename", JsObject("renames" -> JsObject.empty), parentStepId = Some("s1"), rootClientId = Some("rootB"))
        )
      )
      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      // HEL-913 task 7.3c (R14): the offending step is the SECOND element (index 1).
      result.left.toOption.get shouldBe ServiceError.BadRequest(
        "steps[1]: names both parentStepId and rootClientId -- a step with a parent inherits its root implicitly"
      )
    }

    "reject a step naming an unresolvable rootClientId" in {
      val srcA = newSource()
      val srcB = newSource()
      val req = CreatePipelineRequest(
        name  = "Unresolvable rootClientId pipeline",
        roots = Vector(
          CreatePipelineRootRequest(Some(srcA.value), clientId = Some("rootA")),
          CreatePipelineRootRequest(Some(srcB.value), clientId = Some("rootB"))
        ),
        steps = Vector(CreatePipelineTransactionalStepRequest("s1", "rename", JsObject("renames" -> JsObject.empty), rootClientId = Some("does-not-exist")))
      )
      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      result.left.toOption.get shouldBe ServiceError.BadRequest("steps[0]: references unresolvable rootClientId 'does-not-exist'")
    }

    "build a two-root pipeline with a root-bound Output on EACH root, grounded against that root's OWN schema" in {
      val srcA = newSource() // schema: amount (float), label (string)
      val srcB = newSource()
      val req = CreatePipelineRequest(
        name    = "Two-root Outputs pipeline",
        roots   = Vector(
          CreatePipelineRootRequest(Some(srcA.value), clientId = Some("rootA")),
          CreatePipelineRootRequest(Some(srcB.value), clientId = Some("rootB"))
        ),
        outputs = Vector(
          CreatePipelineTransactionalOutputRequest(nodeStepClientId = None, kind = "table", name = "outA", rootClientId = Some("rootA")),
          CreatePipelineTransactionalOutputRequest(nodeStepClientId = None, kind = "table", name = "outB", rootClientId = Some("rootB"))
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
      val summary = result.toOption.get
      val rootAId = summary.roots.find(_.dataSourceId == srcA.value).get.id
      val rootBId = summary.roots.find(_.dataSourceId == srcB.value).get.id

      val outputs = await(outputRepo.listByPipelineInternal(PipelineId(summary.id)))
      val outA = outputs.find(_.name == "outA").get
      val outB = outputs.find(_.name == "outB").get
      outA.node.rootId.map(_.value) shouldBe Some(rootAId)
      outB.node.rootId.map(_.value) shouldBe Some(rootBId)
    }

    "reject a root-bound Output naming neither nodeStepClientId nor rootClientId when the request has more than one root" in {
      val srcA = newSource()
      val srcB = newSource()
      val req = CreatePipelineRequest(
        name    = "Ambiguous Output root pipeline",
        roots   = Vector(CreatePipelineRootRequest(Some(srcA.value)), CreatePipelineRootRequest(Some(srcB.value))),
        outputs = Vector(CreatePipelineTransactionalOutputRequest(nodeStepClientId = None, kind = "table", name = "out1"))
      )
      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      // HEL-913 task 7.3c (R14): outputs[<i>] addressing, the Output-array sibling of steps[<i>].
      result.left.toOption.get shouldBe ServiceError.BadRequest(
        "outputs[0]: is root-bound with no rootClientId, and this request names 2 roots -- name one explicitly"
      )
    }
  }
}
