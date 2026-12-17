package com.helio.api.routes.assistant

import com.helio.api.JsonProtocols
import com.helio.api.protocols.assistant.{ProposalOutcomeLink, ProposalOutcomeResponse}
import com.helio.api.routes.assistant.AssistantConversationRoutes
import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.ai.ClaudeModelCatalog
import com.helio.infrastructure.persistence.assistant.AssistantProposalOutcomeRepository
import com.helio.services.assistant.{AssistantModelPolicy, AssistantProposalOutcomeService, LinkNames}
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import scala.concurrent.Future

/** HEL-2043 D5: a converse answer carries the conversation's recorded proposal outcomes, as create and GET do, and a replayed
 *  converse (same idempotency key) does too. The routes here are given a fixed outcome reader, so what is proved is that the
 *  converse path asks for the outcomes and puts them on the response, never answering `[]` over a recorded one. */
class AssistantProposalOutcomeConverseSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with AssistantConversationRoutesFixture {

  private val recorded = ProposalOutcomeResponse(
    toolUseId = "tu_1", kind = "dashboard", status = "applied", retryable = false, reason = None,
    links = Vector(ProposalOutcomeLink("dashboard", "d-1", "Board")), notes = Vector.empty, applicationId = None, updatedAt = "2026-01-01T00:00:00Z"
  )

  private def routesWithOutcomes(user: AuthenticatedUser, transport: SequencedTransport): Route =
    new AssistantConversationRoutes(
      conversationService, Some(assistantServiceWith(transport)), chatAccessService, user,
      new AssistantModelPolicy(ClaudeModelCatalog.all, "claude-test"), _ => Future.successful(None),
      outcomesOf = (_, _) => Future.successful(Vector(recorded))
    ).routes

  /** The same routes, wired to the REAL outcome service over the REAL repository (the collaborators `outcomes` never touches are not built). */
  private def routesWithRealOutcomes(user: AuthenticatedUser, transport: SequencedTransport): Route = {
    val outcomeRepo = new AssistantProposalOutcomeRepository(ctx)(routeEc)
    val service = new AssistantProposalOutcomeService(
      conversationService, outcomeRepo, null, null, null, null, LinkNames(_ => Future.successful(None), _ => Future.successful(None))
    )(routeEc)
    new AssistantConversationRoutes(
      conversationService, Some(assistantServiceWith(transport)), chatAccessService, user,
      new AssistantModelPolicy(ClaudeModelCatalog.all, "claude-test"), _ => Future.successful(None),
      outcomesOf = (u, conversationId) => service.outcomes(u, conversationId)
    ).routes
  }

  private def outcomesIn(body: String): Vector[JsObject] = body.parseJson.asJsObject.fields("proposalOutcomes").convertTo[Vector[JsObject]]

  "POST /assistant-conversations/:id/converse" should {
    "carry the recorded proposal outcomes on its answer and on an idempotent replay" in {
      val detail    = await(conversationService.create(userA, None, title = None))
      val transport = new SequencedTransport(Vector(finalTextResponse("Hi there!")))
      val route     = routesWithOutcomes(userA, transport)
      val request   = """{"message":"Hello","idempotencyKey":"outcomes-key"}"""
      Post(s"/assistant-conversations/${detail.record.id.value}/converse", jsonEntity(request)) ~> route ~> check {
        status shouldBe StatusCodes.OK
        outcomesIn(responseAs[String]).map(_.fields("toolUseId")) shouldBe Vector(JsString("tu_1"))
      }
      Post(s"/assistant-conversations/${detail.record.id.value}/converse", jsonEntity(request)) ~> route ~> check {
        status shouldBe StatusCodes.OK
        outcomesIn(responseAs[String]).map(_.fields("status")) shouldBe Vector(JsString("applied"))
      }
    }

    "read the outcomes recorded in the table through the real service and repository, on the answer and on a replay" in {
      val detail = await(conversationService.create(userA, None, title = None))
      val convId = detail.record.id.value
      val repo   = new AssistantProposalOutcomeRepository(ctx)(routeEc)
      val owner  = userA.id.value
      await(repo.claim(owner, convId, "tu_real", "dashboard")) shouldBe true
      await(repo.finalizeApplied(owner, convId, "tu_real", """[{"kind":"dashboard","id":"d-9","name":"Real Board"}]""", "[]", None)) shouldBe true
      val transport = new SequencedTransport(Vector(finalTextResponse("Hi there!")))
      val route     = routesWithRealOutcomes(userA, transport)
      val request   = """{"message":"Hello","idempotencyKey":"real-outcomes-key"}"""
      Seq("first", "replay").foreach { attempt =>
        Post(s"/assistant-conversations/$convId/converse", jsonEntity(request)) ~> route ~> check {
          withClue(attempt) {
            status shouldBe StatusCodes.OK
            val outcomes = outcomesIn(responseAs[String])
            outcomes.map(_.fields("toolUseId")) shouldBe Vector(JsString("tu_real"))
            outcomes.head.fields("status") shouldBe JsString("applied")
            outcomes.head.fields("links").convertTo[Vector[JsObject]].map(_.fields("name")) shouldBe Vector(JsString("Real Board"))
          }
        }
      }
    }
  }
}
