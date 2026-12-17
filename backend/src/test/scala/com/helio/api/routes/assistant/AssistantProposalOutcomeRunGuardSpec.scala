package com.helio.api.routes.assistant

import com.helio.services.pipelines.PipelineRunGuardConfig
import org.apache.pekko.http.scaladsl.model.StatusCodes
import spray.json._

/** HEL-2043 D2a: a pipeline proposal that fails AFTER its write started. The run guard here admits no real run at all (a
 *  concurrency cap of 0), so the pipeline is created, its run is refused, and the service rolls the pipeline back. The outcome is
 *  terminal all the same (the known conservative case in design.md: the service gives no completeness signal for its own
 *  rollback), the counts show nothing was left behind, and the retry is refused rather than run a second time. */
class AssistantProposalOutcomeRunGuardSpec extends AssistantProposalOutcomeSpecBase {

  override protected def guardConfig: PipelineRunGuardConfig =
    PipelineRunGuardConfig(rateLimitPerWindow = 1000, rateWindowSeconds = 60, maxConcurrent = 0, concurrencyRetryAfterSeconds = 15, sourceFetchRateLimitPerWindow = 1000)

  private def outcome(r: String) = r.parseJson.asJsObject.fields("outcome").asJsObject

  "a pipeline proposal whose run is refused after the pipeline was created" should {
    "be a terminal `failed` with nothing left behind, and the retry is refused (409), not run again" in {
      val conv = newConversation()
      seedProposal(conv, "tu_g1", "propose_pipeline", pipelineProposal("Guarded Pipe"))
      val before = counts()
      applyReq(conv, "tu_g1", s"""{"proposal":${pipelineProposal("Guarded Pipe")}}""") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        val o = outcome(responseAs[String])
        withClue(o.compactPrint) {
          o.fields("status") shouldBe JsString("failed")
          o.fields("retryable") shouldBe JsFalse
          o.fields("reason").convertTo[String] should include("partly applied")
        }
      }
      counts() shouldBe before // the pipeline and its inline source were rolled back
      val after = counts()
      applyReq(conv, "tu_g1", s"""{"proposal":${pipelineProposal("Guarded Pipe")}}""") ~> routes ~> check { status shouldBe StatusCodes.Conflict }
      counts() shouldBe after
      outcomeRows(conv) shouldBe 1
    }
  }
}
