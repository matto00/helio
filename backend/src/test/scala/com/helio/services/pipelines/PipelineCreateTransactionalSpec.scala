package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, CreatePipelineTransactionalOutputRequest, CreatePipelineTransactionalStepRequest}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.util.UUID

/** HEL-906 (P1.3, task 3.1) — the single-call transactional `POST /api/pipelines` shape:
 *  `steps[]` (with `parentStepId` resolved by request-scoped `clientId`) and `outputs[]`
 *  (with `nodeStepClientId` resolved the same way), built inside ONE database transaction with
 *  the pipeline row itself (cycle 5, coordinator ruling D3 -- a REAL `.transactionally` DBIO
 *  chain via `PipelineRepository.runTransactionally`, not the compensating-delete rollback an
 *  earlier cycle used before the ruling required deleting that pattern outright). The two
 *  rollback tests below were verified failable by mutation during cycle-5 development: splitting
 *  `PipelineCreateTransaction.createTransactional`'s single composed `DBIO` into two separate
 *  `runTransactionally` calls (so the pipeline row insert commits in its OWN transaction before
 *  the step/Output build runs in a second one) makes "roll back the whole call... when a step has
 *  an invalid type" fail with the pipeline row still present -- confirming these tests actually
 *  exercise the transaction boundary, not just the service's Either-return-value plumbing. The
 *  mutation was reverted before this cycle's commit (see execution-progress.md for the full
 *  before/after transcript). */
class PipelineCreateTransactionalSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with PipelineCreateTransactionalSupport {

  "PipelineService.create (single-call transactional shape)" should {

    "build a source-referencing pipeline with a trunk step, a tail step (parentStepId), and two Outputs in one call" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Full pipeline",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest("trunk-1", "select", JsObject("fields" -> Vector("amount", "label").toJson).asJsObject),
          CreatePipelineTransactionalStepRequest("tail-1", "select", JsObject("fields" -> Vector("amount").toJson).asJsObject, parentStepId = Some("trunk-1"))
        ),
        outputs = Vector(
          CreatePipelineTransactionalOutputRequest(nodeStepClientId = None, kind = "table", name = "Source Output"),
          CreatePipelineTransactionalOutputRequest(nodeStepClientId = Some("tail-1"), kind = "metric", name = "Tail Metric",
            config = Some(JsObject("fieldMapping" -> JsObject("value" -> JsString("amount")))))
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
      val pipelineId = PipelineId(result.getOrElse(fail("expected Right")).id)

      val steps = await(pipelineStepRepo.listByPipelineInternal(pipelineId))
      steps should have size 2
      val trunkStep = steps.find(_.parentStepId.isEmpty).getOrElse(fail("expected a root/trunk step"))
      val tailStep  = steps.find(_.parentStepId.contains(trunkStep.id)).getOrElse(fail("expected tail-1 parented under trunk-1"))

      val outputs = await(outputRepo.listByPipelineInternal(pipelineId))
      outputs.map(_.name) should contain theSameElementsAs Vector("Source Output", "Tail Metric")
      outputs.find(_.name == "Tail Metric").get.node.stepId shouldBe Some(tailStep.id)
      outputs.find(_.name == "Source Output").get.node.stepId shouldBe None
    }

    "roll back the whole call (pipeline gone, nothing persisted) when a step has an invalid type" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Rollback on bad step",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest("s1", "not-a-real-step-kind", JsObject.empty)
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]

      val summaries = await(pipelineRepo.listSummaries(owner, None))
      summaries.map(_.name) should not contain "Rollback on bad step"

      import PostgresProfile.api._
      val rawCount = await(db.run(sql"select count(*) from pipelines where name = 'Rollback on bad step'".as[Int].head))
      rawCount shouldBe 0
    }

    // HEL-1104 task 2.3: V107 widens the DB's pipeline_steps_op_check to accept these four
    // write-back op strings, but PipelineStepKind.All (the allow-list the create path checks in
    // `PipelineCreatePreflight.checkStep` and `addStep` checks in `PipelineStepCreate.addStepReporting`) has no entry for any of
    // them yet -- each op's own ticket (HEL-1099/1105/1106/1107) adds it deliberately. This test
    // is at the service boundary that produces the route's real 400, not PipelineAnalyzeService's
    // "Unknown op" (which only fires inside an already-200 analyze response and would pass
    // vacuously here even if the DB accepted the op but the API also wrongly did).
    // HEL-1100 task 3.1: `upsertsource` is now registered (`PipelineStepKind.All` includes it) --
    // its own pinned rejection is flipped below. HEL-1105 task 4.7: `convertformat` is now
    // registered too -- its own pinned rejection is flipped further below (mirrors the
    // `upsertsource` flip). HEL-1106 task 2.3: `analyzewithai` is now registered too -- its own
    // pinned rejection is flipped further below. HEL-1107 task 4.6: `generatetext` is now
    // registered too -- design.md D9's reject-loop (which pinned it as the one remaining
    // unregistered op) is now empty and is replaced by its own accept case below, mirroring the
    // `analyzewithai` flip.

    // HEL-1107 task 4.6: `generatetext` is now a registered, creatable step kind -- a fully
    // valid config over a fresh source succeeds (mirrors the `analyzewithai` flip above). No AI
    // client is wired in this spec's `PipelineService` -- create/write validation never calls
    // the model.
    "accept a 'generatetext' step (registered by HEL-1107)" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name  = "Generatetext now wired",
        roots = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(CreatePipelineTransactionalStepRequest(
          "s1", "generatetext",
          JsObject(
            "inputField"  -> JsString("content"),
            "instruction" -> JsString("Summarize this"),
            "outputField" -> JsString("summary")
          )
        ))
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
    }

    // HEL-1100 task 3.1: `upsertsource` is now a registered, creatable step kind -- an
    // `ExistingSource` target the owner does not own is still rejected (this is the ordinary
    // ownership pre-flight, not the "unwired kind" 400 the removed case above asserted).
    "accept an 'upsertsource' step (registered by HEL-1100) targeting a NewSource" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name  = "Upsertsource now wired",
        roots = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(CreatePipelineTransactionalStepRequest(
          "s1", "upsertsource",
          JsObject(
            "target" -> JsObject("kind" -> JsString("newSource"), "name" -> JsString("upsertsource-e2e-target")),
            "mode"   -> JsString("append")
          )
        ))
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
    }

    // HEL-1105 task 4.7: `convertformat` is now a registered, creatable step kind -- a supported
    // from/to pair over a fresh, empty config succeeds (mirrors the `upsertsource` flip above).
    "accept a 'convertformat' step (registered by HEL-1105)" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name  = "Convertformat now wired",
        roots = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(CreatePipelineTransactionalStepRequest(
          "s1", "convertformat",
          JsObject("field" -> JsString("content"), "from" -> JsString("csv"), "to" -> JsString("json"))
        ))
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
    }

    // HEL-1106 task 2.3: `analyzewithai` is now a registered, creatable step kind -- a fully
    // valid config over a fresh source succeeds (mirrors the `convertformat` flip above). No AI
    // client is wired in this spec's `PipelineService` -- create/write validation never calls
    // the model (design.md D7's "analyze never calls the model" extends to write validation too).
    "accept an 'analyzewithai' step (registered by HEL-1106)" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name  = "Analyzewithai now wired",
        roots = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(CreatePipelineTransactionalStepRequest(
          "s1", "analyzewithai",
          JsObject(
            "inputField"   -> JsString("content"),
            "instruction"  -> JsString("Classify sentiment"),
            "outputSchema" -> Vector(JsObject("name" -> JsString("sentiment"), "type" -> JsString("string"))).toJson
          )
        ))
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
    }

    "roll back the whole call (pipeline AND the already-created step gone) when an Output has a bad fieldMapping slot" in {
      val sourceId = newSource()
      // Give the pipeline a unique tag so we can find the row it created (if any survived the
      // rollback) directly by tag, rather than relying only on the name not appearing in the
      // owner's summary list.
      val tag = s"rollback-probe-${UUID.randomUUID()}"
      val req = CreatePipelineRequest(
        name               = "Rollback on bad output",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        tag                = Some(tag),
        steps = Vector(
          CreatePipelineTransactionalStepRequest("s1", "select", JsObject("fields" -> Vector("amount").toJson).asJsObject)
        ),
        outputs = Vector(
          CreatePipelineTransactionalOutputRequest(nodeStepClientId = Some("s1"), kind = "metric", name = "Bad Output",
            config = Some(JsObject("fieldMapping" -> JsObject("bogusSlot" -> JsString("amount")))))
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]

      val summaries = await(pipelineRepo.listSummaries(owner, Some(tag)))
      summaries shouldBe empty
    }

    "reject (with nothing persisted) a step whose parentStepId references a clientId not present earlier in the request" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Bad parent reference",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest("s1", "select", JsObject("fields" -> Vector("amount").toJson).asJsObject, parentStepId = Some("does-not-exist"))
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      val summaries = await(pipelineRepo.listSummaries(owner, None))
      summaries.map(_.name) should not contain "Bad parent reference"
    }

    "the pre-existing simple create shape (no steps/outputs) is unaffected" in {
      val sourceId = newSource()
      val result = await(service.create(CreatePipelineRequest("Simple", Vector(CreatePipelineRootRequest(Some(sourceId.value)))), owner))
      result shouldBe a[Right[_, _]]
    }

    // ── HEL-907 task 1.4/5.4: per-node fieldMapping grounding ──────────────
    //
    // `newSource()`'s inferredSchema is {amount: float, label: string}. A `select` step that
    // keeps only `amount` PROJECTS a narrower schema at its own node -- `label` is a VALID slot
    // name (OutputBindingSpec accepts `label` for `metric`) but does NOT exist as a column past
    // that select, so grounding must reject it there even though the identical mapping would be
    // accepted at the trunk/source (proving "the tail's own projected schema, not the trunk's").

    "reject an Output on a tail whose fieldMapping references a column the tail's own select step already dropped" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Tail grounding rejection",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest("narrow", "select", JsObject("fields" -> Vector("amount").toJson).asJsObject)
        ),
        outputs = Vector(
          CreatePipelineTransactionalOutputRequest(
            nodeStepClientId = Some("narrow"), kind = "metric", name = "Bad tail mapping",
            config = Some(JsObject("fieldMapping" -> JsObject("value" -> JsString("amount"), "label" -> JsString("label"))))
          )
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.message should include("label")

      // Nothing persisted -- the whole transactional call rolled back, same contract the
      // pre-existing "bad fieldMapping slot" test above already asserts for the sibling defect.
      val summaries = await(pipelineRepo.listSummaries(owner, None))
      summaries.map(_.name) should not contain "Tail grounding rejection"
    }

    "accept the IDENTICAL fieldMapping on an Output attached to the raw source (nodeStepClientId absent), where the column still exists" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Source-attached grounding success",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        // Same narrowing step present in the request (proving the trunk step's own narrower
        // schema is NOT what a source-attached Output is grounded against) -- but the Output
        // below has no nodeStepClientId, so it must be grounded against the SOURCE's own
        // inferredSchema (both `amount` and `label`) instead, per `analyzeNodes` omitting the
        // source from its per-node map (design.md decision 5).
        steps = Vector(
          CreatePipelineTransactionalStepRequest("narrow", "select", JsObject("fields" -> Vector("amount").toJson).asJsObject)
        ),
        outputs = Vector(
          CreatePipelineTransactionalOutputRequest(
            nodeStepClientId = None, kind = "metric", name = "Source-attached mapping",
            config = Some(JsObject("fieldMapping" -> JsObject("value" -> JsString("amount"), "label" -> JsString("label"))))
          )
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
      val pipelineId = PipelineId(result.getOrElse(fail("expected Right")).id)
      val outputs = await(outputRepo.listByPipelineInternal(pipelineId))
      outputs.map(_.name) should contain("Source-attached mapping")
    }

    "reject a source-attached Output (nodeStepClientId absent) whose fieldMapping references a column absent from the source's own inferredSchema" in {
      val sourceId = newSource()
      val req = CreatePipelineRequest(
        name               = "Source-attached grounding rejection",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        outputs = Vector(
          CreatePipelineTransactionalOutputRequest(
            nodeStepClientId = None, kind = "metric", name = "Bad source mapping",
            config = Some(JsObject("fieldMapping" -> JsObject("value" -> JsString("does_not_exist"))))
          )
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.message should include("does_not_exist")
    }

    "reject (with nothing persisted) a join step whose secondaryInput dataSourceId references another owner's data source" in {
      val sourceId = newSource()
      val foreignId = newForeignSource()
      val req = CreatePipelineRequest(
        name               = "Cross-owner join rejection",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest(
            "s1", "join",
            JsObject("secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(foreignId.value)), "joinKey" -> JsString("amount"), "joinType" -> JsString("inner"))
          )
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Left[_, _]]
      val summaries = await(pipelineRepo.listSummaries(owner, None))
      summaries.map(_.name) should not contain "Cross-owner join rejection"

      import PostgresProfile.api._
      val rawCount = await(db.run(sql"select count(*) from pipelines where name = 'Cross-owner join rejection'".as[Int].head))
      rawCount shouldBe 0
    }

    "accept a join step whose secondaryInput dataSourceId references the caller's OWN data source" in {
      val sourceId = newSource()
      val ownSecondSource = newSource()
      val req = CreatePipelineRequest(
        name               = "Own-owner join success",
        roots              = Vector(CreatePipelineRootRequest(Some(sourceId.value))),
        steps = Vector(
          CreatePipelineTransactionalStepRequest(
            "s1", "join",
            JsObject("secondaryInput" -> JsObject("kind" -> JsString("source"), "dataSourceId" -> JsString(ownSecondSource.value)), "joinKey" -> JsString("amount"), "joinType" -> JsString("inner"))
          )
        )
      )

      val result = await(service.create(req, owner))
      result shouldBe a[Right[_, _]]
    }
  }
}
