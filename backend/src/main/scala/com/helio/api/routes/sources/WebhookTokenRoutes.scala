package com.helio.api.routes.sources

import com.helio.api.http.SessionCookies
import com.helio.api.routes.ServiceResponse
import com.helio.api.protocols.IdParsing.DataSourceIdSegment
import com.helio.api.JsonProtocols
import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.services.sources.WebhookIngestTokenService
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.{CacheDirectives, `Cache-Control`}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}

/** HEL-604: `/api/data-sources/:id/ingest-token`, the owner's management of a webhook source's token, inside the authenticated tree. */
final class WebhookTokenRoutes(tokens: WebhookIngestTokenService, user: AuthenticatedUser) extends Directives with JsonProtocols {

  val routes: Route =
    path("data-sources" / DataSourceIdSegment / "ingest-token") { sourceId =>
      concat(
        post {
          // The session cookie's hash lets the write check the session is still alive (`AuthenticatedUser` does not carry it).
          optionalCookie(SessionCookies.Name) { cookie =>
            respondWithHeader(`Cache-Control`(CacheDirectives.`no-store`)) {
              ServiceResponse.run(tokens.create(sourceId, user, cookie.map(c => TokenHashing.sha256Hex(c.value))))(created =>
                StatusCodes.Created -> created)
            }
          }
        },
        get {
          ServiceResponse.run(tokens.status(sourceId, user))(identity)
        },
        delete {
          ServiceResponse.runNoContent(tokens.revoke(sourceId, user))
        }
      )
    }
}
