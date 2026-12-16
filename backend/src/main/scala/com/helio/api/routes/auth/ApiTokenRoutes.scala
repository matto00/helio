package com.helio.api.routes.auth

import com.helio.api.http.SessionCookies
import com.helio.api.routes.ServiceResponse
import com.helio.infrastructure.crypto.TokenHashing
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Directives
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api._
import com.helio.api.protocols.IdParsing.ApiTokenIdSegment
import com.helio.domain.model.AuthenticatedUser
import com.helio.services.auth.ApiTokenService

import scala.concurrent.ExecutionContextExecutor

/** Personal Access Token management (HEL-148 Phase 1): `/api/tokens`.
 *
 *  Mounted inside the authenticated block. HEL-1858: `POST` and `DELETE` take a
 *  session (a PAT caller gets `403` from the service); `GET` stays PAT-readable.
 *  Token minting/hashing lives in
 *  [[ApiTokenService]]; the raw token appears only in the creation response. */
final class ApiTokenRoutes(
    apiTokenService: ApiTokenService,
    user: AuthenticatedUser
)(implicit system: ActorSystem[_])
    extends Directives
    with JsonProtocols {

  private implicit val ec: ExecutionContextExecutor = system.executionContext

  val routes: Route =
    pathPrefix("tokens") {
      concat(
        pathEndOrSingleSlash {
          concat(
            post {
              // The session cookie's hash lets the insert check the session is still alive (`AuthenticatedUser` does not carry it).
              optionalCookie(SessionCookies.Name) { cookie =>
                entity(as[CreateApiTokenRequest]) { request =>
                  ServiceResponse.run(apiTokenService.create(request, user, cookie.map(c => TokenHashing.sha256Hex(c.value)))) { created =>
                    StatusCodes.Created -> created
                  }
                }
              }
            },
            get {
              ServiceResponse.run(apiTokenService.list(user))(identity)
            }
          )
        },
        path(ApiTokenIdSegment) { tokenId =>
          delete {
            ServiceResponse.runNoContent(apiTokenService.revoke(tokenId, user))
          }
        }
      )
    }
}
