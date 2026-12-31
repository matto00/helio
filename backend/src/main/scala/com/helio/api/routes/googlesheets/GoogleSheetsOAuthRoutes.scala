package com.helio.api.routes.googlesheets

import com.helio.api.JsonProtocols
import com.helio.api.http.{AuthDirectives, RedirectIdentity}
import com.helio.api.protocols.auth.{AuthErrorResponse, GoogleOAuthStartResponse, GoogleSheetsDisconnectResponse, GoogleSheetsGrantStatusResponse}
import com.helio.domain.features.FeatureFlags
import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.email.AppOrigin
import com.helio.services.auth.AuthRefusal
import com.helio.services.features.FeatureGate
import com.helio.services.googlesheets.{GoogleSheetsGrantService, GoogleSheetsScopes}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.{`Cache-Control`, CacheDirectives, RawHeader}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}

import scala.concurrent.ExecutionContextExecutor

/** HEL-492: the Sheets grant's four routes.
 *
 *  - `POST /api/google-sheets/oauth/start` (session only, a personal access token is `403`), `GET` and `DELETE`
 *    `/api/google-sheets/oauth` (status, disconnect): mounted under `authenticate` ([[routes]]).
 *  - `GET /api/google-sheets/oauth/callback`: mounted in the PUBLIC part of the tree on that exact path ([[callback]]),
 *    because Google sends the browser back to it and `authenticate` would answer a stale cookie with a JSON `401`.
 *
 *  No response type carries a token: start answers the consent URL, status answers `connected` (and, with the flag on, scopes and timestamps), and
 *  the callback answers a redirect carrying only a fixed status code. */
final class GoogleSheetsOAuthRoutes(service: GoogleSheetsGrantService, appOrigin: Option[AppOrigin], featureGate: FeatureGate)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  private val Unavailable: Route =
    complete(StatusCodes.ServiceUnavailable, AuthErrorResponse("Google Sheets connection is not available", "GOOGLE_SHEETS_UNAVAILABLE"))

  /** HEL-2216 D4: runs `inner` only when the Sheets flag is on for the caller's tier; otherwise `403 FEATURE_OFF`, before anything else. */
  private def whenSheetsOn(user: AuthenticatedUser)(inner: => Route): Route =
    onSuccess(featureGate.isOn(FeatureFlags.GoogleSheets, user.id)) { on =>
      if (on) inner
      else complete(StatusCodes.Forbidden, AuthErrorResponse(AuthRefusal.GoogleSheetsOff.message, AuthRefusal.GoogleSheetsOff.code))
    }

  // Only start (and the callback) are behind the flag. A user can always see that a Google grant exists and remove it.
  def routes(user: AuthenticatedUser): Route =
    concat(startRoute(user), statusRoute(user), disconnectRoute(user))

  private def startRoute(user: AuthenticatedUser): Route =
    path("google-sheets" / "oauth" / "start") {
      post {
        whenSheetsOn(user) {
          // Consent needs a browser; an agent must not be able to mint a consent URL for a user.
          if (user.tokenId.isDefined)
            complete(StatusCodes.Forbidden, AuthErrorResponse("Connecting Google Sheets requires signing in", "SESSION_REQUIRED"))
          else if (appOrigin.isEmpty) Unavailable
          else
            onSuccess(service.start(user.id)) {
              case Right(url) => complete(StatusCodes.OK, GoogleOAuthStartResponse(url))
              case Left(_)    => Unavailable
            }
        }
      }
    }

  /** HEL-2293: answered with the flag off too, so the app can offer Disconnect; the answer is then the yes or no only. It reads the caller's
   *  own row and calls nobody. */
  private def statusRoute(user: AuthenticatedUser): Route =
    path("google-sheets" / "oauth") {
      get {
        onSuccess(featureGate.isOn(FeatureFlags.GoogleSheets, user.id).zip(service.status(user.id))) {
          case (true, Some(grant)) =>
            complete(
              StatusCodes.OK,
              GoogleSheetsGrantStatusResponse(
                connected = true,
                scopes    = Some(GoogleSheetsScopes.split(grant.scopes).toVector.sorted),
                grantedAt = Some(grant.createdAt.toString),
                updatedAt = Some(grant.updatedAt.toString)
              )
            )
          case (_, grant) => complete(StatusCodes.OK, GoogleSheetsGrantStatusResponse(connected = grant.isDefined, None, None, None))
        }
      }
    }

  private def disconnectRoute(user: AuthenticatedUser): Route =
    path("google-sheets" / "oauth") {
      delete {
        // HEL-2331: Helio's copy is gone either way; the body says when Google did not confirm that its access ended too.
        onSuccess(service.disconnect(user.id)) {
          case true  => complete(StatusCodes.NoContent)
          case false => complete(StatusCodes.OK, GoogleSheetsDisconnectResponse(endedAtGoogle = false))
        }
      }
    }

  /** The callback, on its exact path only. When the app origin (or the flow itself) is not configured it answers a fixed
   *  `503` before anything else, with no redirect and no state consumed (C5: a redirect needs `HELIO_APP_URL`). */
  def callback(directives: AuthDirectives): Route =
    path("google-sheets" / "oauth" / "callback") {
      get {
        appOrigin match {
          case Some(origin) if service.available =>
            directives.sessionRedirectIdentity("Google Sheets") {
              case RedirectIdentity.SignedOut    => redirectTo(origin, "signed_out")
              case RedirectIdentity.LookupFailed => redirectTo(origin, "unavailable")
              // HEL-2216 D4.2: with the flag off for the signed-in user the browser is sent back with an existing status code, before
              // any state is read or consumed and before Google is called.
              case RedirectIdentity.SignedIn(user) =>
                onSuccess(featureGate.isOn(FeatureFlags.GoogleSheets, user.id)) {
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

  /** `302` to the app with a status code only. `no-store` and `Referrer-Policy: no-referrer`: the URL the browser came from
   *  carries Google's authorization code and must not be cached or leak to the app in a `Referer`. */
  private def redirectTo(origin: AppOrigin, statusCode: String): Route =
    respondWithHeaders(`Cache-Control`(CacheDirectives.`no-store`), RawHeader("Referrer-Policy", "no-referrer")) {
      redirect(origin.url(s"/home?googleSheets=$statusCode"), StatusCodes.Found)
    }
}
