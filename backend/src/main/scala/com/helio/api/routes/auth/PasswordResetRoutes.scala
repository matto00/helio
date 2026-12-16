package com.helio.api.routes.auth

import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.api.http.ClientIpRateLimiter
import com.helio.api.protocols.auth.{AuthErrorResponse, PasswordResetAvailabilityResponse, PasswordResetConfirmRequest, PasswordResetRequest, PasswordResetStatusResponse}
import com.helio.services.auth.{PasswordResetConfirmError, PasswordResetRequestError, PasswordResetService}
import com.helio.services.ratelimit.IpRateLimitConfig
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import spray.json._

import scala.concurrent.ExecutionContextExecutor
import scala.util.Try

/** HEL-1716: `GET /api/auth/password-reset/availability`, `POST .../request` and `POST .../confirm`, all public (the person has no
 *  session). Only POST changes anything: a GET never spends a link. Both bodies are parsed by hand so no rejection or error body
 *  can ever echo a token, a password or an address. `request` runs the per-address budget inside its path and method, before the
 *  body is read (HEL-837); confirm needs none of its own (256-bit token, bcrypt only for a live one, and the anonymous budget). */
final class PasswordResetRoutes(
    service: PasswordResetService,
    ipLimiter: ClientIpRateLimiter = ClientIpRateLimiter.Unlimited,
    ipPolicies: IpRateLimitConfig = IpRateLimitConfig.Defaults
)(implicit system: ActorSystem[_]) extends Directives with JsonProtocols {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  private def parse[A](body: String)(implicit reader: JsonReader[A]): Option[A] = Try(body.parseJson.convertTo[A]).toOption

  val routes: Route =
    pathPrefix("password-reset") {
      concat(
        path("availability") {
          get { complete(StatusCodes.OK, PasswordResetAvailabilityResponse(service.available)) }
        },
        path("request") {
          post {
            ipLimiter.limit(ipPolicies.passwordReset) {
              entity(as[String]) { body =>
                parse[PasswordResetRequest](body) match {
                  case None => complete(StatusCodes.BadRequest, ErrorResponse("Invalid request"))
                  case Some(req) =>
                    service.request(req.email) match {
                      case Right(())                                    => complete(StatusCodes.Accepted, PasswordResetStatusResponse("requested"))
                      case Left(PasswordResetRequestError.InvalidEmail) => complete(StatusCodes.BadRequest, ErrorResponse("invalid email format"))
                      case Left(PasswordResetRequestError.Unavailable) =>
                        complete(StatusCodes.ServiceUnavailable, AuthErrorResponse(PasswordResetRequestError.Unavailable.message, "EMAIL_UNAVAILABLE"))
                    }
                }
              }
            }
          }
        },
        path("confirm") {
          post {
            entity(as[String]) { body =>
              parse[PasswordResetConfirmRequest](body) match {
                case None => complete(StatusCodes.BadRequest, ErrorResponse("Invalid request"))
                case Some(req) =>
                  onSuccess(service.confirm(req.token, req.password)) {
                    case Right(())                         => complete(StatusCodes.OK, PasswordResetStatusResponse("reset"))
                    case Left(err: PasswordResetConfirmError) =>
                      err.code.fold(complete(StatusCodes.BadRequest, ErrorResponse(err.message)))(code =>
                        complete(StatusCodes.BadRequest, AuthErrorResponse(err.message, code))
                      )
                  }
              }
            }
          }
        }
      )
    }
}
