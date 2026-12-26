package com.helio.api.routes.sources

import com.helio.api.http.ClientIpRateLimiter
import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.services.ratelimit.IpLimitPolicy
import com.helio.services.sources.{WebhookIngestService, WebhookIngestSettings, WebhookPayloadReader, WebhookRefusal}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.`Retry-After`
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import org.apache.pekko.stream.{Materializer, StreamLimitReachedException}
import org.apache.pekko.util.ByteString

import java.util.concurrent.TimeoutException
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-604: `POST /api/ingest/webhook/:sourceId`, the public delivery endpoint. Mounted BEFORE the `/api` tree: no cookie, CSRF, access token
 *  confinement, general limiter or anonymous budget applies; its only credential is the source's ingest token in `Authorization`, and its only
 *  pre-token limit is its own per-address budget, counted before the token is looked at. The body is not touched until the token is accepted. */
final class WebhookIngestRoutes(service: WebhookIngestService, clientIpLimiter: ClientIpRateLimiter, policy: IpLimitPolicy)
    extends Directives
    with JsonProtocols {

  val routes: Route =
    path("api" / "ingest" / "webhook" / Segment) { sourceId =>
      post {
        clientIpLimiter.observe {
          clientIpLimiter.limit(policy) {
            extractRequest { request =>
              extractExecutionContext { implicit ec =>
                extractMaterializer { implicit mat =>
                  onSuccess(handle(sourceId, request)) {
                    case Right(response) => complete(response)
                    case Left(refusal)   => refuse(refusal)
                  }
                }
              }
            }
          }
        }
      }
    }

  private def handle(sourceId: String, request: HttpRequest)(implicit ec: ExecutionContext, mat: Materializer) = {
    // Read by name, as text: a value Pekko cannot parse arrives as a raw header (see `ignore-illegal-header-for` in application.conf).
    val authorization = request.headers.find(_.lowercaseName == "authorization").map(_.value)
    service.admit(sourceId, authorization).flatMap {
      case Left(refusal) => Future.successful(Left(refusal))
      case Right(admitted) =>
        service.deliver(admitted, acceptable(request), request.entity.contentLengthOption, () => read(request.entity))
    }
  }

  private def acceptable(request: HttpRequest): Boolean = {
    val media = request.entity.contentType.mediaType
    media.mainType == "application" && (media.subType == "json" || media.subType.endsWith("+json")) &&
    !request.headers.exists(_.lowercaseName == "content-encoding")
  }

  /** Bounded while it streams: the bytes past the limit are never buffered, whether or not a length was declared, and one deadline covers
   *  the whole body. (`toStrict` reports an oversize stream and a broken one with the same exception, so the bound is applied here.) */
  private def read(entity: RequestEntity)(implicit ec: ExecutionContext, mat: Materializer): Future[Either[WebhookRefusal, ByteString]] =
    entity.dataBytes
      .limitWeighted(WebhookPayloadReader.MaxBodyBytes.toLong)(_.length.toLong)
      .completionTimeout(WebhookIngestSettings.BodyReadDeadline)
      .runFold(ByteString.empty)(_ ++ _)
      .map(body => Right(body.compact): Either[WebhookRefusal, ByteString])
      .recover {
        case _: TimeoutException                                           => Left(WebhookRefusal.ReadTimeout)
        case _: StreamLimitReachedException | _: EntityStreamSizeException => Left(WebhookRefusal.TooLarge)
        // One chunk over `max-chunk-size` (application.conf, just above the body limit) is a body over the limit, not a broken one.
        case e: EntityStreamException if e.info.summary.startsWith(OversizeChunkSummary) => Left(WebhookRefusal.TooLarge)
        case NonFatal(_)                                                                 => Left(WebhookRefusal.ReadFailed)
      }

  /** How Pekko's parser begins that failure; `WebhookIngestChunkSpec` fails if a new version words it otherwise. */
  private val OversizeChunkSummary = "HTTP chunk of "

  private def refuse(refusal: WebhookRefusal): Route = {
    val response: Route = complete(StatusCode.int2StatusCode(refusal.status), ErrorResponse(refusal.message))
    refusal.retryAfterSeconds.fold(response)(seconds => respondWithHeader(`Retry-After`(seconds))(response))
  }
}
