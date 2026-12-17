package com.helio.api.routes.assistant

import com.helio.api.JsonProtocols
import com.helio.api.protocols.IdParsing.AssistantConversationIdSegment
import com.helio.api.protocols.assistant.{ProposalDecidedResponse, ProposalOutcomeCodes, ProposalOutcomeEnvelope, ProposalReplacedResponse}
import com.helio.api.routes.{ServiceResponse, TierErrorCompletion}
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.ServiceError
import com.helio.services.assistant.{AssistantProposalOutcomeService, ProposalApplyResult}
import com.helio.services.auth.ChatAccessService
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import spray.json.JsValue

import scala.concurrent.{ExecutionContextExecutor, Future}

/** `POST /api/assistant-conversations/:id/proposals/:toolUseId/{apply,reject}` (HEL-2043): applying or rejecting a proposal the
 *  assistant made in a conversation, recording the outcome exactly once. A thin shell over [[AssistantProposalOutcomeService]]; it
 *  sits under the same tier gate as the rest of the assistant tree (a downgraded user can no longer apply or reject).
 *
 *  `200 {outcome}` for an applied apply, a recorded failure and a reject. `409 {code: PROPOSAL_ALREADY_DECIDED, message, outcome}`
 *  when an outcome already exists; `409 {code: PROPOSAL_REPLACED}` when a later proposal supersedes this one; a patch set that
 *  changed since its preview is `409 PATCH_SET_STALE` with the stale targets; `404` for anything that is not a successful
 *  proposal of a conversation the caller owns; `400` for a body that is not this kind's. */
final class AssistantProposalOutcomeRoutes(
    service: AssistantProposalOutcomeService,
    chatAccessService: ChatAccessService,
    user: AuthenticatedUser
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val executionContext: ExecutionContextExecutor = system.executionContext

  private val AlreadyDecidedMessage = "This proposal already has an outcome; nothing was changed."
  private val ReplacedMessage       = "A later proposal replaced this one; nothing was changed."

  private def respond(result: ProposalApplyResult): Route = result match {
    case ProposalApplyResult.Recorded(outcome) => complete(ProposalOutcomeEnvelope(outcome))
    case ProposalApplyResult.Decided(outcome) =>
      complete(StatusCodes.Conflict, ProposalDecidedResponse(ProposalOutcomeCodes.AlreadyDecided, AlreadyDecidedMessage, outcome))
    case ProposalApplyResult.Replaced =>
      complete(StatusCodes.Conflict, ProposalReplacedResponse(ProposalOutcomeCodes.Replaced, ReplacedMessage))
    case ProposalApplyResult.Refused(error) =>
      ServiceResponse.run(Future.successful[Either[ServiceError, Unit]](Left(error)))(_ => StatusCodes.OK)
  }

  val routes: Route =
    pathPrefix("assistant-conversations") {
      onSuccess(chatAccessService.guard(user)) {
        case Left(err) => TierErrorCompletion.completeTierError(err)
        case Right(_) =>
          concat(
            path(AssistantConversationIdSegment / "proposals" / Segment / "apply") { (id, toolUseId) =>
              post {
                entity(as[JsValue]) { body =>
                  onSuccess(service.apply(user, id, toolUseId, body))(respond)
                }
              }
            },
            path(AssistantConversationIdSegment / "proposals" / Segment / "reject") { (id, toolUseId) =>
              post {
                onSuccess(service.reject(user, id, toolUseId))(respond)
              }
            }
          )
      }
    }
}
