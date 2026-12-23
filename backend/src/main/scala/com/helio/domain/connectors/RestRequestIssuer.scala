package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.settings.ConnectionPoolSettings
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Sink
import org.slf4j.LoggerFactory
import spray.json._

import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.Try
import scala.util.control.NonFatal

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

  /** The server's default 2xx body limit; a source's own `maxResponseBytes` above it is an opt-in read (HEL-1012). */
  private[connectors] val defaultLimit: Long = RestResponseReads.maxStrictBytes(system)

  private[connectors] def issueAndParse(request: HttpRequest, limit: Long = defaultLimit, reads: ReadReservations = ReadReservations.Off): Future[Either[String, JsValue]] =
    issuePage(request, limit = limit, reads = reads).map(_.map(_.json))

  /** The one guarded request issuer for a REST fetch (HEL-1013 C3): the HEL-879 guard runs first, then `afterGuard`
   *  (the paging same-origin check), then the request is sent pinned to the validated address. `bodyTimeout` bounds the
   *  2xx body read (`None`: the paging deadline has passed, so the body is discarded unread). */
  private[connectors] def issuePage(
      request: HttpRequest,
      afterGuard: HttpRequest => Either[String, Unit] = _ => Right(()),
      bodyTimeout: () => Option[FiniteDuration] = () => Some(30.seconds),
      limit: Long = defaultLimit,
      reads: ReadReservations = ReadReservations.Off
  ): Future[Either[String, PageResponse]] =
    issueOutcome(limit, reads)(request, afterGuard, bodyTimeout, _ => false).map {
      case PageOutcome.Completed(result) => result
      case PageOutcome.Retryable(code, _) => Left(s"HTTP $code")
    }

  private val BudgetPassed = "Pagination total time budget exceeded"

  /** [[issuePage]] with HEL-597's seam: a status `retryable` accepts is returned as a [[PageOutcome.Retryable]] with its
   *  body discarded unread, so no body can reach a message; everything else is exactly [[issuePage]].
   *
   *  HEL-1961: a default-limit read (`limit <= defaultLimit`, `reads` enabled) first takes its principal slot and its body reservation, BEFORE
   *  the request is sent, scans every 2xx body, refuses one whose parse-heap estimate is over budget, and reserves the estimate before decoding. */
  private[connectors] def issueOutcome(limit: Long, reads: ReadReservations = ReadReservations.Off)(
      request: HttpRequest,
      afterGuard: HttpRequest => Either[String, Unit],
      bodyTimeout: () => Option[FiniteDuration],
      retryable: Int => Boolean
  ): Future[PageOutcome] =
    guardedPoolSettings(request).flatMap(settings => afterGuard(request).map(_ => settings)) match {
      case Left(err) => Future.successful(PageOutcome.Completed(Left(err)))
      case Right(settings) =>
        if (reads.enabled && limit <= defaultLimit) reserved(limit, reads, bodyTimeout) { hold =>
          send(settings, request, limit, bodyTimeout, retryable, Some(hold))
        }
        else send(settings, request, limit, bodyTimeout, retryable, None)
    }

  /** Takes the slot and the body reservation, then runs `send`; releases whatever the page still owns when its outcome is known. */
  private def reserved(limit: Long, reads: ReadReservations, bodyTimeout: () => Option[FiniteDuration])(
      send: PageHold => Future[PageOutcome]
  ): Future[PageOutcome] =
    if (bodyTimeout().isEmpty) Future.successful(PageOutcome.Completed(Left(BudgetPassed)))
    else
      reads.begin(limit, bodyTimeout).flatMap {
        case Left(err) =>
          Future.successful(PageOutcome.Completed(Left(if (bodyTimeout().isEmpty) BudgetPassed else err)))
        case Right(hold) =>
          if (bodyTimeout().isEmpty) { hold.releaseAll(); Future.successful(PageOutcome.Completed(Left(BudgetPassed))) }
          else
            (try send(hold) catch { case NonFatal(e) => Future.failed(e) }).transform { r => hold.releaseAll(); r }
      }

  private def send(
      settings: ConnectionPoolSettings,
      request: HttpRequest,
      limit: Long,
      bodyTimeout: () => Option[FiniteDuration],
      retryable: Int => Boolean,
      hold: Option[PageHold]
  ): Future[PageOutcome] =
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
              hold.foreach(_.shrinkBody(response.entity.contentLengthOption))
              bodyTimeout() match {
                case None =>
                  response.discardEntityBytes()
                  Future.successful(PageOutcome.Completed(Left(BudgetPassed)))
                case Some(timeout) =>
                  response.entity.toStrict(timeout, limit).flatMap(entity => decode(entity, response, limit, hold, bodyTimeout))
              }
            } else if (retryable(code)) {
              response.discardEntityBytes()
              Future.successful(PageOutcome.Retryable(code, PageOutcome.retryAfterOf(response)))
            } else {
              RestResponseReads.errorText(response, code, RestTokenRedaction.scrub(request, _)).map(text => PageOutcome.Completed(Left(text)))
            }
          }
          .recover {
            // HEL-1964: a body over its size limit is the caller's configuration (maxResponseBytes), so it names the limit and how to raise it.
            case e if RestResponseReads.isBodyTooLarge(e) =>
              log.warn(s"REST source body over its $limit-byte limit")
              PageOutcome.Completed(Left(SourceReadLimits.bodyTooLargeMessage(limit)))
            case e =>
              // HEL-311: keep the "Request failed" category prefix, drop the raw
              // exception tail; log the cause.
              log.error("REST source request failed", e)
              PageOutcome.Completed(Left("Request failed"))
          }

  /** The 2xx body, held strictly: opt-in reads are counted against the value budget (HEL-1012 D11); default reads are counted, estimated and
   *  refused over budget, then reserve their estimate (HEL-1961 D3/D4) before the body is decoded and parsed. */
  private def decode(
      entity: HttpEntity.Strict,
      response: HttpResponse,
      limit: Long,
      hold: Option[PageHold],
      bodyTimeout: () => Option[FiniteDuration]
  ): Future[PageOutcome] = {
    def parse(): PageOutcome = PageOutcome.Completed(
      Try(entity.data.utf8String.parseJson).toEither
        .map(PageResponse(_, response.headers, entity.data.length))
        .left
        .map { e =>
          // HEL-311: keep the curated category prefix, drop the raw parser-exception tail. The exception is not logged either: its message
          // quotes the reply, which can hold a credential (REST, Sheets and BigQuery reads share this line).
          log.error(s"Failed to parse JSON response from REST source: ${e.getClass.getName}, ${entity.data.length} body bytes")
          "Failed to parse JSON response"
        }
    )
    hold match {
      case None =>
        // HEL-1012 D11: an opt-in body is counted (no String, no AST) BEFORE it is decoded and parsed.
        if (limit > defaultLimit && JsonValueScan.count(entity.data, SourceReadLimits.MaxJsonValues) > SourceReadLimits.MaxJsonValues)
          Future.successful(PageOutcome.Completed(Left(SourceReadLimits.TooManyValuesMessage)))
        else Future.successful(parse())
      case Some(h) =>
        val counts   = JsonValueScan.scanWide(entity.data, Long.MaxValue / 4)
        val estimate = SourceReadLimits.estimateParseBytes(counts.values, counts.keys, entity.data.length.toLong, counts.width)
        if (estimate > h.budgetBytes)
          Future.successful(PageOutcome.Completed(Left(SourceReadLimits.tooDenseMessage(counts.values, entity.data.length.toLong))))
        else
          h.toParse(estimate, bodyTimeout).map { granted =>
            if (!granted) PageOutcome.Completed(Left(if (bodyTimeout().isEmpty) BudgetPassed else LargeReadGate.BusyMessage))
            else {
              val outcome = parse()
              outcome match { case PageOutcome.Completed(Right(_)) => h.parsed(); case _ => () }
              outcome
            }
          }
    }
  }

  /** HEL-1025: a REST connection test. A failure carries a readable message ([[ConnectionTestFailure]]), never a response
   *  body; the detail (host, connector id, status or exception class, content type, redacted excerpt) goes to the log.
   *  The whole test (connect, headers, the 2xx size count, the error-body prefix) races `deadline`, which is under the
   *  server's request timeout so the caller gets a message instead of a 503; a response arriving later is discarded. */
  private[connectors] def issueTest(
      request: HttpRequest,
      limit: Long = defaultLimit,
      connectorId: Option[String] = None,
      deadline: FiniteDuration = ConnectionTestFailure.TestDeadline
  ): Future[Either[String, Unit]] =
    guardedPoolSettings(request) match {
      case Left(err) => Future.successful(Left(err))
      case Right(settings) =>
        val expired = new AtomicBoolean(false)
        val result  = Promise[Either[String, Unit]]()
        val timer = system.classicSystem.scheduler.scheduleOnce(deadline) {
          // The answer is settled before `expired` flips, so a response racing the timer can never win with the discard placeholder.
          if (result.trySuccess(Left(ConnectionTestFailure.timeoutMessage(deadline)))) logFailure(request, connectorId, "deadline", "", "")
          expired.set(true)
        }
        runTest(request, settings, limit, connectorId, expired).onComplete { r =>
          timer.cancel()
          result.tryComplete(r)
        }
        result.future
    }

  private def runTest(request: HttpRequest, settings: ConnectionPoolSettings, limit: Long, connectorId: Option[String], expired: AtomicBoolean): Future[Either[String, Unit]] =
    Http(system.classicSystem)
      .singleRequest(request, settings = settings)
      .flatMap { response =>
        val code = response.status.intValue()
        if (expired.get) {
          // The caller was already answered, so the body is never read: cancel it (the connection is released) rather than
          // drain it, which an endless or slow upstream body would turn into an unbounded hold on a pool connection.
          response.entity.dataBytes.runWith(Sink.cancelled)
          Future.successful(Left(""))
        } else if (code >= 200 && code < 300) RestResponseReads.countWithinLimit(response.entity, limit).map(_ => Right(()))
        else
          RemoteErrorText.readBodyPrefix(response.entity.dataBytes, RemoteErrorText.MaxBodyBytes, 30.seconds).map { prefix =>
            val body        = prefix.utf8String
            val contentType = response.entity.contentType.mediaType.toString
            val location    = response.headers.find(_.lowercaseName == "location").map(_.value)
            logFailure(request, connectorId, code.toString, contentType, ConnectionTestFailure.excerpt(body, prefix.length >= RemoteErrorText.MaxBodyBytes, request))
            Left(ConnectionTestFailure.forStatus(code, contentType, body, location, request))
          }
      }
      .recover {
        case e if RestResponseReads.isBodyTooLarge(e) =>
          log.warn(s"REST source body over its $limit-byte limit")
          Left(SourceReadLimits.bodyTooLargeMessage(limit))
        case e =>
          log.warn(s"REST connection test failed: host=${request.uri.authority.host.address} connector=${connectorId.getOrElse("-")} exception=${e.getClass.getName}", e)
          Left(ConnectionTestFailure.forException(e))
      }

  /** The one warn line of a failed test (never request headers, the credential or the URL's user-info). */
  private def logFailure(request: HttpRequest, connectorId: Option[String], status: String, contentType: String, excerpt: String): Unit =
    log.warn(s"""REST connection test failed: host=${request.uri.authority.host.address} connector=${connectorId.getOrElse("-")} status=$status contentType="$contentType" excerpt="$excerpt"""")
}
