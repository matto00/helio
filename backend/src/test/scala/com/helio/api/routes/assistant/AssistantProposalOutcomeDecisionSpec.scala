package com.helio.api.routes.assistant

import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import java.time.Instant
import scala.concurrent.Future
import scala.concurrent.ExecutionContext.Implicits.global

/** HEL-2043: everything around the apply that is not the apply itself: reject, a superseded proposal, the 404 and
 *  400 refusals, the outcome on every conversation response (D5) and `interrupted` (D6). */
class AssistantProposalOutcomeDecisionSpec extends AssistantProposalOutcomeSpecBase {

  private def body(proposal: String) = s"""{"proposal":$proposal}"""
  private def code(r: String): Option[String] = r.parseJson.asJsObject.fields.get("code").map(_.convertTo[String])

  "rejecting a proposal" should {
    "record `rejected`, create nothing, and make a later apply a 409" in {
      val conv = newConversation()
      seedProposal(conv, "tu_rej", "propose_dashboard", dashboardProposal("Rejected Board"))
      val before = counts()
      rejectReq(conv, "tu_rej") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields("outcome").asJsObject.fields("status") shouldBe JsString("rejected")
      }
      counts() shouldBe before
      applyReq(conv, "tu_rej", body(dashboardProposal("Rejected Board"))) ~> routes ~> check {
        status shouldBe StatusCodes.Conflict
        responseAs[String].parseJson.asJsObject.fields("outcome").asJsObject.fields("status") shouldBe JsString("rejected")
      }
      counts() shouldBe before
    }

    "answer 409 with the applied outcome when the proposal was already applied" in {
      val conv = newConversation()
      seedProposal(conv, "tu_rej2", "propose_dashboard", dashboardProposal("Applied Then Rejected"))
      applyReq(conv, "tu_rej2", body(dashboardProposal("Applied Then Rejected"))) ~> routes ~> check { status shouldBe StatusCodes.OK }
      rejectReq(conv, "tu_rej2") ~> routes ~> check {
        status shouldBe StatusCodes.Conflict
        responseAs[String].parseJson.asJsObject.fields("outcome").asJsObject.fields("status") shouldBe JsString("applied")
      }
    }

    "turn a retryable `failed` into `rejected`" in {
      val conv = newConversation()
      val bad  = """{"dashboardName":"","panels":[]}"""
      seedProposal(conv, "tu_rej3", "propose_dashboard", bad)
      applyReq(conv, "tu_rej3", body(bad)) ~> routes ~> check { status shouldBe StatusCodes.OK }
      rejectReq(conv, "tu_rej3") ~> routes ~> check {
        responseAs[String].parseJson.asJsObject.fields("outcome").asJsObject.fields("status") shouldBe JsString("rejected")
      }
    }
  }

  "a superseded proposal" should {
    "answer 409 PROPOSAL_REPLACED on apply and reject, recording and creating nothing" in {
      val conv = newConversation()
      seedProposal(conv, "tu_old", "propose_dashboard", dashboardProposal("Old"))
      seedProposal(conv, "tu_new", "propose_dashboard", dashboardProposal("New"))
      val before = counts()
      applyReq(conv, "tu_old", body(dashboardProposal("Old"))) ~> routes ~> check {
        status shouldBe StatusCodes.Conflict
        code(responseAs[String]) shouldBe Some("PROPOSAL_REPLACED")
      }
      rejectReq(conv, "tu_old") ~> routes ~> check {
        status shouldBe StatusCodes.Conflict
        code(responseAs[String]) shouldBe Some("PROPOSAL_REPLACED")
      }
      counts() shouldBe before
      outcomeRows(conv) shouldBe 0
    }
  }

  "an id that is not a successful proposal of a conversation the caller owns" should {
    "be a 404 and record nothing, for an unknown id, an errored result, a foreign conversation, and repeated ids" in {
      val conv = newConversation()
      applyReq(conv, "no_such", body(dashboardProposal("X"))) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
      appendRawUse(conv, "tu_err", "propose_dashboard", dashboardProposal("E"))
      appendRawResult(conv, "tu_err", "refused", isError = true)
      applyReq(conv, "tu_err", body(dashboardProposal("E"))) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
      applyReq("00000000-0000-0000-0000-00000000dead", "tu_x", body(dashboardProposal("X"))) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
      // a repeated tool_use id and a repeated tool_result id are never a proposal
      seedProposal(conv, "tu_dup", "propose_dashboard", dashboardProposal("D"))
      appendRawUse(conv, "tu_dup", "propose_dashboard", dashboardProposal("D2"))
      applyReq(conv, "tu_dup", body(dashboardProposal("D"))) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
      seedProposal(conv, "tu_dup2", "propose_dashboard", dashboardProposal("D"))
      appendRawResult(conv, "tu_dup2", """{"valid":true}""", isError = false)
      applyReq(conv, "tu_dup2", body(dashboardProposal("D"))) ~> routes ~> check { status shouldBe StatusCodes.NotFound }
      outcomeRows(conv) shouldBe 0
    }

    "be a 400 with no row for a body of another kind or one that does not decode" in {
      val conv = newConversation()
      seedProposal(conv, "tu_kind", "propose_dashboard", dashboardProposal("K"))
      val before = counts()
      applyReq(conv, "tu_kind", s"""{"patchSet":{"edits":[]}}""") ~> routes ~> check { status shouldBe StatusCodes.BadRequest }
      applyReq(conv, "tu_kind", """{"proposal":{"panels":"nope"}}""") ~> routes ~> check { status shouldBe StatusCodes.BadRequest }
      counts() shouldBe before
      outcomeRows(conv) shouldBe 0
    }
  }

  "the outcome on conversation responses (D5)" should {
    "be carried by create, GET and the replay of a message, and survive a later message" in {
      var created = JsObject.empty
      authed(Post("/api/assistant-conversations", json("""{"title":"c"}"""))) ~> routes ~> check {
        created = responseAs[String].parseJson.asJsObject
      }
      created.fields("proposalOutcomes") shouldBe JsArray.empty
      val conv = created.fields("id").convertTo[String]
      seedProposal(conv, "tu_d5", "propose_dashboard", dashboardProposal("D5 Board"))
      applyReq(conv, "tu_d5", body(dashboardProposal("D5 Board"))) ~> routes ~> check { status shouldBe StatusCodes.OK }
      outcomeOf(conv, "tu_d5").map(_.fields("status")) shouldBe Some(JsString("applied"))
      appendTurns(conv, Seq("""{"role":"user","content":[{"blockType":"text","text":"thanks"}]}"""))
      outcomeOf(conv, "tu_d5").map(_.fields("status")) shouldBe Some(JsString("applied"))
    }
  }

  "an `applying` outcome older than 30 minutes (D6)" should {
    "read as `interrupted`, refuse apply and reject, and let a late finalize record the true outcome" in {
      val conv = newConversation()
      seedProposal(conv, "tu_int", "propose_dashboard", dashboardProposal("Interrupted Board"))
      GateHooks.hold()
      val first = Future(applyReq(conv, "tu_int", body(dashboardProposal("Interrupted Board"))) ~> routes ~> check(status))
      val deadline = System.currentTimeMillis + 20000
      while (outcomeOf(conv, "tu_int").isEmpty && System.currentTimeMillis < deadline) Thread.sleep(20)
      ageOutcome(conv, "tu_int", Instant.now().minusSeconds(31 * 60))
      val o = outcomeOf(conv, "tu_int").get
      o.fields("status") shouldBe JsString("interrupted")
      o.fields("reason").convertTo[String] should include("did not finish")
      applyReq(conv, "tu_int", body(dashboardProposal("Interrupted Board"))) ~> routes ~> check { status shouldBe StatusCodes.Conflict }
      rejectReq(conv, "tu_int") ~> routes ~> check { status shouldBe StatusCodes.Conflict }
      GateHooks.release()
      await(first) shouldBe StatusCodes.OK
      outcomeOf(conv, "tu_int").map(_.fields("status")) shouldBe Some(JsString("applied"))
    }
  }
}
