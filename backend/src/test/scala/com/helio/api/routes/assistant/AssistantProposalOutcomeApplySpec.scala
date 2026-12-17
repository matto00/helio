package com.helio.api.routes.assistant

import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import scala.concurrent.Future
import scala.concurrent.ExecutionContext.Implicits.global

/** HEL-2043: applying a dashboard, pipeline or combined proposal through
 *  `POST /api/assistant-conversations/:id/proposals/:toolUseId/apply`, against the REAL services:
 *  the recorded outcome and its links, exactly-once under a real latch, and a failure after the first write
 *  (terminal) versus a refusal before any write (retryable), each with resource counts. */
class AssistantProposalOutcomeApplySpec extends AssistantProposalOutcomeSpecBase {

  private def body(proposal: String) = s"""{"proposal":$proposal}"""
  private def outcome(r: String) = r.parseJson.asJsObject.fields("outcome").asJsObject
  private def linksOf(o: JsObject): Vector[(String, String)] =
    o.fields("links").convertTo[Vector[JsObject]].map(l => l.fields("kind").convertTo[String] -> l.fields("name").convertTo[String])

  "applying a dashboard proposal" should {
    "create the dashboard once and record `applied` with a link to it" in {
      val conv = newConversation()
      seedProposal(conv, "tu_dash", "propose_dashboard", dashboardProposal("Applied Board"))
      val before = counts()
      applyReq(conv, "tu_dash", body(dashboardProposal("Applied Board"))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("applied")
        linksOf(o) shouldBe Vector("dashboard" -> "Applied Board")
      }
      count("dashboards") shouldBe before("dashboards") + 1
      outcomeOf(conv, "tu_dash").map(_.fields("status")) shouldBe Some(JsString("applied"))
    }

    "run exactly one apply when a second apply arrives while the first is held on a latch" in {
      val conv = newConversation()
      seedProposal(conv, "tu_latch", "propose_dashboard", dashboardProposal("Latched Board"))
      val before   = counts()
      val enteredBefore = GateHooks.entered.get
      GateHooks.hold()
      val first = Future(applyReq(conv, "tu_latch", body(dashboardProposal("Latched Board"))) ~> routes ~> check((status, responseAs[String])))
      // the claim row exists only once the first request is inside the latch
      val deadline = System.currentTimeMillis + 20000
      while (GateHooks.entered.get == enteredBefore && System.currentTimeMillis < deadline) Thread.sleep(20)
      GateHooks.entered.get shouldBe enteredBefore + 1
      // refresh mid-apply: the conversation shows `applying`
      outcomeOf(conv, "tu_latch").map(_.fields("status")) shouldBe Some(JsString("applying"))
      // the second apply is refused with the outcome, and never reaches the latch
      applyReq(conv, "tu_latch", body(dashboardProposal("Latched Board"))) ~> routes ~> check {
        status shouldBe StatusCodes.Conflict
        responseAs[String].parseJson.asJsObject.fields("outcome").asJsObject.fields("status") shouldBe JsString("applying")
      }
      GateHooks.entered.get shouldBe enteredBefore + 1
      count("dashboards") shouldBe before("dashboards")
      GateHooks.release()
      val (st, _) = await(first)
      st shouldBe StatusCodes.OK
      count("dashboards") shouldBe before("dashboards") + 1
      outcomeOf(conv, "tu_latch").map(_.fields("status")) shouldBe Some(JsString("applied"))
    }

    "run exactly one of two applies that both passed the early read and race for the claim" in {
      val conv = newConversation()
      seedProposal(conv, "tu_race", "propose_dashboard", dashboardProposal("Race Board"))
      val before       = counts()
      val claimsBefore = GateHooks.claimEntered.get
      GateHooks.holdClaim()
      val a = Future(applyReq(conv, "tu_race", body(dashboardProposal("Race Board"))) ~> routes ~> check(status))
      val b = Future(applyReq(conv, "tu_race", body(dashboardProposal("Race Board"))) ~> routes ~> check(status))
      val deadline = System.currentTimeMillis + 20000
      while (GateHooks.claimEntered.get < claimsBefore + 2 && System.currentTimeMillis < deadline) Thread.sleep(20)
      GateHooks.claimEntered.get shouldBe claimsBefore + 2 // both really are inside the window between the early read and the claim
      GateHooks.releaseClaim()
      Seq(await(a), await(b)) should contain theSameElementsAs Seq(StatusCodes.OK, StatusCodes.Conflict)
      count("dashboards") shouldBe before("dashboards") + 1
      outcomeRows(conv) shouldBe 1
    }

    "never overwrite a row that is no longer `applying` when the apply finishes" in {
      val conv = newConversation()
      seedProposal(conv, "tu_late", "propose_dashboard", dashboardProposal("Late Board"))
      val enteredBefore = GateHooks.entered.get
      GateHooks.hold()
      val first = Future(applyReq(conv, "tu_late", body(dashboardProposal("Late Board"))) ~> routes ~> check(status))
      val deadline = System.currentTimeMillis + 20000
      while (GateHooks.entered.get == enteredBefore && System.currentTimeMillis < deadline) Thread.sleep(20)
      forceOutcomeStatus(conv, "tu_late", "rejected")
      GateHooks.release()
      await(first)
      outcomeOf(conv, "tu_late").map(_.fields("status")) shouldBe Some(JsString("rejected"))
    }

    "answer 409 `applied` for a late second apply and create nothing twice" in {
      val conv = newConversation()
      seedProposal(conv, "tu_twice", "propose_dashboard", dashboardProposal("Twice Board"))
      applyReq(conv, "tu_twice", body(dashboardProposal("Twice Board"))) ~> routes ~> check { status shouldBe StatusCodes.OK }
      val after = counts()
      applyReq(conv, "tu_twice", body(dashboardProposal("Twice Board"))) ~> routes ~> check {
        status shouldBe StatusCodes.Conflict
        responseAs[String].parseJson.asJsObject.fields("outcome").asJsObject.fields("status") shouldBe JsString("applied")
      }
      counts() shouldBe after
    }

    "record a retryable `failed` for a refusal before any write, and let the retry run" in {
      val conv = newConversation()
      val bad  = """{"dashboardName":"","panels":[]}"""
      seedProposal(conv, "tu_pre", "propose_dashboard", bad)
      val before = counts()
      applyReq(conv, "tu_pre", body(bad)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("failed")
        o.fields("retryable") shouldBe JsTrue
        o.fields("reason").convertTo[String] should include("dashboardName")
      }
      counts() shouldBe before
      applyReq(conv, "tu_pre", body(dashboardProposal("Retried Board"))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        outcome(responseAs[String]).fields("status") shouldBe JsString("applied")
      }
      count("dashboards") shouldBe before("dashboards") + 1
      outcomeRows(conv) shouldBe 1
    }

    "record a terminal `failed` when a panel write fails after the dashboard exists, and refuse the retry" in {
      val conv = newConversation()
      seedProposal(conv, "tu_mid", "propose_dashboard", dashboardProposal("Mid Board"))
      val before = counts()
      panelFault.set(true)
      try applyReq(conv, "tu_mid", body(dashboardProposal("Mid Board"))) ~> routes ~> check {
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("failed")
        o.fields("retryable") shouldBe JsFalse
        o.fields("reason").convertTo[String] should include("partly applied")
      } finally panelFault.set(false)
      val afterFail = counts()
      applyReq(conv, "tu_mid", body(dashboardProposal("Mid Board"))) ~> routes ~> check {
        status shouldBe StatusCodes.Conflict
        responseAs[String].parseJson.asJsObject.fields("outcome").asJsObject.fields("retryable") shouldBe JsFalse
      }
      counts() shouldBe afterFail
      afterFail("dashboards") should be >= before("dashboards")
    }
  }

  "applying a pipeline proposal" should {
    "create the pipeline and record `applied` with a link to it" in {
      val conv = newConversation()
      seedProposal(conv, "tu_pipe", "propose_pipeline", pipelineProposal("Applied Pipe"))
      val before = counts()
      applyReq(conv, "tu_pipe", body(pipelineProposal("Applied Pipe"))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("applied")
        linksOf(o) shouldBe Vector("pipeline" -> "Applied Pipe")
      }
      count("pipelines") shouldBe before("pipelines") + 1
    }

    "record a retryable `failed` when the dry run refuses it, creating nothing" in {
      val conv = newConversation()
      val bad  = pipelineProposal("")
      seedProposal(conv, "tu_pipe_bad", "propose_pipeline", bad)
      val before = counts()
      applyReq(conv, "tu_pipe_bad", body(bad)) ~> routes ~> check {
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("failed")
        o.fields("retryable") shouldBe JsTrue
      }
      counts() shouldBe before
    }
  }

  "applying a combined proposal" should {
    "create the pipeline then the dashboard and link both, in that order" in {
      val conv = newConversation()
      seedProposal(conv, "tu_comb", "propose_combined", combinedProposal("Applied Combo"))
      val before = counts()
      applyReq(conv, "tu_comb", body(combinedProposal("Applied Combo"))) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("applied")
        linksOf(o) shouldBe Vector("pipeline" -> "Applied Combo", "dashboard" -> "Applied Combo Board")
      }
      count("pipelines") shouldBe before("pipelines") + 1
      count("dashboards") shouldBe before("dashboards") + 1
    }

    "record a terminal `failed` when the dashboard phase fails, with the pipeline rolled back" in {
      val conv = newConversation()
      seedProposal(conv, "tu_comb_mid", "propose_combined", combinedProposal("Mid Combo"))
      val before = counts()
      // the dashboard phase answers a refusal the services see, so the pipeline phase is rolled back; the outcome is terminal all the same
      panelRefuse.set(true)
      try applyReq(conv, "tu_comb_mid", body(combinedProposal("Mid Combo"))) ~> routes ~> check {
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("failed")
        o.fields("retryable") shouldBe JsFalse
      } finally panelRefuse.set(false)
      count("pipelines") shouldBe before("pipelines")
      count("dashboards") shouldBe before("dashboards")
      val afterFail = counts()
      applyReq(conv, "tu_comb_mid", body(combinedProposal("Mid Combo"))) ~> routes ~> check { status shouldBe StatusCodes.Conflict }
      counts() shouldBe afterFail
    }

    "record a retryable `failed` when the pipeline dry run inside it refuses, creating nothing" in {
      val conv = newConversation()
      val bad  = s"""{"pipeline":${pipelineProposal("")},"dashboard":{"dashboardName":"X","panels":[]}}"""
      seedProposal(conv, "tu_comb_bad", "propose_combined", bad)
      val before = counts()
      applyReq(conv, "tu_comb_bad", body(bad)) ~> routes ~> check {
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("failed")
        o.fields("retryable") shouldBe JsTrue
      }
      counts() shouldBe before
    }
  }
}
