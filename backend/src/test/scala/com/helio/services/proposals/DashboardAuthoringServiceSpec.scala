package com.helio.services.proposals

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.services.panels.PanelCapabilityService
import com.helio.services.proposals.{DashboardAuthoringService, DashboardProposalService}
import com.helio.services.workspace.WorkspaceContextService
import com.helio.infrastructure.ai.{ClaudeApiException, ClaudeClient, ClaudeError, ClaudeFixtures, ClaudeStreamEvent, ClaudeTransport}
import com.helio.api.protocols.proposals.{AuthoringStreamEvent, DashboardAuthoringRequest}
import com.helio.domain.model._
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.scaladsl.{Sink, Source}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import scala.concurrent.duration._
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

/** `DashboardAuthoringService` coverage (HEL-392 tasks.md 5.2/5.3) — a stub `ClaudeTransport`
 *  (zero real network calls, mirrors `ClaudeClientSpec`'s `FakeClaudeTransport`) over a REAL,
 *  embedded-Postgres-backed `WorkspaceContextService`/`PanelCapabilityService`/
 *  `DashboardProposalService` (the same "compose real services over a real DB, stub only the
 *  external boundary" shape `WorkspaceContextServiceSpec`/`PanelCapabilityServiceSpec` already
 *  use) — these three collaborators are `final class`es with no seam to Mockito-mock, so this is
 *  the natural, codebase-consistent way to exercise `DashboardAuthoringService` for real without
 *  ever touching the network.
 *
 *  5.3's streaming coverage (`Progress`/`Status`/terminal `Result`/`Error`) is folded in here per
 *  the task's own "(or folded into 5.2)" note. */
class DashboardAuthoringServiceSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll with TempDirectorySupport with DashboardAuthoringServiceSupport {


  "DashboardAuthoringService.author" should {

    "pass a valid first-attempt proposal through unchanged (1 invocation)" in {
      val user = newUser()
      val dt   = insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport(Vector(cannedResponse(validProposalJson(dt))))
      val service   = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest(goal, None), user))

      result.isRight shouldBe true
      result.map(_.proposal.dashboardName) shouldBe Right("Sales")
      transport.sendInvocations.get() shouldBe 1
    }

    "repair an invalid first attempt and succeed on the second (exactly 2 invocations)" in {
      val user = newUser()
      val dt   = insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport(Vector(
        cannedResponse(invalidProposalJson),
        cannedResponse(validProposalJson(dt))
      ))
      val service = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest(goal, None), user))

      result.isRight shouldBe true
      transport.sendInvocations.get() shouldBe 2
    }

    "fail with 422 after two invalid attempts, never a third" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport(Vector(
        cannedResponse(invalidProposalJson),
        cannedResponse(invalidProposalJson)
      ))
      val service = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest(goal, None), user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.UnprocessableEntity]
      transport.sendInvocations.get() shouldBe 2
    }

    "short-circuit to 422 for an empty workspace, with zero transport invocations" in {
      val user      = newUser() // zero pipeline-output DataTypes for this fresh user
      val transport = new FakeClaudeTransport()
      val service   = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest(goal, None), user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.UnprocessableEntity]
      transport.sendInvocations.get() shouldBe 0
      transport.streamInvocations.get() shouldBe 0
    }

    // HEL-904 task 3.8/3.9: an "output"-kind panel's binding now validates
    // against a real Output, not a DataType — `insertCompanionType` mints a
    // DataType only, never an Output, so it's an ordinary not-found now
    // (there is no "companion" concept for Outputs).
    "reject a binding to a nonexistent Output identically to DashboardProposalService.apply's own rejection" in {
      val user      = newUser()
      insertPipelineOutputType(user) // keeps the workspace non-empty, so the empty-workspace short-circuit doesn't fire
      val companion = insertCompanionType(user)
      val badJson   = validProposalJson(companion)
      val transport = new FakeClaudeTransport(Vector(cannedResponse(badJson), cannedResponse(badJson)))
      val service   = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest(goal, None), user))

      result shouldBe a[Left[_, _]]
      val err = result.swap.toOption.get.serviceError
      err shouldBe a[ServiceError.UnprocessableEntity]
      err.message.toLowerCase should include("not found")
      transport.sendInvocations.get() shouldBe 2
    }

    // HEL-392 fold-in (tasks.md 7.1) — closes the gap where spec.md's "over-budget goal... mapped
    // to 422" scenario existed but no test ever drove ClaudeClient's own GuardrailExceeded path
    // through DashboardAuthoringService (distinct from the empty-workspace short-circuit above,
    // which never reaches ClaudeClient at all).
    "map ClaudeClient's own GuardrailExceeded rejection to 422, with zero transport invocations" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport()
      val service   = newAuthoringService(transport, maxInputTokens = 1)

      val result = await(service.author(DashboardAuthoringRequest(goal, None), user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.UnprocessableEntity]
      transport.sendInvocations.get() shouldBe 0
    }

    // HEL-392 fold-in (tasks.md 7.2) — spec.md's new "Upstream Claude API/transport failures SHALL
    // surface as a Bad Gateway response" Requirement.
    "map a transport ApiError to 502 Bad Gateway" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport(Vector(apiErrorResponse(503, "upstream unavailable")))
      val service   = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest(goal, None), user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.BadGateway]
      transport.sendInvocations.get() shouldBe 1
    }

    // HEL-1636 D6 / 5.7: a refusal is a 502 naming the refusal.
    "map a refusal to 502 Bad Gateway naming the refusal" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport(Vector(Future.successful(ClaudeFixtures.fixture("refusal.json"))))

      val result = await(newAuthoringService(transport).author(DashboardAuthoringRequest(goal, None), user))

      result.swap.toOption.get.serviceError shouldBe a[ServiceError.BadGateway]
      result.swap.toOption.get.serviceError.message should include("declined")
    }

    // HEL-1636 D6 / 5.7: a stream that delivers no text ends in an error event and makes NO repair call.
    "end a stream with blank text in a fail event and make no repair send" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport(streamResponses = Vector(Seq(ClaudeStreamEvent.MessageStop)))

      val events = await(newAuthoringService(transport).authorStreaming(DashboardAuthoringRequest(goal, None), user).runWith(Sink.seq))

      events should have size 1
      events.head shouldBe a[AuthoringStreamEvent.Error]
      transport.sendInvocations.get() shouldBe 0
    }

    "map a transport-level failure (TransportFailure) to 502 Bad Gateway" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport(Vector(transportFailureResponse()))
      val service   = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest(goal, None), user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.BadGateway]
      transport.sendInvocations.get() shouldBe 1
    }
  }


  "DashboardAuthoringService.authorStreaming" should {

    def terminalEvents(events: Seq[AuthoringStreamEvent]): Seq[AuthoringStreamEvent] =
      events.collect { case e @ (_: AuthoringStreamEvent.Result | _: AuthoringStreamEvent.Error) => e }

    "forward text deltas as Progress events, ending in exactly one terminal Result event" in {
      val user = newUser()
      val dt   = insertPipelineOutputType(user)
      val json = validProposalJson(dt)
      val deltas = Seq(
        ClaudeStreamEvent.TextDelta(json.take(json.length / 2)),
        ClaudeStreamEvent.TextDelta(json.drop(json.length / 2)),
        ClaudeStreamEvent.MessageStop
      )
      val transport = new FakeClaudeTransport(streamResponses = Vector(deltas))
      val service   = newAuthoringService(transport)

      val events = await(service.authorStreaming(DashboardAuthoringRequest(goal, None), user).runWith(Sink.seq))

      events.count(_.isInstanceOf[AuthoringStreamEvent.Progress]) shouldBe 2
      val terminal = terminalEvents(events)
      terminal should have size 1
      terminal.head shouldBe a[AuthoringStreamEvent.Result]
      transport.streamInvocations.get() shouldBe 1
      transport.sendInvocations.get() shouldBe 0
    }

    "emit a Status(repairing) event and end with exactly one terminal Result event when the first attempt needs repair" in {
      val user = newUser()
      val dt   = insertPipelineOutputType(user)
      val deltas    = Seq(ClaudeStreamEvent.TextDelta(invalidProposalJson), ClaudeStreamEvent.MessageStop)
      val transport = new FakeClaudeTransport(
        sendResponses   = Vector(cannedResponse(validProposalJson(dt))),
        streamResponses = Vector(deltas)
      )
      val service = newAuthoringService(transport)

      val events = await(service.authorStreaming(DashboardAuthoringRequest(goal, None), user).runWith(Sink.seq))

      events should contain(AuthoringStreamEvent.Status("repairing"))
      val terminal = terminalEvents(events)
      terminal should have size 1
      terminal.head shouldBe a[AuthoringStreamEvent.Result]
      transport.streamInvocations.get() shouldBe 1
      transport.sendInvocations.get() shouldBe 1
    }

    "end with exactly one terminal Error event when the repair attempt also fails, never a third attempt" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val deltas    = Seq(ClaudeStreamEvent.TextDelta(invalidProposalJson), ClaudeStreamEvent.MessageStop)
      val transport = new FakeClaudeTransport(
        sendResponses   = Vector(cannedResponse(invalidProposalJson)),
        streamResponses = Vector(deltas)
      )
      val service = newAuthoringService(transport)

      val events = await(service.authorStreaming(DashboardAuthoringRequest(goal, None), user).runWith(Sink.seq))

      val terminal = terminalEvents(events)
      terminal should have size 1
      terminal.head shouldBe a[AuthoringStreamEvent.Error]
      transport.streamInvocations.get() shouldBe 1
      transport.sendInvocations.get() shouldBe 1
    }

    "short-circuit to a single terminal Error event for an empty workspace, with zero transport invocations" in {
      val user      = newUser()
      val transport = new FakeClaudeTransport()
      val service   = newAuthoringService(transport)

      val events = await(service.authorStreaming(DashboardAuthoringRequest(goal, None), user).runWith(Sink.seq))

      events should have size 1
      events.head shouldBe a[AuthoringStreamEvent.Error]
      transport.sendInvocations.get() shouldBe 0
      transport.streamInvocations.get() shouldBe 0
    }

    // HEL-392 fold-in (tasks.md 7.3, mirrors 7.1) — GuardrailExceeded is rejected by
    // `ClaudeClient.stream` itself (`Source.single(Error(GuardrailExceeded))`, zero real
    // `transport.stream` invocations), a distinct path from the empty-workspace short-circuit
    // above.
    "map ClaudeClient's own GuardrailExceeded rejection to a single terminal Error event, with zero transport invocations" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport()
      val service   = newAuthoringService(transport, maxInputTokens = 1)

      val events = await(service.authorStreaming(DashboardAuthoringRequest(goal, None), user).runWith(Sink.seq))

      events should have size 1
      events.head shouldBe a[AuthoringStreamEvent.Error]
      transport.sendInvocations.get() shouldBe 0
      transport.streamInvocations.get() shouldBe 0
    }

    // HEL-392 fold-in (tasks.md 7.3, mirrors 7.2) — spec.md's new "streaming call's terminal error
    // event reflects the same mapping" Scenario: compares against the ACTUAL buffered-path message
    // (not a hand-duplicated format string), so this stays correct even if the mapping's wording
    // changes later.
    "map a mid-stream ApiError to a single terminal Error event carrying the same message the buffered path maps to" in {
      val user = newUser()
      insertPipelineOutputType(user)

      val bufferedResult = await(newAuthoringService(new FakeClaudeTransport(Vector(apiErrorResponse(503, "upstream unavailable"))))
        .author(DashboardAuthoringRequest(goal, None), user))
      val bufferedMessage = bufferedResult.swap.toOption.get.serviceError.message

      val streamingTransport = new FakeClaudeTransport(
        streamResponses = Vector(Seq(ClaudeStreamEvent.Error(ClaudeError.ApiError(503, "upstream unavailable"))))
      )
      val events = await(newAuthoringService(streamingTransport).authorStreaming(DashboardAuthoringRequest(goal, None), user).runWith(Sink.seq))

      events should have size 1
      events.head shouldBe a[AuthoringStreamEvent.Error]
      events.head.asInstanceOf[AuthoringStreamEvent.Error].message shouldBe bufferedMessage
      streamingTransport.streamInvocations.get() shouldBe 1
      streamingTransport.sendInvocations.get() shouldBe 0
    }

    "map a mid-stream TransportFailure to a single terminal Error event carrying the same message the buffered path maps to" in {
      val user = newUser()
      insertPipelineOutputType(user)

      // ClaudeClient.send's catch-all always maps a non-ClaudeApiException failure to the FIXED
      // literal TransportFailure("Request failed") (see ClaudeClient.scala), regardless of the
      // original exception's own message — so the streamed fake event below uses that exact same
      // literal, making the "same mapped message" comparison meaningful rather than coincidental.
      val bufferedResult = await(newAuthoringService(new FakeClaudeTransport(Vector(transportFailureResponse())))
        .author(DashboardAuthoringRequest(goal, None), user))
      val bufferedMessage = bufferedResult.swap.toOption.get.serviceError.message
      bufferedMessage shouldBe "Request failed"

      val streamingTransport = new FakeClaudeTransport(
        streamResponses = Vector(Seq(ClaudeStreamEvent.Error(ClaudeError.TransportFailure("Request failed"))))
      )
      val events = await(newAuthoringService(streamingTransport).authorStreaming(DashboardAuthoringRequest(goal, None), user).runWith(Sink.seq))

      events should have size 1
      events.head shouldBe a[AuthoringStreamEvent.Error]
      events.head.asInstanceOf[AuthoringStreamEvent.Error].message shouldBe bufferedMessage
      streamingTransport.streamInvocations.get() shouldBe 1
      streamingTransport.sendInvocations.get() shouldBe 0
    }
  }
}
