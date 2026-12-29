package com.helio.api.routes.sources

import com.helio.api.http.ClientIpRateLimiter
import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.services.ratelimit.IpLimitPolicy
import com.helio.services.sources.{SentDeliveryId, WebhookIngestService, WebhookIngestSettings, WebhookPayloadReader, WebhookRefusal, WebhookSignedIngestService}
import com.helio.services.sources.signing.{FlatBuffer, UnverifiedBodyPool, WebhookSignatureScheme, WebhookSignatureSchemes}
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.model.headers.`Retry-After`
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import org.apache.pekko.stream.Materializer
import org.apache.pekko.util.ByteString

import scala.concurrent.{ExecutionContext, Future}

/** HEL-604: `POST /api/ingest/webhook/:sourceId`, the public delivery endpoint. Mounted BEFORE the `/api` tree: no cookie, CSRF, access token
 *  confinement, general limiter or anonymous budget applies; its only credential is the source's own (an ingest token in `Authorization`, or
 *  a service's signature, HEL-2271), and its only limit before that is its own per-address budget, one for each of the two kinds, counted
 *  before anything is looked at. */
final class WebhookIngestRoutes(
    service: WebhookIngestService,
    signed: WebhookSignedIngestService,
    clientIpLimiter: ClientIpRateLimiter,
    policy: IpLimitPolicy,
    signedPolicy: IpLimitPolicy
) extends Directives
    with JsonProtocols {

  val routes: Route =
    path("api" / "ingest" / "webhook" / Segment) { sourceId =>
      post {
        clientIpLimiter.observe {
          extractRequest { request =>
            // D4a: the budget, like the path, is the request's alone: it cannot say anything about a source.
            val signature = signatureOf(request)
            clientIpLimiter.limit(if (signature.isDefined) signedPolicy else policy) {
              extractExecutionContext { implicit ec =>
                extractMaterializer { implicit mat =>
                  val outcome = signature match {
                    case Some((scheme, value)) => handleSigned(sourceId, request, scheme, value)
                    case None                  => handle(sourceId, request)
                  }
                  onSuccess(outcome) {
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

  /** HEL-2271 (design D2): the request picks the path. Any `Authorization` header is the token path, whatever else is sent; without one,
   *  exactly one signature header line is the signed path. Neither, or more than one, is the token path with no token: its 401. */
  private def signatureOf(request: HttpRequest): Option[(WebhookSignatureScheme, String)] =
    if (header(request, "authorization").isDefined) None
    else
      request.headers.flatMap(h => WebhookSignatureSchemes.all.find(_.header == h.lowercaseName).map(_ -> h.value)) match {
        case Seq(one) => Some(one)
        case _        => None
      }

  // Read by name, as text: a value Pekko cannot parse arrives as a raw header (see `ignore-illegal-header-for` in application.conf).
  private def header(request: HttpRequest, name: String): Option[String] = request.headers.find(_.lowercaseName == name).map(_.value)

  private def handle(sourceId: String, request: HttpRequest)(implicit ec: ExecutionContext, mat: Materializer) =
    service.admit(sourceId, header(request, "authorization")).flatMap {
      case Left(refusal) => Future.successful(Left(refusal))
      case Right(admitted) =>
        service.deliver(admitted, acceptable(request), request.entity.contentLengthOption, () => readReserved(request.entity),
          SentDeliveryId.Header(headerLines(request, SentDeliveryId.TokenHeader)))
    }

  private def handleSigned(sourceId: String, request: HttpRequest, scheme: WebhookSignatureScheme, value: String)(implicit
      ec: ExecutionContext,
      mat: Materializer
  ) =
    signed.check(scheme, value, acceptable(request), request.entity.contentLengthOption) match {
      case Left(refusal) => Future.successful(Left(refusal))
      case Right(presented) =>
        val read = (buffer: FlatBuffer, pool: UnverifiedBodyPool) =>
          WebhookBodyReader.read(request.entity, buffer, pool.readDeadline, WebhookRefusal.SignedReadTimeout)
        val sent = scheme.idHeader.fold[SentDeliveryId](SentDeliveryId.Body)(name => SentDeliveryId.Header(headerLines(request, name)))
        signed.deliver(sourceId, scheme, presented, clientIpLimiter.addressKey(request), scheme.isSetupCheck(header(request, _)), read, sent)
    }

  private def headerLines(request: HttpRequest, name: String): Seq[String] = request.headers.filter(_.lowercaseName == name).map(_.value)

  private def acceptable(request: HttpRequest): Boolean = {
    val media = request.entity.contentType.mediaType
    media.mainType == "application" && (media.subType == "json" || media.subType.endsWith("+json")) &&
    !request.headers.exists(_.lowercaseName == "content-encoding")
  }

  /** The token path's read, into an array of the size its shared reservation already covers (the declared length, else the limit). */
  private def readReserved(entity: RequestEntity)(implicit ec: ExecutionContext, mat: Materializer): Future[Either[WebhookRefusal, ByteString]] = {
    val max      = WebhookPayloadReader.MaxBodyBytes
    val reserved = entity.contentLengthOption.filter(_ <= max).fold(max)(_.toInt)
    val buffer   = new FlatBuffer(reserved, max, _ => true, _ => ())
    WebhookBodyReader.read(entity, buffer, WebhookIngestSettings.BodyReadDeadline, WebhookRefusal.ReadTimeout)
  }

  private def refuse(refusal: WebhookRefusal): Route = {
    val response: Route = complete(StatusCode.int2StatusCode(refusal.status), ErrorResponse(refusal.message))
    refusal.retryAfterSeconds.fold(response)(seconds => respondWithHeader(`Retry-After`(seconds))(response))
  }
}
