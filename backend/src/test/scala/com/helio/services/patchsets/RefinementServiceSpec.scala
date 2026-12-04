package com.helio.services.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.ServiceError
import com.helio.services.patchsets.{PatchSetPreviewService, RefinementGrounding, RefinementService}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.proposals.AuthoringConversationRepository
import com.helio.infrastructure.ai.{ClaudeFixtures, ClaudeTransport}
import com.helio.api.protocols.proposals.{AuthoringDisplayTurn, DashboardProposal}
import com.helio.api.protocols.patchsets.{RefinementRequest, RefinementTarget}
import com.helio.domain.model._
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.Future
import scala.jdk.CollectionConverters._

/** `RefinementService` coverage (HEL-411 tasks.md 5.1) — mirrors `DashboardAuthoringServiceSpec`'s
 *  "stub `ClaudeTransport` over a REAL, embedded-Postgres-backed set of services" shape (the same
 *  simplified `DbContext(db, db)` pattern — none of `RefinementGrounding`'s own reads are
 *  RLS-dependent raw SQL, so the dual-pool harness `PatchSetPreviewServiceSpec` uses isn't needed
 *  here either). */
class RefinementServiceSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with BeforeAndAfterAll with TempDirectorySupport with RefinementServiceSupport {

  "RefinementService.refine — dashboard target" should {

    "ground Claude in the dashboard's real current panels and return a preview-clean, persisted PatchSet" in {
      val user  = newUser()
      val dash  = createDashboardFor(user)
      val panel = createPanelFor(dash.id, user)

      val transport = new FakeClaudeTransport(Vector(cannedResponse(panelUpdateJson(panel.id.value, "New title"))))
      val service   = newRefinementService(transport)

      val request = RefinementRequest(RefinementTarget("dashboard", dash.id.value), "rename the panel")
      val result  = await(service.refine(request, user))

      result.isRight shouldBe true
      val response = result.toOption.get
      response.patchSet.edits should have size 1
      response.patchSet.edits.head.target.id shouldBe Some(panel.id.value)
      transport.sendInvocations.get() shouldBe 1

      // Grounding reflects the real panel id + title, not a stale/fabricated one (AC5/spec.md).
      val sentPrompt = transport.sendRequests.head.messages.head.content
      sentPrompt should include(panel.id.value)
      sentPrompt should include("Original title")

      // spec.md "A successful response is preview-clean": preview must accept it verbatim.
      val preview = await(patchSetPreviewService.preview(response.patchSet, user))
      preview.isRight shouldBe true

      val persisted = await(conversationRepo.findById(AuthoringConversationId(response.conversationId), user))
      persisted shouldBe defined
      persisted.get.latestPatchSet shouldBe defined
      persisted.get.latestProposal shouldBe empty
    }

    "mint a server-side proposalId, store the same one, and replace one the model wrote (HEL-1522)" in {
      val user  = newUser()
      val dash  = createDashboardFor(user)
      val panel = createPanelFor(dash.id, user)
      val written = "model-wrote-this"
      val withModelId = panelUpdateJson(panel.id.value, "New title").stripSuffix("}") + s""","proposalId":"$written"}"""

      val service = newRefinementService(new FakeClaudeTransport(Vector(cannedResponse(withModelId))))
      val response = await(service.refine(RefinementRequest(RefinementTarget("dashboard", dash.id.value), "rename the panel"), user)).toOption.get

      val minted = response.patchSet.proposalId.getOrElse(fail("no proposalId minted"))
      minted should not be written
      UUID.fromString(minted).toString shouldBe minted
      val persisted = await(conversationRepo.findById(AuthoringConversationId(response.conversationId), user)).get
      persisted.latestPatchSet.flatMap(_.proposalId) shouldBe Some(minted)
    }

    // HEL-1636 D6: a refusal maps to ModelFailure / 502 naming the refusal.
    "map a refusal to a 502 naming the refusal" in {
      val user = newUser()
      val dash = createDashboardFor(user)
      createPanelFor(dash.id, user)
      val transport = new FakeClaudeTransport(Vector(Future.successful(ClaudeFixtures.fixture("refusal.json"))))

      val result = await(newRefinementService(transport).refine(RefinementRequest(RefinementTarget("dashboard", dash.id.value), "rename the panel"), user))

      result.swap.toOption.get.serviceError shouldBe a[ServiceError.BadGateway]
      result.swap.toOption.get.serviceError.message should include("declined")
    }

    "reject a nonexistent dashboard target before any Claude call" in {
      val user      = newUser()
      val transport = new FakeClaudeTransport()
      val service   = newRefinementService(transport)

      val request = RefinementRequest(RefinementTarget("dashboard", UUID.randomUUID().toString), "do something")
      val result  = await(service.refine(request, user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.NotFound]
      transport.sendInvocations.get() shouldBe 0
    }

    "reject a dashboard target owned by a different, non-sharing user before any Claude call" in {
      val owner     = newUser()
      val stranger  = newUser()
      val dash      = createDashboardFor(owner)
      val transport = new FakeClaudeTransport()
      val service   = newRefinementService(transport)

      val request = RefinementRequest(RefinementTarget("dashboard", dash.id.value), "do something")
      val result  = await(service.refine(request, stranger))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.NotFound]
      transport.sendInvocations.get() shouldBe 0
    }
  }


  "RefinementService.refine — pipeline target" should {

    "ground Claude in the pipeline's real current steps and return a preview-clean PatchSet" in {
      val user       = newUser()
      val pipelineId = createSourceAndPipeline(user)
      val stepId     = addRenameStep(pipelineId, user, "value", "renamed_value")

      val transport = new FakeClaudeTransport(Vector(cannedResponse(pipelineUpdateJson(pipelineId.value, "Renamed pipeline"))))
      val service   = newRefinementService(transport)

      val request = RefinementRequest(RefinementTarget("pipeline", pipelineId.value), "rename this pipeline")
      val result  = await(service.refine(request, user))

      result.isRight shouldBe true
      transport.sendInvocations.get() shouldBe 1
      val sentPrompt = transport.sendRequests.head.messages.head.content
      sentPrompt should include(pipelineId.value)
      sentPrompt should include(stepId)

      val preview = await(patchSetPreviewService.preview(result.toOption.get.patchSet, user))
      preview.isRight shouldBe true
    }
  }


  "RefinementService.refine — validation/repair" should {

    "repair a first attempt that fails PatchSetPreviewService.preview (nonexistent target id) and succeed on the second" in {
      val user  = newUser()
      val dash  = createDashboardFor(user)
      val panel = createPanelFor(dash.id, user)

      val badJson  = panelUpdateJson(UUID.randomUUID().toString, "New title")
      val goodJson = panelUpdateJson(panel.id.value, "New title")
      val transport = new FakeClaudeTransport(Vector(cannedResponse(badJson), cannedResponse(goodJson)))
      val service   = newRefinementService(transport)

      val request = RefinementRequest(RefinementTarget("dashboard", dash.id.value), "rename the panel")
      val result  = await(service.refine(request, user))

      result.isRight shouldBe true
      result.toOption.get.patchSet.edits.head.target.id shouldBe Some(panel.id.value)
      transport.sendInvocations.get() shouldBe 2
    }

    "fail with 422 after two invalid attempts, never a third" in {
      val user = newUser()
      val dash = createDashboardFor(user)
      createPanelFor(dash.id, user)

      val badJson   = panelUpdateJson(UUID.randomUUID().toString, "New title")
      val transport = new FakeClaudeTransport(Vector(cannedResponse(badJson), cannedResponse(badJson)))
      val service   = newRefinementService(transport)

      val request = RefinementRequest(RefinementTarget("dashboard", dash.id.value), "rename the panel")
      val result  = await(service.refine(request, user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.UnprocessableEntity]
      transport.sendInvocations.get() shouldBe 2
    }
  }


  "RefinementService.refine — multi-turn conversations" should {

    "a second turn with conversationId continues the SAME conversation, and the persisted turn count increases" in {
      val user  = newUser()
      val dash  = createDashboardFor(user)
      val panel = createPanelFor(dash.id, user)

      val transport = new FakeClaudeTransport(Vector(
        cannedResponse(panelUpdateJson(panel.id.value, "First title")),
        cannedResponse(panelUpdateJson(panel.id.value, "Second title"))
      ))
      val service = newRefinementService(transport)

      val turn1 = await(service.refine(RefinementRequest(RefinementTarget("dashboard", dash.id.value), "rename it"), user))
      turn1.isRight shouldBe true
      val conversationId = turn1.toOption.get.conversationId

      val turn2 = await(service.refine(RefinementRequest(RefinementTarget("dashboard", dash.id.value), "rename it again", Some(conversationId)), user))

      turn2.isRight shouldBe true
      turn2.map(_.conversationId) shouldBe Right(conversationId)
      transport.sendInvocations.get() shouldBe 2

      val persisted = await(conversationRepo.findById(AuthoringConversationId(conversationId), user))
      persisted shouldBe defined
      persisted.get.displayTurns should have size 4
      persisted.get.latestPatchSet shouldBe defined
      persisted.get.latestProposal shouldBe empty
    }

    // HEL-411 design.md D3a — the ticket's central data-corruption guardrail: a conversationId
    // belonging to the OTHER flow (authoring) must be rejected the SAME "not found" shape an owner
    // mismatch gets, and MUST NOT silently reassign that row's outcome column.
    "reject an authoring conversationId passed to refinement continuation as NotFound, and leaves its latestProposal completely unchanged" in {
      val user = newUser()
      val originalProposal = DashboardProposal("Original authoring dashboard", Vector.empty)
      val now = Instant.now()
      val authoringRecord = AuthoringConversationRepository.AuthoringConversationRecord(
        id              = AuthoringConversationId(UUID.randomUUID().toString),
        ownerId         = user.id,
        apiHistory      = Vector.empty,
        displayTurns    = Vector(AuthoringDisplayTurn("user", "seed")),
        latestProposal  = Some(originalProposal),
        latestPatchSet  = None,
        totalTokensUsed = 0,
        createdAt       = now,
        updatedAt       = now
      )
      await(conversationRepo.create(authoringRecord))

      val dash  = createDashboardFor(user)
      createPanelFor(dash.id, user)
      val transport = new FakeClaudeTransport()
      val service   = newRefinementService(transport)

      val request = RefinementRequest(RefinementTarget("dashboard", dash.id.value), "hijack this conversation", Some(authoringRecord.id.value))
      val result  = await(service.refine(request, user))

      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.serviceError shouldBe a[ServiceError.NotFound]
      transport.sendInvocations.get() shouldBe 0

      val stillThere = await(conversationRepo.findById(authoringRecord.id, user))
      stillThere shouldBe defined
      stillThere.get.latestProposal shouldBe Some(originalProposal)
      stillThere.get.latestPatchSet shouldBe empty
    }
  }
}
