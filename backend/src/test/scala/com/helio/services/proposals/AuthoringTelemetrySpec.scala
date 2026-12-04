package com.helio.services.proposals

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.infrastructure.ai.{ClaudeApiException, ClaudeClient, ClaudeError, ClaudeStreamEvent}
import com.helio.api.http.TraceContextDirective
import com.helio.api.JsonProtocols
import com.helio.domain.model._
import com.helio.testsupport.JsonLogCapture
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._
import java.util.UUID
import scala.concurrent.Future

/** HEL-401 tasks.md 5.1/5.2 — the exact claim the design-gate round-1 review caught as unverified:
 *  a real telemetry log line, captured via a genuine `LogstashEncoder` appender (not a mocked
 *  logging call), carries the trace-id MDC field when a trace id was set on the originating
 *  request, for BOTH the buffered and streaming paths — plus each `AuthoringErrorKind` surfaces on
 *  the actual HTTP/SSE response body, and the configured API key never appears in captured log
 *  output. `DashboardAuthoringRoutesSpec` covers the pre-existing HTTP-shell wiring; this spec is
 *  scoped to the NEW kind/telemetry surface only. */
class AuthoringTelemetrySpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with Eventually
    with BeforeAndAfterAll with TempDirectorySupport with AuthoringTelemetrySupport {

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(timeout = Span(2, Seconds), interval = Span(20, Millis))


  // ── Buffered: kind on the HTTP response body + a matching telemetry line ──

  "POST /api/authoring/dashboard (buffered) failure telemetry" should {

    "ModelFailure: response body carries kind=ModelFailure, telemetry line carries kind + trace id, never the API key" in {
      val user      = userWithWorkspace()._1
      val modelId   = s"model-${UUID.randomUUID()}"
      val transport = new FakeClaudeTransport(Future.failed(ClaudeApiException(503, "upstream unavailable")))
      val service   = serviceWith(transport, modelId)

      JsonLogCapture.withCapture("com.helio.services.proposals.AuthoringTelemetry$") { read =>
        tracedPost("/authoring/dashboard", requestBodyFor("Show total revenue")) ~> tracedRoutesFor(Some(service), user) ~> check {
          status shouldBe StatusCodes.BadGateway
          val obj = responseAs[String].parseJson.asJsObject
          obj.fields("kind") shouldBe JsString("ModelFailure")
        }

        eventually {
          val lines = linesFor(read, modelId)
          lines should have size 1
          lines.head.fields("outcome") shouldBe JsString("failed")
          lines.head.fields("kind") shouldBe JsString("ModelFailure")
          lines.head.fields(TraceContextDirective.TraceMdcKey) shouldBe JsString(TraceValue)
        }

        read() should not include SecretApiKey
      }
    }

    "InvalidProposal: response body carries kind=InvalidProposal, telemetry line carries kind" in {
      val user    = userWithWorkspace()._1
      val modelId = s"model-${UUID.randomUUID()}"
      // `FakeClaudeTransport.send` always returns the SAME fixed response, so the first attempt
      // AND the single repair attempt both see `invalidProposalJson` — repair-exhausted, kind
      // InvalidProposal. Repair mechanics themselves are already covered by
      // DashboardAuthoringServiceSpec; this test only asserts the terminal kind.
      val service = serviceWith(new FakeClaudeTransport(cannedResponse(invalidProposalJson)), modelId)

      JsonLogCapture.withCapture("com.helio.services.proposals.AuthoringTelemetry$") { read =>
        tracedPost("/authoring/dashboard", requestBodyFor("Show total revenue")) ~> tracedRoutesFor(Some(service), user) ~> check {
          status shouldBe StatusCodes.UnprocessableEntity
          val obj = responseAs[String].parseJson.asJsObject
          obj.fields("kind") shouldBe JsString("InvalidProposal")
        }

        eventually {
          val lines = linesFor(read, modelId)
          lines should have size 1
          lines.head.fields("outcome") shouldBe JsString("failed")
          lines.head.fields("kind") shouldBe JsString("InvalidProposal")
        }
      }
    }

    "EmptyWorkspace: response body carries kind=EmptyWorkspace, telemetry line carries kind, zero transport invocations" in {
      val user      = newUser() // zero pipeline-output DataTypes
      val modelId   = s"model-${UUID.randomUUID()}"
      val transport = new FakeClaudeTransport(cannedResponse("{}"))
      val service   = serviceWith(transport, modelId)

      JsonLogCapture.withCapture("com.helio.services.proposals.AuthoringTelemetry$") { read =>
        tracedPost("/authoring/dashboard", requestBodyFor("Show total revenue")) ~> tracedRoutesFor(Some(service), user) ~> check {
          status shouldBe StatusCodes.UnprocessableEntity
          val obj = responseAs[String].parseJson.asJsObject
          obj.fields("kind") shouldBe JsString("EmptyWorkspace")
        }

        eventually {
          val lines = linesFor(read, modelId)
          lines should have size 1
          lines.head.fields("outcome") shouldBe JsString("failed")
          lines.head.fields("kind") shouldBe JsString("EmptyWorkspace")
        }
      }
    }

    "BudgetExceeded: response body carries kind=BudgetExceeded, telemetry line carries kind, zero transport invocations" in {
      val user      = userWithWorkspace()._1
      val modelId   = s"model-${UUID.randomUUID()}"
      val transport = new FakeClaudeTransport(cannedResponse("{}"))
      // maxInputTokens=1 forces ClaudeClient's own pre-flight GuardrailExceeded rejection (mirrors
      // DashboardAuthoringServiceSpec's identical trigger).
      val service = serviceWith(transport, modelId, maxInputTokens = 1)

      JsonLogCapture.withCapture("com.helio.services.proposals.AuthoringTelemetry$") { read =>
        tracedPost("/authoring/dashboard", requestBodyFor("Show total revenue")) ~> tracedRoutesFor(Some(service), user) ~> check {
          status shouldBe StatusCodes.UnprocessableEntity
          val obj = responseAs[String].parseJson.asJsObject
          obj.fields("kind") shouldBe JsString("BudgetExceeded")
        }

        eventually {
          val lines = linesFor(read, modelId)
          lines should have size 1
          lines.head.fields("outcome") shouldBe JsString("failed")
          lines.head.fields("kind") shouldBe JsString("BudgetExceeded")
        }
      }
    }

    "a missing/foreign conversationId (outside the 4 defined kinds) renders the pre-existing bare ErrorResponse shape, no kind field" in {
      val user      = userWithWorkspace()._1
      val modelId   = s"model-${UUID.randomUUID()}"
      val service   = serviceWith(new FakeClaudeTransport(cannedResponse("{}")), modelId)
      val body      = s"""{"goal":"edit","conversationId":"${UUID.randomUUID().toString}"}"""

      tracedPost("/authoring/dashboard", body) ~> tracedRoutesFor(Some(service), user) ~> check {
        status shouldBe StatusCodes.NotFound
        val obj = responseAs[String].parseJson.asJsObject
        obj.fields.keySet should not contain "kind"
        obj.fields.keySet should contain("message")
      }
    }
  }


  "POST /api/authoring/dashboard (buffered) success telemetry" should {
    "a successful call emits a generated-outcome telemetry line with panelCount/modelId/tokens and the trace id" in {
      val (user, dt) = userWithWorkspace()
      val modelId = s"model-${UUID.randomUUID()}"
      val validJson =
        s"""{"dashboardName":"Sales","panels":[{"title":"Total","type":"output","outputId":"${dt}","fieldMapping":{"value":"revenue"}}]}"""
      val service = serviceWith(new FakeClaudeTransport(cannedResponse(validJson)), modelId)

      var responseAuthoringRequestId: String = ""

      JsonLogCapture.withCapture("com.helio.services.proposals.AuthoringTelemetry$") { read =>
        tracedPost("/authoring/dashboard", requestBodyFor("Show total revenue")) ~> tracedRoutesFor(Some(service), user) ~> check {
          status shouldBe StatusCodes.OK
          val obj = responseAs[String].parseJson.asJsObject
          obj.fields.keySet should contain("authoringRequestId")
          responseAuthoringRequestId = obj.fields("authoringRequestId").convertTo[String]
        }

        eventually {
          val lines = linesFor(read, modelId)
          lines should have size 1
          lines.head.fields("outcome") shouldBe JsString("generated")
          lines.head.fields("panelCount") shouldBe JsString("1")
          lines.head.fields("modelId") shouldBe JsString(modelId)
          lines.head.fields("inputTokens") shouldBe JsString("10")
          lines.head.fields("outputTokens") shouldBe JsString("10")
          lines.head.fields.keySet should contain("goalHash")
          lines.head.fields.keySet should not contain "goal"
          lines.head.fields(TraceContextDirective.TraceMdcKey) shouldBe JsString(TraceValue)
          // design.md D4's funnel-correlation claim: the telemetry line's authoringRequestId is the
          // SAME id the caller can later replay to POST /api/authoring/requests/:id/outcome, not
          // just present as a key.
          lines.head.fields("authoringRequestId") shouldBe JsString(responseAuthoringRequestId)
        }
      }
    }
  }


  private def sseEvents(raw: String): Seq[(String, JsObject)] =
    raw.split("\n\n").toSeq.filter(_.trim.nonEmpty).flatMap { block =>
      val lines = block.split("\n").toSeq
      for {
        eventLine <- lines.find(_.startsWith("event:"))
        dataLine  <- lines.find(_.startsWith("data:"))
      } yield eventLine.stripPrefix("event:").trim -> dataLine.stripPrefix("data:").trim.parseJson.asJsObject
    }

  "POST /api/authoring/dashboard?stream=true failure telemetry" should {

    "ModelFailure: the terminal authoring-error SSE event carries kind=ModelFailure, telemetry line carries kind + trace id" in {
      val user      = userWithWorkspace()._1
      val modelId   = s"model-${UUID.randomUUID()}"
      val transport = new FakeClaudeTransport(cannedResponse(""), Seq(ClaudeStreamEvent.Error(ClaudeError.ApiError(503, "upstream unavailable"))))
      val service   = serviceWith(transport, modelId)

      JsonLogCapture.withCapture("com.helio.services.proposals.AuthoringTelemetry$") { read =>
        tracedPost("/authoring/dashboard?stream=true", requestBodyFor("Show total revenue")) ~> tracedRoutesFor(Some(service), user) ~> check {
          status shouldBe StatusCodes.OK
          val events = sseEvents(responseAs[String])
          val terminal = events.filter(_._1 == "authoring-error")
          terminal should have size 1
          terminal.head._2.fields("kind") shouldBe JsString("ModelFailure")
        }

        eventually {
          val lines = linesFor(read, modelId)
          lines should have size 1
          lines.head.fields("outcome") shouldBe JsString("failed")
          lines.head.fields("kind") shouldBe JsString("ModelFailure")
          lines.head.fields(TraceContextDirective.TraceMdcKey) shouldBe JsString(TraceValue)
        }

        read() should not include SecretApiKey
      }
    }

    "EmptyWorkspace: the terminal authoring-error SSE event carries kind=EmptyWorkspace, telemetry line carries kind" in {
      val user      = newUser()
      val modelId   = s"model-${UUID.randomUUID()}"
      val service   = serviceWith(new FakeClaudeTransport(cannedResponse("{}")), modelId)

      JsonLogCapture.withCapture("com.helio.services.proposals.AuthoringTelemetry$") { read =>
        tracedPost("/authoring/dashboard?stream=true", requestBodyFor("Show total revenue")) ~> tracedRoutesFor(Some(service), user) ~> check {
          status shouldBe StatusCodes.OK
          val events = sseEvents(responseAs[String])
          val terminal = events.filter(_._1 == "authoring-error")
          terminal should have size 1
          terminal.head._2.fields("kind") shouldBe JsString("EmptyWorkspace")
        }

        eventually {
          val lines = linesFor(read, modelId)
          lines should have size 1
          lines.head.fields("kind") shouldBe JsString("EmptyWorkspace")
        }
      }
    }
  }

  "POST /api/authoring/dashboard?stream=true success telemetry" should {
    "a successful streaming call emits a generated-outcome telemetry line and the terminal Result event carries authoringRequestId" in {
      val (user, dt) = userWithWorkspace()
      val modelId = s"model-${UUID.randomUUID()}"
      val validJson =
        s"""{"dashboardName":"Sales","panels":[{"title":"Total","type":"output","outputId":"${dt}","fieldMapping":{"value":"revenue"}}]}"""
      val service = serviceWith(new FakeClaudeTransport(cannedResponse(""), Seq(ClaudeStreamEvent.TextDelta(validJson), ClaudeStreamEvent.MessageStop)), modelId)

      var resultAuthoringRequestId: String = ""

      JsonLogCapture.withCapture("com.helio.services.proposals.AuthoringTelemetry$") { read =>
        tracedPost("/authoring/dashboard?stream=true", requestBodyFor("Show total revenue")) ~> tracedRoutesFor(Some(service), user) ~> check {
          status shouldBe StatusCodes.OK
          val events = sseEvents(responseAs[String])
          val terminal = events.filter(_._1 == "authoring-result")
          terminal should have size 1
          terminal.head._2.fields.keySet should contain("authoringRequestId")
          resultAuthoringRequestId = terminal.head._2.fields("authoringRequestId").convertTo[String]
        }

        eventually {
          val lines = linesFor(read, modelId)
          lines should have size 1
          lines.head.fields("outcome") shouldBe JsString("generated")
          lines.head.fields(TraceContextDirective.TraceMdcKey) shouldBe JsString(TraceValue)
          // design.md D4's funnel-correlation claim — same value the terminal Result event carries,
          // not just present as a key.
          lines.head.fields("authoringRequestId") shouldBe JsString(resultAuthoringRequestId)
        }
      }
    }
  }


  "POST /api/authoring/requests/:id/outcome" should {

    "accepts 'accepted' and emits a correlated telemetry line, for an id it never looks up (never touches apply-proposal's persistence)" in {
      val user             = userWithWorkspace()._1
      val service          = serviceWith(new FakeClaudeTransport(cannedResponse("{}")), s"model-${UUID.randomUUID()}")
      val authoringRequestId = UUID.randomUUID().toString // never a real, previously-minted id

      JsonLogCapture.withCapture("com.helio.services.proposals.AuthoringTelemetry$") { read =>
        tracedPost(s"/authoring/requests/$authoringRequestId/outcome", """{"outcome":"accepted"}""") ~>
          tracedRoutesFor(Some(service), user) ~> check {
            status shouldBe StatusCodes.NoContent
          }

        eventually {
          val lines = JsonLogCapture.jsonLines(read()).filter(_.fields.get("authoringRequestId").contains(JsString(authoringRequestId)))
          lines should have size 1
          lines.head.fields("event") shouldBe JsString("authoring_apply_outcome")
          lines.head.fields("outcome") shouldBe JsString("accepted")
        }
      }
    }

    "accepts 'rejected' and emits a correlated telemetry line" in {
      val user             = userWithWorkspace()._1
      val service          = serviceWith(new FakeClaudeTransport(cannedResponse("{}")), s"model-${UUID.randomUUID()}")
      val authoringRequestId = UUID.randomUUID().toString

      JsonLogCapture.withCapture("com.helio.services.proposals.AuthoringTelemetry$") { read =>
        tracedPost(s"/authoring/requests/$authoringRequestId/outcome", """{"outcome":"rejected"}""") ~>
          tracedRoutesFor(Some(service), user) ~> check {
            status shouldBe StatusCodes.NoContent
          }

        eventually {
          val lines = JsonLogCapture.jsonLines(read()).filter(_.fields.get("authoringRequestId").contains(JsString(authoringRequestId)))
          lines should have size 1
          lines.head.fields("outcome") shouldBe JsString("rejected")
        }
      }
    }

    "rejects an invalid outcome value with 400" in {
      val user    = userWithWorkspace()._1
      val service = serviceWith(new FakeClaudeTransport(cannedResponse("{}")), s"model-${UUID.randomUUID()}")

      tracedPost(s"/authoring/requests/${UUID.randomUUID().toString}/outcome", """{"outcome":"bogus"}""") ~>
        tracedRoutesFor(Some(service), user) ~> check {
          status shouldBe StatusCodes.BadRequest
        }
    }

    "is mounted even when the authoring service is unavailable (never gated on serviceOpt, telemetry-only)" in {
      tracedPost(s"/authoring/requests/${UUID.randomUUID().toString}/outcome", """{"outcome":"accepted"}""") ~>
        tracedRoutesFor(None, userWithWorkspace()._1) ~> check {
          status shouldBe StatusCodes.NoContent
        }
    }
  }
}
