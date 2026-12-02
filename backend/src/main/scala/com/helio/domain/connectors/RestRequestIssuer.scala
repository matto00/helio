package com.helio.domain.connectors

import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.settings.ConnectionPoolSettings
import org.apache.pekko.stream.Materializer
import org.slf4j.LoggerFactory
import spray.json._

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}
import scala.util.Try

/** The guarded request issuer of [[RestApiConnectorDriver]], moved out of the driver unchanged (HEL-1903). Logs under
 *  the driver's own category so every log line keeps its name. */
private[connectors] final class RestRequestIssuer(
    resolveHost: String => Try[Array[InetAddress]],
    isBlocked: (String, InetAddress) => Boolean
)(implicit system: ActorSystem[_]) {

  private val log = LoggerFactory.getLogger(classOf[RestApiConnectorDriver])

  private implicit val ec: ExecutionContext = system.executionContext
  private implicit val mat: Materializer    = Materializer(system)

  /** HEL-879 design.md Decision 2: the SSRF guard sits HERE — the request-
   *  ISSUING choke point both `doFetch` (resolved-Connector path) and
   *  `fetchEphemeral` (bare-URL path) funnel through — keyed on
   *  `request.uri.toString`, the final, post-templating, post-`joinUrl` URI.
   *  A request not issued through `issueAndParse`/`issueTest` is not issued
   *  at all, so any future REST entry point is covered automatically. Runs
   *  BEFORE any connection is opened; on success, pins the actual TCP
   *  connection to the validated `InetAddress` (design.md Decision 1/HEL-215
   *  cycle-3 DNS-rebinding fix) instead of using the shared, unpinned
   *  `poolSettings`. */
  private def guardedPoolSettings(request: HttpRequest): Either[String, ConnectionPoolSettings] =
    ContentSourceSupport.validateAndResolve(request.uri.toString, resolveHost, isBlocked).map { pinnedAddress =>
      ContentSourceSupport.pinnedPoolSettings(pinnedAddress)
    }

  private[connectors] def issueAndParse(request: HttpRequest): Future[Either[String, JsValue]] =
    issuePage(request).map(_.map(_.json))

  /** The one guarded request issuer for a REST fetch (HEL-1013 C3): the HEL-879 guard runs first, then `afterGuard`
   *  (the paging same-origin check), then the request is sent pinned to the validated address. `bodyTimeout` bounds the
   *  2xx body read (`None`: the paging deadline has passed, so the body is discarded unread). */
  private[connectors] def issuePage(
      request: HttpRequest,
      afterGuard: HttpRequest => Either[String, Unit] = _ => Right(()),
      bodyTimeout: () => Option[FiniteDuration] = () => Some(30.seconds)
  ): Future[Either[String, PageResponse]] =
    issueOutcome(request, afterGuard, bodyTimeout, _ => false).map {
      case PageOutcome.Completed(result) => result
      case PageOutcome.Retryable(code, _) => Left(s"HTTP $code")
    }

  /** [[issuePage]] with HEL-597's seam: a status `retryable` accepts is returned as a [[PageOutcome.Retryable]] with its
   *  body discarded unread, so no body can reach a message; everything else is exactly [[issuePage]]. */
  private[connectors] def issueOutcome(
      request: HttpRequest,
      afterGuard: HttpRequest => Either[String, Unit],
      bodyTimeout: () => Option[FiniteDuration],
      retryable: Int => Boolean
  ): Future[PageOutcome] =
    guardedPoolSettings(request).flatMap(settings => afterGuard(request).map(_ => settings)) match {
      case Left(err) => Future.successful(PageOutcome.Completed(Left(err)))
      case Right(settings) =>
        Http(system.classicSystem)
          .singleRequest(request, settings = settings)
          .flatMap[PageOutcome] { response =>
            // HEL-1877: branch on the status BEFORE reading the body, so a non-2xx body is read only up to
            // `RemoteErrorText.MaxBodyBytes` (then the connection is closed) instead of whole.
            // HEL-879 design.md Decision 3: explicit 2xx-range check, matching
            // ContentSourceSupport.fetchUrl's idiom -- `StatusCode.isSuccess()`
            // is `true` for 3xx too (`Redirection` extends the same
            // `HttpSuccess` marker as `Success`), which would otherwise parse
            // a redirect stub's body as though it were the real response.
            val code = response.status.intValue()
            if (code >= 200 && code < 300) {
              bodyTimeout() match {
                case None =>
                  response.discardEntityBytes()
                  Future.successful(PageOutcome.Completed(Left("Pagination total time budget exceeded")))
                case Some(timeout) =>
                  response.entity.toStrict(timeout, RestResponseReads.maxStrictBytes(system)).map { entity =>
                    PageOutcome.Completed(
                      Try(entity.data.utf8String.parseJson).toEither
                        .map(PageResponse(_, response.headers))
                        .left
                        .map { e =>
                          // HEL-311: keep the curated category prefix, drop the raw
                          // parser-exception tail; log the cause.
                          log.error("Failed to parse JSON response from REST source", e)
                          "Failed to parse JSON response"
                        }
                    )
                  }
              }
            } else if (retryable(code)) {
              response.discardEntityBytes()
              Future.successful(PageOutcome.Retryable(code, PageOutcome.retryAfterOf(response)))
            } else {
              RestResponseReads.errorText(response, code).map(text => PageOutcome.Completed(Left(text)))
            }
          }
          .recover { case e =>
            // HEL-311: keep the "Request failed" category prefix, drop the raw
            // exception tail; log the cause.
            log.error("REST source request failed", e)
            PageOutcome.Completed(Left("Request failed"))
          }
    }

  private[connectors] def issueTest(request: HttpRequest): Future[Either[String, Unit]] =
    guardedPoolSettings(request) match {
      case Left(err) => Future.successful(Left(err))
      case Right(settings) =>
        Http(system.classicSystem)
          .singleRequest(request, settings = settings)
          .flatMap { response =>
            val code = response.status.intValue()
            if (code >= 200 && code < 300) RestResponseReads.countWithinLimit(response.entity).map(_ => Right(()))
            else RestResponseReads.errorText(response, code).map(Left(_))
          }
          .recover { case e =>
            log.error("REST source request failed", e)
            Left("Request failed")
          }
    }
}
