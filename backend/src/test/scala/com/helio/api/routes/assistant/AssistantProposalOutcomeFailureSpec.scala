package com.helio.api.routes.assistant

import org.apache.pekko.http.scaladsl.model.StatusCodes
import slick.jdbc.PostgresProfile.api._
import spray.json._

/** HEL-2043 D2a: what is recorded when an apply fails AFTER it started writing, against the REAL services, counting what exists
 *  afterwards. A set that undid every edit it made is retryable; a failed Future (an exception) is terminal and never leaves the
 *  row `applying`. */
class AssistantProposalOutcomeFailureSpec extends AssistantProposalOutcomeSpecBase with AssistantPatchOutcomeHelpers {

  private def dashboardName(id: String): String =
    await(ctx.withSystemContext(sql"SELECT name FROM dashboards WHERE id = $id".as[String].head))

  /** A rename of one dashboard, then a panel create on another: the second edit is where the failure is injected. */
  private def renameThenPanel(renamed: String, parent: String): String =
    patchSet(renameEdit(renamed, "Renamed By Set"), s"""{"target":{"kind":"panel"},"op":"create","patch":{"dashboardId":"$parent","title":"Added","type":"text"}}""")

  "a patch set that fails part-way" should {
    "be a retryable `failed` when every edit it made was rolled back, leaving the target as it was, and the retry applies" in {
      val renamed = newDashboard("Rolled Back Original")
      val parent  = newDashboard("Rolled Back Parent")
      val conv    = newConversation()
      val edits   = renameThenPanel(renamed, parent)
      seedPatch(conv, "tu_f1", edits)
      panelRefuse.set(true)
      try applyReq(conv, "tu_f1", patchBody(edits)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("failed")
        o.fields("retryable") shouldBe JsTrue
        o.fields("reason").convertTo[String] should not include "partly applied"
      } finally panelRefuse.set(false)
      dashboardName(renamed) shouldBe "Rolled Back Original"
      val panelsBefore = count("panels")
      applyReq(conv, "tu_f1", patchBody(edits)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        outcome(responseAs[String]).fields("status") shouldBe JsString("applied")
      }
      dashboardName(renamed) shouldBe "Renamed By Set"
      count("panels") shouldBe panelsBefore + 1
      outcomeRows(conv) shouldBe 1
    }

    "be a terminal `failed`, never stuck `applying`, when a write throws after an earlier edit applied" in {
      val renamed = newDashboard("Thrown Original")
      val parent  = newDashboard("Thrown Parent")
      val conv    = newConversation()
      val edits   = renameThenPanel(renamed, parent)
      seedPatch(conv, "tu_f2", edits)
      panelFault.set(true)
      try applyReq(conv, "tu_f2", patchBody(edits)) ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("failed")
        o.fields("retryable") shouldBe JsFalse
        o.fields("reason").convertTo[String] should include("partly applied")
      } finally panelFault.set(false)
      outcomeOf(conv, "tu_f2").map(_.fields("status")) shouldBe Some(JsString("failed"))
      // the exception skipped the set's own rollback, which is exactly why a retry would be unsafe
      dashboardName(renamed) shouldBe "Renamed By Set"
      applyReq(conv, "tu_f2", patchBody(edits)) ~> routes ~> check { status shouldBe StatusCodes.Conflict }
    }
  }

  "a dashboard proposal whose write throws" should {
    "be a terminal `failed` that says it stopped unexpectedly, with the dashboard left behind and the retry refused" in {
      val conv = newConversation()
      seedProposal(conv, "tu_f3", "propose_dashboard", dashboardProposal("Thrown Board"))
      val before = counts()
      panelFault.set(true)
      try applyReq(conv, "tu_f3", s"""{"proposal":${dashboardProposal("Thrown Board")}}""") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val o = outcome(responseAs[String])
        o.fields("status") shouldBe JsString("failed")
        o.fields("retryable") shouldBe JsFalse
        o.fields("reason").convertTo[String] should include("failed unexpectedly")
      } finally panelFault.set(false)
      outcomeOf(conv, "tu_f3").map(_.fields("status")) shouldBe Some(JsString("failed"))
      count("dashboards") shouldBe before("dashboards") + 1 // the exception skipped createAll's own cleanup
      val after = counts()
      applyReq(conv, "tu_f3", s"""{"proposal":${dashboardProposal("Thrown Board")}}""") ~> routes ~> check { status shouldBe StatusCodes.Conflict }
      counts() shouldBe after
    }
  }
}
