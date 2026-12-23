package com.helio.api.routes.pipelines

import com.helio.testsupport.{RequestCpu, SameHashNames}
import org.apache.pekko.http.scaladsl.model.{HttpRequest, StatusCode, StatusCodes}
import spray.json._

/** HEL-2221: a pipeline proposal (validate, apply and analyze) naming more than 8 client ids, inline REST `headers`/`parameters` names or step-config names that
 *  share one hash code is refused (400 for client ids and inline-source names, 422 for a step config, the plain `ErrorResponse`, no name quoted) and 8 are not
 *  refused for it. `analyze-proposal` does not run `validateStructure`, so it has its own probe: 16,000 client ids answer in a fraction of a hashed map's CPU. */
class ProposalSameHashRoutesSpec extends PipelineApplyProposalSpecBase {

  private val names9 = SameHashNames.sameHash(9)

  private def stepJson(clientId: String): JsValue =
    JsObject("clientId" -> JsString(clientId), "type" -> JsString("limit"), "config" -> JsObject("count" -> JsNumber(5)))

  private def proposal(root: JsValue, steps: Seq[JsValue]): String =
    JsObject("pipelineName" -> JsString("Same Hash"), "roots" -> JsArray(root), "steps" -> JsArray(steps.toVector), "outputs" -> JsArray.empty).compactPrint

  private val staticRoot: JsValue = JsObject("sourceId" -> JsString(existingSourceId))

  /** A root that resolves with no lookup, so a proposal that is NOT refused goes on to build its client-id maps (the existing-source root answers 404 first). */
  private val inlineRoot: JsValue =
    JsObject("type" -> JsString("static"), "name" -> JsString("Inline"), "config" -> JsObject(
      "columns" -> JsArray(JsObject("name" -> JsString("a"), "type" -> JsString("string"))),
      "rows"    -> JsArray(JsArray(JsString("x")))))

  private def restRoot(field: String, names: Seq[String]): JsValue =
    JsObject(
      "type"   -> JsString("rest_api"),
      "name"   -> JsString("r"),
      "config" -> JsObject("url" -> JsString(RestSuccessUrl), field -> RequestCpu.jsonObject(names.map(n => n -> (JsString("v"): JsValue))))
    )

  private def post(path: String, body: String): HttpRequest =
    Post(path, json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  private def refused(path: String, body: String, expected: StatusCode): Unit =
    post(path, body) ~> routes ~> check {
      status shouldBe expected
      val text = responseAs[String]
      text should include("hash code")
      names9.foreach(n => text should not include n)
    }

  private def notRefusedForHash(path: String, body: String): Unit =
    post(path, body) ~> routes ~> check { responseAs[String] should not include "hash code" }

  "POST /api/pipelines/validate-proposal" should {
    "refuse nine same-hash step client ids with 400 and accept eight" in {
      refused("/api/pipelines/validate-proposal", proposal(staticRoot, names9.map(stepJson)), StatusCodes.BadRequest)
      notRefusedForHash("/api/pipelines/validate-proposal", proposal(staticRoot, names9.take(8).map(stepJson)))
    }

    "refuse nine same-hash inline REST header names, and nine parameter names, with 400 and accept eight" in {
      Seq("headers", "parameters").foreach { field =>
        refused("/api/pipelines/validate-proposal", proposal(restRoot(field, names9), Nil), StatusCodes.BadRequest)
        notRefusedForHash("/api/pipelines/validate-proposal", proposal(restRoot(field, names9.take(8)), Nil))
      }
    }

    "refuse a step config naming nine same-hash fields with 422" in {
      val rename = JsObject("clientId" -> JsString("s1"), "type" -> JsString("rename"),
        "config" -> JsObject("renames" -> RequestCpu.jsonObject(names9.map(n => n -> (JsString("x"): JsValue)))))
      refused("/api/pipelines/validate-proposal", proposal(staticRoot, Vector(rename)), StatusCodes.UnprocessableEntity)
    }
  }

  "POST /api/pipelines/apply-proposal" should {
    "refuse nine same-hash client ids with 400 and create nothing" in {
      val (sources, pipelines) = (dataSourceCount(), pipelineCount())
      refused("/api/pipelines/apply-proposal", proposal(staticRoot, names9.map(stepJson)), StatusCodes.BadRequest)
      dataSourceCount() shouldBe sources
      pipelineCount() shouldBe pipelines
    }
  }

  private def staticRootWith(columns: Seq[String]): JsValue =
    JsObject("type" -> JsString("static"), "name" -> JsString("Inline"), "config" -> JsObject(
      "columns" -> JsArray(columns.map(c => JsObject("name" -> JsString(c), "type" -> JsString("string")): JsValue).toVector),
      "rows"    -> JsArray.empty))

  private def renameStepOf(keys: Seq[String]): JsValue =
    JsObject("clientId" -> JsString("s1"), "type" -> JsString("rename"),
      "config" -> JsObject("renames" -> RequestCpu.jsonObject(keys.map(k => k -> (JsString("x"): JsValue)))))

  "validate, apply and analyze of a proposal with same-hash inline static columns" should {
    "refuse nine columns with 400 on every route and not refuse eight for their hash codes" in {
      Seq("validate-proposal", "apply-proposal", "analyze-proposal").foreach { route =>
        refused(s"/api/pipelines/$route", proposal(staticRootWith(names9), Nil), StatusCodes.BadRequest)
        notRefusedForHash(s"/api/pipelines/$route", proposal(staticRootWith(names9.take(8)), Nil))
      }
    }
  }

  "POST /api/pipelines/analyze-proposal (names in step configs)" should {
    "refuse nine same-hash config names with 400 and not refuse eight for their hash codes" in {
      refused("/api/pipelines/analyze-proposal", proposal(inlineRoot, Vector(renameStepOf(names9))), StatusCodes.BadRequest)
      notRefusedForHash("/api/pipelines/analyze-proposal", proposal(inlineRoot, Vector(renameStepOf(names9.take(8)))))
    }

    "refuse column names and config names that are each under the limit but together over it" in {
      refused("/api/pipelines/analyze-proposal", proposal(staticRootWith(names9.take(5)), Vector(renameStepOf(names9.drop(5)))), StatusCodes.BadRequest)
    }
  }

  "POST /api/pipelines/analyze-proposal" should {
    "refuse nine same-hash step client ids with 400 and accept eight" in {
      refused("/api/pipelines/analyze-proposal", proposal(inlineRoot, names9.map(stepJson)), StatusCodes.BadRequest)
      notRefusedForHash("/api/pipelines/analyze-proposal", proposal(inlineRoot, names9.take(8).map(stepJson)))
    }

    "refuse 16,000 same-hash step client ids in a fraction of the CPU a hashed set of them costs" in {
      val steps = SameHashNames.sameHash(RequestCpu.Probe).map(stepJson)
      val body  = proposal(inlineRoot, steps)
      val (_, ms) = RequestCpu.best("analyze-proposal, 16,000 same-hash client ids") {
        post("/api/pipelines/analyze-proposal", body) ~> routes ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[String] should include("hash code")
        }
      }
      ms should be <= RequestCpu.BudgetMs
    }
  }
}
