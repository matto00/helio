package com.helio.services.proposals

import com.helio.services.ServiceError
import com.helio.infrastructure.ai.{ClaudeContentBlock, ClaudeError, ClaudeMessage, ClaudeRequest, ClaudeRole, ClaudeStreamEvent, TokenUsage}
import com.helio.api.protocols.proposals.AuthoringStreamEvent
import com.helio.domain.model.AuthenticatedUser
import org.apache.pekko.NotUsed
import org.apache.pekko.stream.scaladsl.Source

import java.util.{Map => JMap}
import scala.concurrent.Future

private[proposals] trait AuthoringStreamingOps { this: DashboardAuthoringService =>

  // ── Streaming path (unchanged shape since HEL-392; now persists + threads conversationId,
  //    plus HEL-401's goal/mdcSnapshot for telemetry) ────────────────────────────────────────

  private[proposals] def streamAttempt(
      initialMessages: Vector[ClaudeMessage],
      warnings: Vector[String],
      user: AuthenticatedUser,
      persistTurn: AttemptOutcome => Future[Either[ServiceError, String]],
      goal: String,
      mdcSnapshot: JMap[String, String]
  ): Source[AuthoringStreamEvent, NotUsed] = {
    val buffer = new StringBuilder
    var inputTokensSoFar  = 0
    var outputTokensSoFar = 0
    claudeClient.stream(ClaudeRequest(initialMessages)).flatMapConcat {
      case ClaudeStreamEvent.TextDelta(text) =>
        buffer.append(text)
        Source.single[AuthoringStreamEvent](AuthoringStreamEvent.Progress(text))
      case ClaudeStreamEvent.UsageDelta(usage) =>
        // Best-effort real usage (design.md D5) — `message_start` carries no usage in this
        // client's modeled ClaudeStreamEvent (see ClaudeModels.scala), so `inputTokens` is
        // typically 0 here; still strictly more accurate than the pre-flight estimate.
        inputTokensSoFar += usage.inputTokens
        outputTokensSoFar += usage.outputTokens
        Source.empty[AuthoringStreamEvent]
      case ClaudeStreamEvent.Error(err) =>
        Source.single[AuthoringStreamEvent](AuthoringOutcomeHelpers.failStreamEvent(mdcSnapshot, mapClaudeError(err), claudeClient.modelId, goal))
      case ClaudeStreamEvent.MessageStop =>
        Source
          .futureSource(completeStream(initialMessages, buffer.toString, TokenUsage(inputTokensSoFar, outputTokensSoFar), user, warnings, persistTurn, goal, mdcSnapshot))
          .mapMaterializedValue(_ => NotUsed)
      case _ =>
        Source.empty[AuthoringStreamEvent]
    }
  }

  private def completeStream(
      initialMessages: Vector[ClaudeMessage],
      fullText: String,
      tokensSoFar: TokenUsage,
      user: AuthenticatedUser,
      warnings: Vector[String],
      persistTurn: AttemptOutcome => Future[Either[ServiceError, String]],
      goal: String,
      mdcSnapshot: JMap[String, String]
  ): Future[Source[AuthoringStreamEvent, NotUsed]] =
    // HEL-1636 D6: a refusal (or any empty stream) delivers no text; fail it directly rather than
    // sending a repair request that carries an empty assistant message.
    if (ClaudeContentBlock.isBlankText(fullText))
      Future.successful(Source.single[AuthoringStreamEvent](
        AuthoringOutcomeHelpers.failStreamEvent(mdcSnapshot, mapClaudeError(ClaudeError.NoAnswer(None, None)), claudeClient.modelId, goal)
      ))
    else parseAndValidate(fullText, user).flatMap {
      case Right(proposal) =>
        val outcome = AttemptOutcome(proposal, warnings, fullText, tokensSoFar)
        persistTurn(outcome).map {
          case Right(conversationId) =>
            Source.single[AuthoringStreamEvent](AuthoringOutcomeHelpers.succeedStreamEvent(
              mdcSnapshot, outcome.proposal, outcome.warnings, outcome.tokens, conversationId, claudeClient.modelId, goal
            ))
          case Left(serviceErr) =>
            Source.single[AuthoringStreamEvent](AuthoringOutcomeHelpers.failStreamEvent(mdcSnapshot, AuthoringError.plain(serviceErr), claudeClient.modelId, goal))
        }
      case Left(errText) =>
        // A Status("repairing") event BEFORE the buffered (not re-streamed) repair attempt — the
        // client already saw the first attempt's full text as progress.
        Future.successful(
          Source.single[AuthoringStreamEvent](AuthoringStreamEvent.Status("repairing")) ++
            Source.future(runStreamingRepair(initialMessages, fullText, errText, tokensSoFar, user, warnings, persistTurn, goal, mdcSnapshot))
        )
    }

  private def runStreamingRepair(
      initialMessages: Vector[ClaudeMessage],
      priorResponseText: String,
      errorText: String,
      tokensSoFar: TokenUsage,
      user: AuthenticatedUser,
      warnings: Vector[String],
      persistTurn: AttemptOutcome => Future[Either[ServiceError, String]],
      goal: String,
      mdcSnapshot: JMap[String, String]
  ): Future[AuthoringStreamEvent] = {
    val repairMessages = initialMessages :+
      ClaudeMessage(ClaudeRole.Assistant, priorResponseText) :+
      ClaudeMessage(ClaudeRole.User, DashboardAuthoringPrompt.repairMessage(errorText))
    claudeClient.send(ClaudeRequest(repairMessages)).flatMap {
      case Left(err) => Future.successful(AuthoringOutcomeHelpers.failStreamEvent(mdcSnapshot, mapClaudeError(err), claudeClient.modelId, goal))
      case Right(resp) =>
        val tokens = TokenUsage(tokensSoFar.inputTokens + resp.usage.inputTokens, tokensSoFar.outputTokens + resp.usage.outputTokens)
        parseAndValidate(resp.text, user).flatMap {
          case Right(proposal) =>
            val outcome = AttemptOutcome(proposal, warnings, resp.text, tokens)
            persistTurn(outcome).map {
              case Right(conversationId) =>
                AuthoringOutcomeHelpers.succeedStreamEvent(
                  mdcSnapshot, outcome.proposal, outcome.warnings, outcome.tokens, conversationId, claudeClient.modelId, goal
                )
              case Left(serviceErr) =>
                AuthoringOutcomeHelpers.failStreamEvent(mdcSnapshot, AuthoringError.plain(serviceErr), claudeClient.modelId, goal)
            }
          case Left(errText2) =>
            Future.successful(AuthoringOutcomeHelpers.failStreamEvent(
              mdcSnapshot, AuthoringError.kinded(AuthoringErrorKind.InvalidProposal, ServiceError.UnprocessableEntity(errText2), tokens), claudeClient.modelId, goal
            ))
        }
    }
  }
}
