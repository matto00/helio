package com.helio.api.routes.assistant

import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

import java.nio.file.{Files, Paths}

/** HEL-2043: the server half of the proposal-outcome wire seam. The four bodies the web client handles (the conversation's
 *  `proposalOutcomes`, an apply `200`, a `409` carrying the outcome, a `409 PROPOSAL_REPLACED`) are what the REAL routes
 *  write, normalised (generated ids to placeholders, instants to one fixed instant); the committed copy under
 *  `shared-test-fixtures/assistant-proposal-outcomes/` must equal it. The client half decodes the same files.
 *  Regenerate with `HEL2043_WRITE_FIXTURE=1 sbt "testOnly *AssistantProposalOutcomeSeamSpec"`. */
class AssistantProposalOutcomeSeamSpec extends AssistantProposalOutcomeSpecBase {

  private val dir     = Paths.get("../shared-test-fixtures/assistant-proposal-outcomes")
  private val writing = sys.env.contains("HEL2043_WRITE_FIXTURE")
  private val uuid    = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}".r

  private def normalise(raw: String): String = {
    def norm(v: JsValue): JsValue = v match {
      case JsObject(fs) => JsObject(fs.map { case (k, x) => k -> (if (k == "updatedAt") JsString("2026-01-01T00:00:00Z") else norm(x)) })
      case JsArray(xs)  => JsArray(xs.map(norm))
      case JsString(s)  => JsString(uuid.replaceAllIn(s, "<uuid>"))
      case other        => other
    }
    norm(raw.parseJson).prettyPrint + "\n"
  }

  private def assertFixture(name: String, raw: String): Unit = {
    val actual = normalise(raw)
    val file   = dir.resolve(name)
    if (writing) { Files.createDirectories(dir); Files.writeString(file, actual) }
    else withClue(s"$name (regenerate with HEL2043_WRITE_FIXTURE=1)") { Files.readString(file).parseJson shouldBe actual.parseJson } // parsed, so Prettier's layout of the committed file is free
  }

  "the proposal-outcome bodies" should {
    "equal the committed fixtures" in {
      val conv = newConversation()
      seedProposal(conv, "tu_seam_old", "propose_dashboard", dashboardProposal("Seam Old"))
      seedProposal(conv, "tu_seam", "propose_dashboard", dashboardProposal("Seam Board"))
      val proposal = s"""{"proposal":${dashboardProposal("Seam Board")}}"""
      applyReq(conv, "tu_seam_old", proposal) ~> routes ~> check { status shouldBe StatusCodes.Conflict; assertFixture("conflict-replaced.json", responseAs[String]) }
      applyReq(conv, "tu_seam", proposal) ~> routes ~> check { status shouldBe StatusCodes.OK; assertFixture("apply-200.json", responseAs[String]) }
      applyReq(conv, "tu_seam", proposal) ~> routes ~> check { status shouldBe StatusCodes.Conflict; assertFixture("conflict-outcome.json", responseAs[String]) }
      authed(Get(s"/api/assistant-conversations/$conv")) ~> routes ~> check {
        assertFixture("conversation-outcomes.json", JsObject("proposalOutcomes" -> responseAs[String].parseJson.asJsObject.fields("proposalOutcomes")).compactPrint)
      }
    }
  }
}
