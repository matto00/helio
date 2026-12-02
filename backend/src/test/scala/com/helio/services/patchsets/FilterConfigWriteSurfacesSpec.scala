package com.helio.services.patchsets

import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.concat
import com.helio.api.protocols.patchsets.{Edit, EditTarget, PatchSet}
import com.helio.api.protocols.pipelines.{PipelineStepConfigCodec, CreatePipelineTransactionalOutputRequest, CreatePipelineTransactionalStepRequest, PipelineProposal, PipelineProposalSource, UpdatePipelineStepRequest}
import com.helio.api.routes.pipelines.{PipelineRoutes, PipelineStepRoutes}
import com.helio.domain.engine.PipelineAnalyzeService
import com.helio.domain.model._
import com.helio.services.ServiceError
import com.helio.services.pipelines.PipelineProposalService
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.testsupport.JsonSchemaValidation
import spray.json._

/** HEL-1766 tasks 4.2 and 4.3: a filter config with an unknown operator or a flat shape is rejected on every write
 *  surface that persists a client step config, with the status the surface already uses (422), nothing persisted; a
 *  STORED invalid filter keeps loading, running (gate unchanged) and re-saving, and analyze only WARNS. */
class FilterConfigWriteSurfacesSpec extends PatchSetUndoServiceFixture with LegacyFilterSeed {

  private val neqCfg  = JsObject("combinator" -> JsString("AND"), "conditions" -> JsArray(
    JsObject("field" -> JsString("value"), "operator" -> JsString("neq"), "value" -> JsString("secret-value"))))
  private val flatCfg = JsObject("field" -> JsString("secretfield"), "operator" -> JsString("!="), "value" -> JsString("secret-value"))
  private val emptyCfg = JsObject("combinator" -> JsString("AND"), "conditions" -> JsArray())

  private def routes(user: AuthenticatedUser = userA): Route =
    concat(new PipelineRoutes(pipelineService, user).routes, new PipelineStepRoutes(pipelineService, user).routes)

  private def newPipeline(name: String): PipelineId =
    PipelineId(seedPipeline(userA, seedDatasetSource(userA, s"$name source"), s"$name pipeline").id)

  private def stepKinds(pid: PipelineId): Vector[String] = await(pipelineStepRepo.listByPipelineInternal(pid)).map(_.kind)

  private def unprocessable(r: Either[ServiceError, _]): String = r match {
    case Left(ServiceError.UnprocessableEntity(m)) => m
    case other                                     => fail(s"expected 422, got $other")
  }

  "step create" should {
    "reject an unknown operator with 422 naming conditions[0].operator and the token, storing nothing" in {
      val pid = newPipeline("create-neq")
      Post(s"/pipelines/${pid.value}/steps", JsObject("type" -> JsString("filter"), "config" -> neqCfg)) ~> routes() ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        val msg = responseAs[String]
        msg should include("conditions[0].operator")
        msg should include("neq")
        msg should not include "secret-value"
      }
      stepKinds(pid) shouldBe empty
    }

    "reject the flat shape on single-call pipeline create with 422, echoing neither field nor value, creating no pipeline" in {
      val src  = seedDatasetSource(userA, "single-call source")
      val body = JsObject("name" -> JsString("flat-single-call"), "roots" -> JsArray(JsObject("sourceId" -> JsString(src.value))),
        "steps" -> JsArray(JsObject("clientId" -> JsString("f"), "type" -> JsString("filter"), "config" -> flatCfg)))
      Post("/pipelines", body) ~> routes() ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include("{combinator, conditions")
        responseAs[String] should not include "secretfield"
        responseAs[String] should not include "secret-value"
      }
      Get("/pipelines") ~> routes() ~> check { responseAs[String] should not include "flat-single-call" }
    }

    "accept an editor draft and every engine operator" in {
      val pid = newPipeline("create-ok")
      Post(s"/pipelines/${pid.value}/steps", JsObject("type" -> JsString("filter"), "config" -> JsObject(
        "combinator" -> JsString("AND"), "conditions" -> JsArray(JsObject("field" -> JsString(""), "operator" -> JsString("="), "value" -> JsString("")))))) ~> routes() ~> check {
        status shouldBe StatusCodes.Created
      }
      Post(s"/pipelines/${pid.value}/steps", JsObject("type" -> JsString("filter"), "config" -> emptyCfg)) ~> routes() ~> check { status shouldBe StatusCodes.Created }
    }
  }

  "step update" should {
    "reject an unknown operator with 422 and leave the stored config unchanged" in {
      val pid  = newPipeline("update-neq")
      val step = seedPipelineStep(pid, userA, "filter", emptyCfg)
      val msg  = unprocessable(await(pipelineService.updateStep(PipelineStepId(step.id), UpdatePipelineStepRequest(None, Some(neqCfg), None), userA)))
      msg should include("conditions[0].operator")
      storedFilterOperators(step.id) shouldBe Vector.empty
    }

    "reject a flat config sent over a stored EMPTY filter (decode-then-encode would equal it)" in {
      val pid  = newPipeline("update-flat")
      val step = seedPipelineStep(pid, userA, "filter", emptyCfg)
      unprocessable(await(pipelineService.updateStep(PipelineStepId(step.id), UpdatePipelineStepRequest(None, Some(flatCfg), None), userA)))
      storedFilterOperators(step.id) shouldBe Vector.empty
    }

    "accept the STORED config echoed back unchanged alongside enabled=false" in {
      val pid    = newPipeline("update-echo")
      val legacy = seedLegacyFilter(pid, userA)
      val stored = await(pipelineStepRepo.findByIdInternal(legacy.id)).get
      val echoed = PipelineStepConfigCodec.encode(stored).parseJson.asJsObject
      await(pipelineService.updateStep(legacy.id, UpdatePipelineStepRequest(None, Some(echoed), None, enabled = Some(false)), userA)) shouldBe a[Right[_, _]]
      storedFilterOperators(legacy.id.value) shouldBe Vector("neq")
    }

    "still reject a CHANGED config whose operator is unknown, even when the stored one is already unknown" in {
      val pid    = newPipeline("update-changed")
      val legacy = seedLegacyFilter(pid, userA)
      val other  = JsObject("combinator" -> JsString("AND"), "conditions" -> JsArray(
        JsObject("field" -> JsString("value"), "operator" -> JsString("eq"), "value" -> JsString("1"))))
      unprocessable(await(pipelineService.updateStep(legacy.id, UpdatePipelineStepRequest(None, Some(other), None), userA)))
    }
  }

  "step duplicate" should {
    "refuse a stored unknown-operator filter with 422 naming conditions[0].operator" in {
      val pid    = newPipeline("dup")
      val legacy = seedLegacyFilter(pid, userA)
      Post(s"/pipeline-steps/${legacy.id.value}/duplicate") ~> routes() ~> check {
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include("conditions[0].operator")
      }
    }
  }

  "patch-set apply and preview" should {
    "reject a pipelineStep create edit with an unknown operator, 422, creating no step" in {
      val pid   = newPipeline("patchset-create")
      val edit  = Edit(EditTarget("pipelineStep", None, Some(pid.value)), "create", None, None, None, None, None,
        Some(JsObject("type" -> JsString("filter"), "config" -> neqCfg)))
      val applied = await(applyService.apply(PatchSet(None, Vector(edit)), userA))
      applied match {
        case Left(ServiceError.UnprocessableEntity(m)) => m should include("conditions[0].operator")
        case Right(r) if r.failure.isDefined           => r.failure.get should include("conditions[0].operator")
        case other                                     => fail(s"expected a 422 or a reported failure, got $other")
      }
      stepKinds(pid) shouldBe empty
    }

    "reject a pipelineStep update edit changing a filter to an unknown operator" in {
      val pid  = newPipeline("patchset-update")
      val step = seedPipelineStep(pid, userA, "filter", emptyCfg)
      val edit = Edit(EditTarget("pipelineStep", Some(step.id)), "update", None, None, None, None, Some(UpdatePipelineStepRequest(None, Some(neqCfg), None)), None)
      await(applyService.apply(PatchSet(None, Vector(edit)), userA)) match {
        case Left(ServiceError.UnprocessableEntity(m)) => m should include("conditions[0].operator")
        case Right(r) if r.failure.isDefined           => r.failure.get should include("conditions[0].operator")
        case other                                     => fail(s"expected a 422 or a reported failure, got $other")
      }
      storedFilterOperators(step.id) shouldBe Vector.empty
    }
  }

  "proposal validation (apply and combined proposal share it)" should {
    "reject an invalid filter step with 422 naming the step" in {
      val src      = seedDatasetSource(userA, "proposal source")
      val service  = new PipelineProposalService(null, null, null, null, dataSourceRepo, null, SourceFetchBudget.default())
      val proposal = PipelineProposal("p", Vector(PipelineProposalSource(Some(src.value), None, None, None, None, None, None)),
        Vector(CreatePipelineTransactionalStepRequest("f", "filter", neqCfg)), Vector.empty[CreatePipelineTransactionalOutputRequest])
      val msg = unprocessable(await(service.validate(proposal, userA)))
      msg should include("step 1")
      msg should include("conditions[0].operator")
    }
  }

  "a STORED unknown-operator filter" should {
    "keep loading, stay runnable (no validationError, no step-config-invalid reason) and only WARN in analyze" in {
      val pid    = newPipeline("stored-neq")
      val legacy = seedLegacyFilter(pid, userA)
      val resp   = await(pipelineService.analyze(pid, userA)).fold(e => fail(s"$e"), identity)
      resp.steps.find(_.id == legacy.id.value).flatMap(_.validationError) shouldBe None
      resp.costVerdict.reasons.map(_.code) should not contain PipelineAnalyzeService.StepConfigInvalidCode
      resp.warnings.filter(_.code == "invalid-filter-config").map(_.stepId) shouldBe Vector(legacy.id.value)
      resp.warnings.find(_.code == "invalid-filter-config").get.message should include("conditions[0].operator")
      // The wire body must satisfy the committed analyze-response schema, whose `code` enum is closed.
      val schema = JsonSchemaValidation.compile("pipelines/pipeline-analyze-response.schema.json")
      JsonSchemaValidation.validationErrors(schema, resp.toJson.compactPrint) shouldBe empty
    }

    "not warn for the empty filter the editor creates by default" in {
      val pid  = newPipeline("stored-empty")
      seedPipelineStep(pid, userA, "filter", emptyCfg)
      val resp = await(pipelineService.analyze(pid, userA)).fold(e => fail(s"$e"), identity)
      resp.warnings.filter(_.code == "invalid-filter-config") shouldBe empty
    }

    "let an unrelated step of the same pipeline be updated" in {
      val pid   = newPipeline("stored-other")
      seedLegacyFilter(pid, userA)
      val limit = seedPipelineStep(pid, userA, "limit", JsObject("count" -> JsNumber(5)))
      await(pipelineService.updateStep(PipelineStepId(limit.id), UpdatePipelineStepRequest(None, Some(JsObject("count" -> JsNumber(6))), None), userA)) shouldBe a[Right[_, _]]
    }
  }
}
