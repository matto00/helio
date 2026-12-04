package com.helio.services.proposals

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.services.panels.PanelCapabilityService
import com.helio.services.proposals.{AuthoringHistoryBudget, DashboardAuthoringService}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.infrastructure.persistence.proposals.AuthoringConversationRepository
import com.helio.infrastructure.ai.{ClaudeMessage, ClaudeRole, ClaudeStreamEvent}
import com.helio.api.protocols.proposals.{AuthoringDisplayTurn, AuthoringStreamEvent, DashboardAuthoringRequest}
import com.helio.api.protocols.patchsets.PatchSet
import com.helio.domain.model._
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.scaladsl.{Keep, Sink}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.Success
import scala.jdk.CollectionConverters._

/** HEL-1974: the multi-turn conversation and streaming-cancellation tests of [[DashboardAuthoringServiceSpec]]; same subjects,
 *  shared setup in [[DashboardAuthoringServiceSupport]]. */
class DashboardAuthoringServiceConversationSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll with TempDirectorySupport with DashboardAuthoringServiceSupport {

  "DashboardAuthoringService — multi-turn conversations" should {

    "a second turn with conversationId edits the first turn's proposal, re-validated, and the persisted turn count increases" in {
      val user = newUser()
      val dt   = insertPipelineOutputType(user)
      val turn2Json = s"""{"dashboardName":"Sales v2","panels":[{"title":"Total","type":"output","outputId":"${dt}","fieldMapping":{"value":"revenue"}}]}"""
      val transport = new FakeClaudeTransport(Vector(cannedResponse(validProposalJson(dt)), cannedResponse(turn2Json)))
      val service   = newAuthoringService(transport)

      val turn1 = await(service.author(DashboardAuthoringRequest(goal, None), user))
      turn1.isRight shouldBe true
      val conversationId = turn1.toOption.get.conversationId
      conversationId should not be empty

      val turn2 = await(service.author(DashboardAuthoringRequest("Rename it to Sales v2", None, Some(conversationId)), user))

      turn2.isRight shouldBe true
      turn2.map(_.proposal.dashboardName) shouldBe Right("Sales v2")
      turn2.map(_.conversationId) shouldBe Right(conversationId)
      transport.sendInvocations.get() shouldBe 2

      val persisted = await(conversationRepo.findById(AuthoringConversationId(conversationId), user))
      persisted shouldBe defined
      persisted.get.displayTurns should have size 4
      persisted.get.apiHistory   should have size 4
      persisted.get.latestProposal.map(_.dashboardName) shouldBe Some("Sales v2")
    }

    "a continued turn's Claude request carries only the plain follow-up text, never re-embedded grounding" in {
      val user = newUser()
      val dt   = insertPipelineOutputType(user)
      val turn2Json = validProposalJson(dt)
      val transport = new FakeClaudeTransport(Vector(cannedResponse(validProposalJson(dt)), cannedResponse(turn2Json)))
      val service   = newAuthoringService(transport)

      val turn1 = await(service.author(DashboardAuthoringRequest(goal, None), user))
      val conversationId = turn1.toOption.get.conversationId

      await(service.author(DashboardAuthoringRequest("Make it a bar chart", None, Some(conversationId)), user))

      val turn2Request = transport.sendRequests(1)
      val turn2UserMessages = turn2Request.messages.filter(_.role == ClaudeRole.User)
      // Turn 1's own ORIGINAL grounded message legitimately remains part of history and is
      // correctly resent as prior context (that's how a continued conversation works) — the
      // design.md D3 guarantee is narrower: THIS turn's own new message is the plain follow-up
      // text only, never re-embedded grounding on top of it.
      turn2UserMessages.last.content shouldBe "Make it a bar chart"
      turn2Request.messages.count(_.role == ClaudeRole.User) shouldBe 2
    }

    "history-budget trimming: the transport only ever sees the trimmed subset, never the dropped oldest pair" in {
      val user = newUser()
      val dt   = insertPipelineOutputType(user)

      // One deliberately oversized turn-pair (alone comfortably exceeds DefaultMaxHistoryTokens)
      // followed by a small, recent pair — trimming must drop the oldest and keep the newest.
      val oldestPad = "filler " * 30000
      val seeded = seedConversation(
        user,
        apiHistory = Vector(
          ClaudeMessage(ClaudeRole.User, "OLDEST-TURN-MARKER " + oldestPad),
          ClaudeMessage(ClaudeRole.Assistant, "OLDEST-RESPONSE-MARKER"),
          ClaudeMessage(ClaudeRole.User, "NEWEST-TURN-MARKER"),
          ClaudeMessage(ClaudeRole.Assistant, "NEWEST-RESPONSE-MARKER")
        )
      )

      val transport = new FakeClaudeTransport(Vector(cannedResponse(validProposalJson(dt))))
      val service   = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest("one more edit", None, Some(seeded.id.value)), user))

      result.isRight shouldBe true
      val sentMessages = transport.sendRequests.head.messages
      sentMessages.exists(_.content.contains("OLDEST-TURN-MARKER")) shouldBe false
      sentMessages.exists(_.content.contains("OLDEST-RESPONSE-MARKER")) shouldBe false
      sentMessages.exists(_.content.contains("NEWEST-TURN-MARKER")) shouldBe true
      sentMessages.exists(_.content.contains("NEWEST-RESPONSE-MARKER")) shouldBe true
      sentMessages.last.content shouldBe "one more edit"

      // Storage itself is never permanently truncated — the FULL prior history is still there,
      // trimming only ever applied per-call (design.md D4).
      val persisted = await(conversationRepo.findById(seeded.id, user))
      persisted.get.apiHistory.exists(_.content.contains("OLDEST-TURN-MARKER")) shouldBe true
    }

    "an exhausted conversation rejects its next turn with 422 before any Claude call" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val seeded = seedConversation(user, totalTokensUsed = AuthoringHistoryBudget.DefaultMaxConversationTokens)

      val transport = new FakeClaudeTransport()
      val service   = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest("one more edit", None, Some(seeded.id.value)), user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.UnprocessableEntity]
      transport.sendInvocations.get() shouldBe 0
    }

    "a missing conversationId is rejected as NotFound, with zero transport invocations" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport()
      val service   = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest("edit", None, Some(UUID.randomUUID().toString)), user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.NotFound]
      transport.sendInvocations.get() shouldBe 0
    }

    "a conversationId owned by a different user is rejected as NotFound, never continued" in {
      val ownerA = newUser()
      val ownerB = newUser()
      insertPipelineOutputType(ownerB)
      val seeded = seedConversation(ownerA)

      val transport = new FakeClaudeTransport()
      val service   = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest("hijack", None, Some(seeded.id.value)), ownerB))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.NotFound]
      transport.sendInvocations.get() shouldBe 0
    }

    // HEL-411 design.md D3a (tasks.md 5.4) — the symmetric counterpart of
    // RefinementServiceSpec's own cross-flow test: a REFINEMENT conversation's id (latestProposal
    // empty, latestPatchSet populated) must be rejected the SAME "not found" shape an owner
    // mismatch gets when passed to `POST /api/authoring/dashboard`'s own continuation path, and
    // MUST NOT silently reassign that row's latestProposal column via appendTurn's unconditional
    // overwrite.
    "a refinement conversationId passed to authoring continuation is rejected as NotFound, and leaves its latestPatchSet completely unchanged" in {
      val user = newUser()
      insertPipelineOutputType(user)
      val originalPatchSet = PatchSet(Some("Seed refinement"), Vector.empty)
      val now = Instant.now()
      val refinementRecord = AuthoringConversationRepository.AuthoringConversationRecord(
        id              = AuthoringConversationId(UUID.randomUUID().toString),
        ownerId         = user.id,
        apiHistory      = Vector.empty,
        displayTurns    = Vector(AuthoringDisplayTurn("user", "seed")),
        latestProposal  = None,
        latestPatchSet  = Some(originalPatchSet),
        totalTokensUsed = 0,
        createdAt       = now,
        updatedAt       = now
      )
      await(conversationRepo.create(refinementRecord))

      val transport = new FakeClaudeTransport()
      val service   = newAuthoringService(transport)

      val result = await(service.author(DashboardAuthoringRequest("hijack", None, Some(refinementRecord.id.value)), user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.NotFound]
      transport.sendInvocations.get() shouldBe 0

      val stillThere = await(conversationRepo.findById(refinementRecord.id, user))
      stillThere shouldBe defined
      stillThere.get.latestPatchSet shouldBe Some(originalPatchSet)
      stillThere.get.latestProposal shouldBe empty
    }

    "authorStreaming with conversationId continues the conversation and the terminal Result event carries the same conversationId" in {
      val user = newUser()
      val dt   = insertPipelineOutputType(user)
      val turn1Json = validProposalJson(dt)
      val turn2Json = s"""{"dashboardName":"Sales v2","panels":[]}"""
      val turn1Transport = new FakeClaudeTransport(streamResponses = Vector(Seq(ClaudeStreamEvent.TextDelta(turn1Json), ClaudeStreamEvent.MessageStop)))
      val turn1Service   = newAuthoringService(turn1Transport)
      val turn1Events    = await(turn1Service.authorStreaming(DashboardAuthoringRequest(goal, None), user).runWith(Sink.seq))
      val conversationId = turn1Events.collect { case r: AuthoringStreamEvent.Result => r.conversationId }.head

      val turn2Transport = new FakeClaudeTransport(streamResponses = Vector(Seq(ClaudeStreamEvent.TextDelta(turn2Json), ClaudeStreamEvent.MessageStop)))
      val turn2Service   = newAuthoringService(turn2Transport)
      val turn2Events    = await(turn2Service.authorStreaming(DashboardAuthoringRequest("edit", None, Some(conversationId)), user).runWith(Sink.seq))

      val terminal = turn2Events.collect { case r: AuthoringStreamEvent.Result => r }
      terminal should have size 1
      terminal.head.conversationId shouldBe conversationId
      terminal.head.proposal.dashboardName shouldBe "Sales v2"
    }

    "getConversation returns displayTurns/latestProposal for the owner and never leaks to a different user" in {
      val user  = newUser()
      val other = newUser()
      val dt    = insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport(Vector(cannedResponse(validProposalJson(dt))))
      val service   = newAuthoringService(transport)

      val turn1 = await(service.author(DashboardAuthoringRequest(goal, None), user))
      val conversationId = turn1.toOption.get.conversationId

      val ownerView = await(service.getConversation(AuthoringConversationId(conversationId), user))
      ownerView.isRight shouldBe true
      val view = ownerView.toOption.get
      view.conversationId shouldBe conversationId
      view.displayTurns should have size 2
      view.displayTurns.head.role shouldBe "user"
      view.displayTurns.head.text shouldBe goal
      view.displayTurns.last.role shouldBe "assistant"
      view.latestProposal.map(_.dashboardName) shouldBe Some("Sales")

      val otherView = await(service.getConversation(AuthoringConversationId(conversationId), other))
      otherView shouldBe a[Left[_, _]]
      otherView.swap.toOption.get shouldBe a[ServiceError.NotFound]
    }
  }

  // HEL-1609: a stream cancelled before grounding / conversation load completes must never
  // reach the transport. Deterministic (no sleeps): the gate repo parks grounding at a known
  // point, the test cancels, waits for the stage to observe it, releases the gate and drains the
  // service's single-thread EC to quiescence, then asserts the transport count.
  "DashboardAuthoringService.authorStreaming cancellation (HEL-1609)" should {

    def gatedOutputRepo(ec: ExecutionContext, reached: Promise[Unit], gate: Promise[Option[Output]]): OutputRepository =
      new OutputRepository(new DbContext(db, db))(ec) {
        override def findByIdOwned(id: OutputId, user: AuthenticatedUser): Future[Option[Output]] = {
          reached.trySuccess(())
          gate.future
        }
      }

    def gatedConversationRepo(reached: Promise[Unit], gate: Promise[Option[AuthoringConversationRepository.AuthoringConversationRecord]]): AuthoringConversationRepository =
      new AuthoringConversationRepository(new DbContext(db, db)) {
        override def findById(id: AuthoringConversationId, user: AuthenticatedUser): Future[Option[AuthoringConversationRepository.AuthoringConversationRecord]] = {
          reached.trySuccess(())
          gate.future
        }
      }

    def okStream(json: String): Vector[Seq[ClaudeStreamEvent]] =
      Vector(Seq(ClaudeStreamEvent.TextDelta(json), ClaudeStreamEvent.MessageStop))

    "make no transport call when the stream is cancelled before grounding completes (first turn)" in {
      val user = newUser()
      val dt   = insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport(streamResponses = okStream(validProposalJson(dt)))
      val testEc    = new DrainableEc
      try {
        val reached = Promise[Unit]()
        val gate    = Promise[Option[Output]]()
        val capSvc  = new PanelCapabilityService(gatedOutputRepo(testEc, reached, gate), null)(testEc)
        val service = newAuthoringService(transport, capabilityService = capSvc, serviceEc = testEc)

        val (termination, queue) = service.authorStreaming(DashboardAuthoringRequest(goal, None), user)
          .watchTermination()(Keep.right).toMat(Sink.queue[AuthoringStreamEvent]())(Keep.both).run()
        await(reached.future)
        queue.cancel()
        await(termination.transform(Success(_)))
        gate.success(None)
        testEc.drainToQuiescence()

        transport.streamInvocations.get() shouldBe 0
        transport.sendInvocations.get() shouldBe 0
      } finally testEc.shutdown()
    }

    "make no transport call when the stream is cancelled before the conversation loads (continued turn)" in {
      val user   = newUser()
      val seeded = seedConversation(user)
      val transport = new FakeClaudeTransport(streamResponses = okStream("""{"dashboardName":"v2","panels":[]}"""))
      val testEc    = new DrainableEc
      try {
        val reached = Promise[Unit]()
        val gate    = Promise[Option[AuthoringConversationRepository.AuthoringConversationRecord]]()
        val service = newAuthoringService(transport, conversations = gatedConversationRepo(reached, gate), serviceEc = testEc)

        val (termination, queue) = service
          .authorStreaming(DashboardAuthoringRequest("edit", None, Some(seeded.id.value)), user)
          .watchTermination()(Keep.right).toMat(Sink.queue[AuthoringStreamEvent]())(Keep.both).run()
        await(reached.future)
        queue.cancel()
        await(termination.transform(Success(_)))
        // Some(record) so a live stream WOULD proceed to the model call; None would short-circuit.
        gate.success(Some(seeded))
        testEc.drainToQuiescence()

        transport.streamInvocations.get() shouldBe 0
        transport.sendInvocations.get() shouldBe 0
      } finally testEc.shutdown()
    }

    "still deliver the terminal Result with exactly one transport call when the client reads the stream (first turn, gated)" in {
      val user = newUser()
      val dt   = insertPipelineOutputType(user)
      val transport = new FakeClaudeTransport(streamResponses = okStream(validProposalJson(dt)))
      val testEc    = new DrainableEc
      try {
        val reached = Promise[Unit]()
        val gate    = Promise[Option[Output]]()
        val capSvc  = new PanelCapabilityService(gatedOutputRepo(testEc, reached, gate), null)(testEc)
        val service = newAuthoringService(transport, capabilityService = capSvc, serviceEc = testEc)

        val eventsF = service.authorStreaming(DashboardAuthoringRequest(goal, None), user).runWith(Sink.seq)
        await(reached.future)
        gate.success(None)
        val events = await(eventsF)

        events.collect { case r: AuthoringStreamEvent.Result => r } should have size 1
        transport.streamInvocations.get() shouldBe 1
      } finally testEc.shutdown()
    }

    "still deliver the terminal Result with exactly one transport call when the client reads the stream (continued turn, gated)" in {
      val user   = newUser()
      val seeded = seedConversation(user)
      val transport = new FakeClaudeTransport(streamResponses = okStream("""{"dashboardName":"v2","panels":[]}"""))
      val testEc    = new DrainableEc
      try {
        val reached = Promise[Unit]()
        val gate    = Promise[Option[AuthoringConversationRepository.AuthoringConversationRecord]]()
        val service = newAuthoringService(transport, conversations = gatedConversationRepo(reached, gate), serviceEc = testEc)

        val eventsF = service.authorStreaming(DashboardAuthoringRequest("edit", None, Some(seeded.id.value)), user).runWith(Sink.seq)
        await(reached.future)
        gate.success(Some(seeded))
        val events = await(eventsF)

        events.collect { case r: AuthoringStreamEvent.Result => r } should have size 1
        transport.streamInvocations.get() shouldBe 1
      } finally testEc.shutdown()
    }
  }
}
