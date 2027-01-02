package com.helio.api.routes.account

import com.helio.api.JsonProtocols
import com.helio.api.http.{CookieConfig, SessionCookies}
import com.helio.api.protocols.auth.{AccountDeletionRequest, AccountDeletionStatusResponse, AuthErrorResponse}
import com.helio.api.routes.ServiceResponse
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.account.AccountDeletionRequestService
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route

import scala.concurrent.ExecutionContext

/** HEL-562: `GET` / `POST /api/account/deletion`. Session only: a personal access token is refused before the body is read.
 *  A request with the session cookie needs the CSRF header (the `/api` tree). */
final class AccountDeletionRoutes(service: AccountDeletionRequestService, cookieConfig: CookieConfig)(implicit ec: ExecutionContext)
    extends JsonProtocols {

  def routes(user: AuthenticatedUser): Route =
    path("account" / "deletion") {
      concat(
        get {
          sessionOnly(user) { token =>
            ServiceResponse.run(service.requirements(user, token)) { r =>
              AccountDeletionStatusResponse(
                r.passwordRequired, r.codeRequired, r.recentSignInRequired, r.recentSignIn,
                if (r.lastOwner) Some("last_owner") else None
              )
            }
          }
        },
        post {
          sessionOnly(user) { token =>
            entity(as[AccountDeletionRequest]) { body =>
              ServiceResponse.runWith(service.request(user, token, body.password, body.code)) { _ =>
                deleteCookie(SessionCookies.expire(cookieConfig)) {
                  complete(StatusCodes.Accepted)
                }
              }
            }
          }
        }
      )
    }

  private def sessionOnly(user: AuthenticatedUser)(inner: String => Route): Route =
    if (user.tokenId.isDefined)
      complete(StatusCodes.Forbidden, AuthErrorResponse("Deleting an account requires signing in", "SESSION_REQUIRED"))
    else
      optionalCookie(SessionCookies.Name) {
        case Some(cookie) => inner(cookie.value)
        case None         => complete(StatusCodes.Forbidden, AuthErrorResponse("Deleting an account requires signing in", "SESSION_REQUIRED"))
      }
}
