package com.helio.services.assistant

import com.helio.api.protocols.assistant.ProposalOutcomeLink
import com.helio.api.protocols.patchsets.{Edit, EditOutcome, EditTarget, PatchSet, PatchSetApplyResponse}
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.{ExecutionContext, Future}

/** HEL-2043 (skeptic-final-1): a patch set that APPLIED must stay applied when reading the name of a linked dashboard or
 *  pipeline fails (the lookup throws, or returns a failed Future). The link falls back to a generic label instead of the
 *  whole outcome becoming a terminal failure that hides the success. */
class AssistantProposalLinksLookupSpec extends AnyWordSpec with Matchers with ScalaFutures {
  private implicit val ec: ExecutionContext = ExecutionContext.global
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(5, Seconds), Span(50, Millis))

  private val dashboardId = "d-1"
  private val pipelineId  = "p-1"

  private def panelUpdate: PatchSet =
    PatchSet(summary = None, edits = Vector(Edit(EditTarget("panel", Some("panel-1")), "update", None, None, None, None, None, None)), proposalId = None)

  private def applied(prior: String): PatchSetApplyResponse =
    PatchSetApplyResponse(Vector(EditOutcome(0, "applied", None, Some(prior.parseJson), None)), None)

  "the links of an applied patch set when a name lookup fails" should {
    "keep the link with a generic label when the lookup throws" in {
      val names = LinkNames(_ => throw new RuntimeException("lookup blew up"), _ => Future.successful(None))
      val links = AssistantProposalLinks.forPatch(panelUpdate, applied(s"""{"dashboardId":"$dashboardId"}"""), names).futureValue
      links.links shouldBe Vector(ProposalOutcomeLink("dashboard", dashboardId, "Dashboard"))
    }

    "keep the link with a generic label when the lookup returns a failed Future" in {
      val names = LinkNames(_ => Future.failed(new RuntimeException("db down")), _ => Future.failed(new RuntimeException("db down")))
      val ps = PatchSet(summary = None, edits = Vector(Edit(EditTarget("pipelineStep", Some("s-1")), "update", None, None, None, None, None, None)), proposalId = None)
      val links = AssistantProposalLinks.forPatch(ps, applied(s"""{"pipelineId":"$pipelineId"}"""), names).futureValue
      links.links shouldBe Vector(ProposalOutcomeLink("pipeline", pipelineId, "Pipeline"))
    }

    "still use the stored name when the lookup works" in {
      val names = LinkNames(_ => Future.successful(Some("Sales")), _ => Future.successful(None))
      val links = AssistantProposalLinks.forPatch(panelUpdate, applied(s"""{"dashboardId":"$dashboardId"}"""), names).futureValue
      links.links shouldBe Vector(ProposalOutcomeLink("dashboard", dashboardId, "Sales"))
    }
  }
}
