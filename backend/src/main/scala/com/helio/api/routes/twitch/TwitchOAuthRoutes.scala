package com.helio.api.routes.twitch

import com.helio.api.JsonProtocols
import com.helio.api.http.{AuthDirectives, RedirectIdentity}
import com.helio.api.protocols.auth.{AuthErrorResponse, TwitchGrantStatusResponse, TwitchOAuthStartResponse}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.email.AppOrigin
import com.helio.services.auth.AuthRefusal
import com.helio.services.features.FeatureGate
import com.helio.services.twitch.TwitchGrantService
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.{`Cache-Control`, CacheDirectives, RawHeader}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}

import scala.concurrent.ExecutionContextExecutor

/** HEL-2257 D4: the Twitch grant's four routes, shaped like the Sheets ones. `start` (session only), status and disconnect are mounted under
 *  `authenticate`; the callback is mounted in the public tree on its exact path. No response carries a token. */
final class TwitchOAuthRoutes(service: TwitchGrantService, appOrigin: Option[AppOrigin], featureGate: FeatureGate)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  private val Unavailable: Route =
    complete(StatusCodes.ServiceUnavailable, AuthErrorResponse("Twitch connection is not available", "TWITCH_UNAVAILABLE"))

  private def whenOn(user: AuthenticatedUser)(inner: => Route): Route =
    onSuccess(featureGate.isOn(FeatureFlags.TwitchSource, user.id)) { on =>
      if (on) inner
      else complete(StatusCodes.Forbidden, AuthErrorResponse(AuthRefusal.TwitchSourceOff.message, AuthRefusal.TwitchSourceOff.code))
    }

  // Status and disconnect are NOT behind the flag: a user can always see that a grant exists and remove it (HEL-2283). Status reads the
  // caller's own row, calls nobody and returns no token.
  def routes(user: AuthenticatedUser): Route =
    concat(startRoute(user), statusRoute(user), disconnectRoute(user))

  private def startRoute(user: AuthenticatedUser): Route =
    path("twitch" / "oauth" / "start") {
      post {
        whenOn(user) {
          if (user.tokenId.isDefined)
            complete(StatusCodes.Forbidden, AuthErrorResponse("Connecting Twitch requires signing in", "SESSION_REQUIRED"))
          else if (appOrigin.isEmpty) Unavailable
          else
            onSuccess(service.start(user.id)) {
              case Right(url) => complete(StatusCodes.OK, TwitchOAuthStartResponse(url))
              case Left(_)    => Unavailable
            }
        }
      }
    }

  private def statusRoute(user: AuthenticatedUser): Route =
    path("twitch" / "oauth") {
      get {
        onSuccess(service.status(user.id)) {
          case None => complete(StatusCodes.OK, TwitchGrantStatusResponse(connected = false, reconnectNeeded = false, None, None, None, None))
          case Some(g) if g.refreshCredentialId.isEmpty =>
            complete(
              StatusCodes.OK,
              TwitchGrantStatusResponse(connected = false, reconnectNeeded = true, Some(g.login), None, None, Some(g.twitchUserId))
            )
          case Some(g) =>
            complete(
              StatusCodes.OK,
              TwitchGrantStatusResponse(
                connected = true,
                reconnectNeeded = false,
                login = Some(g.login),
                scopes = Some(g.scopes.split(' ').toVector.filter(_.nonEmpty)),
                connectedAt = Some(g.createdAt.toString),
                broadcasterId = Some(g.twitchUserId)
              )
            )
        }
      }
    }

  private def disconnectRoute(user: AuthenticatedUser): Route =
    path("twitch" / "oauth") {
      delete {
        onSuccess(service.disconnect(user.id))(complete(StatusCodes.NoContent))
      }
    }

  /** The callback. When the app origin or the flow is not configured it answers a fixed `503`, with no redirect and no state consumed. */
  def callback(directives: AuthDirectives): Route =
    path("twitch" / "oauth" / "callback") {
      get {
        appOrigin match {
          case Some(origin) if service.available =>
            directives.sessionRedirectIdentity("Twitch") {
              case RedirectIdentity.SignedOut    => redirectTo(origin, "signed_out")
              case RedirectIdentity.LookupFailed => redirectTo(origin, "unavailable")
              case RedirectIdentity.SignedIn(user) =>
                // The flag first, before any state is read or consumed and before Twitch is called.
                onSuccess(featureGate.isOn(FeatureFlags.TwitchSource, user.id)) {
                  case false => redirectTo(origin, "unavailable")
                  case true =>
                    parameters("code".?, "state".?, "error".?) { (code, state, error) =>
                      onSuccess(service.complete(user.id, code, state, error))(status => redirectTo(origin, status))
                    }
                }
            }
          case _ => Unavailable
        }
      }
    }

  /** `no-store` and `no-referrer`: the URL the browser came from carries the authorization code. */
  private def redirectTo(origin: AppOrigin, statusCode: String): Route =
    respondWithHeaders(`Cache-Control`(CacheDirectives.`no-store`), RawHeader("Referrer-Policy", "no-referrer")) {
      redirect(origin.url(s"/home?twitch=$statusCode"), StatusCodes.Found)
    }
}
