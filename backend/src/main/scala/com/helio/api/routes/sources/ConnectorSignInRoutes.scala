package com.helio.api.routes.sources

import com.helio.api.JsonProtocols
import com.helio.api.http.{AuthDirectives, RedirectIdentity}
import com.helio.api.protocols.IdParsing.ConnectorIdSegment
import com.helio.api.protocols.auth.AuthErrorResponse
import com.helio.api.protocols.sources.{RedirectAddressResponse, SignInStartResponse}
import com.helio.api.routes.ServiceResponse
import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.email.AppOrigin
import com.helio.services.auth.AuthRefusal
import com.helio.services.oauth.ConnectorSignInService
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.{`Cache-Control`, CacheDirectives, RawHeader}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}

import scala.concurrent.ExecutionContextExecutor

/** HEL-2275 D4: the routes of a Connector owner's sign-in. `redirect-address`, `start` (session only) and disconnect are mounted under
 *  `authenticate`; the callback is mounted in the public tree on its exact path. Only `start` answers anything that carries the state, and
 *  no response carries a token. */
final class ConnectorSignInRoutes(service: ConnectorSignInService, appOrigin: Option[AppOrigin])(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  private val NotSetUp: Route =
    complete(StatusCodes.ServiceUnavailable, AuthErrorResponse(AuthRefusal.SignInUnavailable.message, AuthRefusal.SignInUnavailable.code))

  def routes(user: AuthenticatedUser): Route =
    concat(
      path("connectors" / "oauth" / "redirect-address") {
        get {
          service.redirectAddress.fold(NotSetUp)(address => complete(StatusCodes.OK, RedirectAddressResponse(address)))
        }
      },
      path("connectors" / ConnectorIdSegment / "oauth" / "start") { id =>
        post {
          if (user.tokenId.isDefined)
            complete(StatusCodes.Forbidden, AuthErrorResponse("Signing in to a provider requires a signed-in session", "SESSION_REQUIRED"))
          else ServiceResponse.run(service.start(id, user))(url => SignInStartResponse(url))
        }
      },
      path("connectors" / ConnectorIdSegment / "oauth") { id =>
        delete {
          ServiceResponse.runNoContent(service.disconnect(id, user))
        }
      }
    )

  /** The browser coming back from the provider. It reads the session cookie only, never an access token. */
  def callback(directives: AuthDirectives): Route =
    path("connectors" / "oauth" / "callback") {
      get {
        appOrigin.filter(_ => service.redirectAddress.isDefined) match {
          case None => NotSetUp
          case Some(origin) =>
            directives.sessionRedirectIdentity("connector sign-in") {
              case RedirectIdentity.SignedOut    => redirectTo(origin, "signed_out")
              case RedirectIdentity.LookupFailed => redirectTo(origin, "unavailable")
              case RedirectIdentity.SignedIn(user) =>
                parameters("code".?, "state".?, "error".?) { (code, state, error) =>
                  onSuccess(service.complete(user, code, state, error))(status => redirectTo(origin, status))
                }
            }
        }
      }
    }

  /** `no-store` and `no-referrer`: the URL the browser came from carries the authorization code. The target is the app's origin and a
   *  constant path; the only variable is a status from the service's fixed list. */
  private def redirectTo(origin: AppOrigin, statusCode: String): Route =
    respondWithHeaders(`Cache-Control`(CacheDirectives.`no-store`), RawHeader("Referrer-Policy", "no-referrer")) {
      redirect(origin.url(s"/connectors?signIn=$statusCode"), StatusCodes.Found)
    }
}
