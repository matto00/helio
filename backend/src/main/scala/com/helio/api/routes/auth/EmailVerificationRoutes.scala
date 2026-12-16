package com.helio.api.routes.auth

import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.api.protocols.auth.{AuthErrorResponse, EmailVerificationConfirmRequest, EmailVerificationConfirmResponse}
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.auth.{EmailVerificationService, VerificationConfirmError, VerificationSendError}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import spray.json._

import scala.concurrent.ExecutionContextExecutor
import scala.util.Try

/** HEL-1715: `POST /api/auth/email-verification/confirm` (public: a link must work on another device, and the token names its
 *  account) and `POST /api/auth/email-verification/send` (a session; a Personal Access Token is refused before anything is read
 *  or written). Only POST changes anything: a GET matches no route. The confirm body is parsed by hand so no rejection or error
 *  body can ever echo a token. */
final class EmailVerificationRoutes(service: EmailVerificationService)(implicit system: ActorSystem[_]) extends Directives with JsonProtocols {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  private def tokenOf(body: String): Option[String] =
    Try(body.parseJson.convertTo[EmailVerificationConfirmRequest].token).toOption

  val confirmRoute: Route =
    path("email-verification" / "confirm") {
      post {
        entity(as[String]) { body =>
          tokenOf(body) match {
            case None => complete(StatusCodes.BadRequest, ErrorResponse("Invalid request"))
            case Some(token) =>
              onSuccess(service.confirm(token)) {
                case Right(())                           => complete(StatusCodes.OK, EmailVerificationConfirmResponse("verified"))
                case Left(err: VerificationConfirmError) => complete(StatusCodes.BadRequest, AuthErrorResponse(err.message, err.code))
              }
          }
        }
      }
    }

  def sendRoute(user: AuthenticatedUser): Route =
    path("email-verification" / "send") {
      post {
        if (user.tokenId.isDefined)
          complete(StatusCodes.Forbidden, AuthErrorResponse("Sending a verification link requires signing in", "SESSION_REQUIRED"))
        else
          onSuccess(service.send(user)) {
            case Right(()) => complete(StatusCodes.NoContent)
            case Left(err) => completeSendError(err)
          }
      }
    }

  private def completeSendError(err: VerificationSendError): Route = err match {
    case VerificationSendError.AlreadyVerified => complete(StatusCodes.Conflict, AuthErrorResponse(err.message, "ALREADY_VERIFIED"))
    case VerificationSendError.Unavailable     => complete(StatusCodes.ServiceUnavailable, AuthErrorResponse(err.message, "EMAIL_UNAVAILABLE"))
    case VerificationSendError.TooSoon(wait) =>
      respondWithHeader(RawHeader("Retry-After", wait.toString)) {
        complete(StatusCodes.TooManyRequests, AuthErrorResponse(err.message, "VERIFICATION_RATE_LIMITED"))
      }
    case VerificationSendError.Rejected       => complete(StatusCodes.BadGateway, AuthErrorResponse(err.message, "EMAIL_SEND_REJECTED"))
    case VerificationSendError.MayStillArrive => complete(StatusCodes.BadGateway, AuthErrorResponse(err.message, "EMAIL_SEND_UNKNOWN"))
    case VerificationSendError.NoSuchUser     => complete(StatusCodes.Unauthorized, ErrorResponse(err.message))
  }
}
