package com.helio.api.routes.sources

import com.helio.api.http.SessionCookies
import com.helio.api.routes.ServiceResponse
import com.helio.api.protocols.IdParsing.DataSourceIdSegment
import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.domain.model.AuthenticatedUser
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.services.sources.{WebhookIngestTokenService, WebhookSigningSecretService}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.{CacheDirectives, `Cache-Control`}
import org.apache.pekko.http.scaladsl.server.{Directive, Directive1, Directives, Route}

import java.util.concurrent.TimeoutException
import scala.concurrent.duration.DurationInt
import scala.util.Failure

/** HEL-604: `/api/data-sources/:id/ingest-token` and (HEL-2271) `.../signing-secret`, the owner's management of a webhook source's
 *  credential, inside the authenticated tree. */
final class WebhookTokenRoutes(tokens: WebhookIngestTokenService, signingSecrets: WebhookSigningSecretService, user: AuthenticatedUser)
    extends Directives
    with JsonProtocols {

  /** A secret is at most 255 characters; anything near this is not one. */
  private val MaxSecretRequestBytes = 4096L

  private val SecretReadDeadline = 3.seconds

  /** The body as text, or `None` for one too long, cut off or badly framed. Read here by hand: a failed `extractStrictEntity` is an
   *  unhandled exception (a 500, and an ERROR with a stack trace), and an unmarshaller's refusal quotes what it could not parse. A body that
   *  stalls is the fixed 408. */
  private val secretBody: Directive1[Option[String]] =
    (extractRequestEntity & extractMaterializer).tflatMap { case (entity, materializer) =>
      val read = entity.withSizeLimit(MaxSecretRequestBytes).toStrict(SecretReadDeadline, MaxSecretRequestBytes)(materializer)
      onComplete(read).flatMap {
        case Failure(_: TimeoutException) =>
          Directive(_ => complete(StatusCodes.RequestTimeout, ErrorResponse("The request body was not received in time")))
        case outcome => provide(outcome.toOption.filter(_.data.length <= MaxSecretRequestBytes).map(_.data.utf8String))
      }
    }

  // The session cookie's hash lets the write check the session is still alive (`AuthenticatedUser` does not carry it).
  private val sessionHash: Directive1[Option[String]] =
    optionalCookie(SessionCookies.Name).map(_.map(cookie => TokenHashing.sha256Hex(cookie.value)))

  private val noStore = respondWithHeader(`Cache-Control`(CacheDirectives.`no-store`))

  val routes: Route =
    concat(
      path("data-sources" / DataSourceIdSegment / "ingest-token") { sourceId =>
        concat(
          post {
            sessionHash { session =>
              noStore {
                ServiceResponse.run(tokens.create(sourceId, user, session))(created => StatusCodes.Created -> created)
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
      },
      path("data-sources" / DataSourceIdSegment / "signing-secret") { sourceId =>
        concat(
          post {
            sessionHash { session =>
              noStore {
                secretBody { body =>
                  ServiceResponse.run(signingSecrets.set(sourceId, user, session, body))(stored => StatusCodes.Created -> stored)
                }
              }
            }
          },
          delete {
            ServiceResponse.runNoContent(signingSecrets.revoke(sourceId, user))
          }
        )
      }
    )
}
