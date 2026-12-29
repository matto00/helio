package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.PinnedExchange
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Sink
import org.slf4j.LoggerFactory
import spray.json._

import java.net.InetAddress
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.control.NonFatal
import scala.util.{Failure, Success, Try}

/** The guarded request issuer of [[RestApiConnectorDriver]], moved out of the driver unchanged (HEL-1903). Logs under
 *  the driver's own category so every log line keeps its name. Every request is sent through [[PinnedExchange]], under one
 *  deadline for lookup, connect, headers and body: `requestTimeout` at most. */
private[connectors] final class RestRequestIssuer(
    resolveHost: String => Try[Array[InetAddress]],
    isBlocked: (String, InetAddress) => Boolean,
    val requestTimeout: FiniteDuration = PinnedExchange.RequestTimeout,
    // The two seams of `PinnedExchange`, for a test of a request that does not end after its abort.
    teardownBound: FiniteDuration = PinnedExchange.TeardownBound,
    sender: Option[PinnedExchange.Sender] = None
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
   *  cycle-3 DNS-rebinding fix). The host lookup is waited for at most `within`. */
  private def guard(request: HttpRequest, within: FiniteDuration): Future[Either[String, InetAddress]] =
    PinnedExchange.resolve(request.uri.toString, resolveHost, isBlocked, within)

  /** The server's default 2xx body limit; a source's own `maxResponseBytes` above it is an opt-in read (HEL-1012). */
  private[connectors] val defaultLimit: Long = RestResponseReads.maxStrictBytes(system)

  private[connectors] def issueAndParse(request: HttpRequest, limit: Long = defaultLimit, reads: ReadReservations = ReadReservations.Off): Future[Either[String, JsValue]] =
    issuePage(request, limit = limit, reads = reads).map(_.map(_.json))

  /** The one guarded request issuer for a REST fetch (HEL-1013 C3): the HEL-879 guard runs first, then `afterGuard`
   *  (the paging same-origin check), then the request is sent pinned to the validated address. `bodyTimeout` is the time
   *  the request may take (`None`: the paging deadline has passed). */
  private[connectors] def issuePage(
      request: HttpRequest,
      afterGuard: HttpRequest => Either[String, Unit] = _ => Right(()),
      bodyTimeout: () => Option[FiniteDuration] = () => Some(requestTimeout),
      limit: Long = defaultLimit,
      reads: ReadReservations = ReadReservations.Off
  ): Future[Either[String, PageResponse]] =
    issueOutcome(limit, reads)(request, afterGuard, bodyTimeout, _ => false).map {
      case PageOutcome.Completed(result) => result
      case PageOutcome.Retryable(code, _) => Left(s"HTTP $code")
    }

  private val PagingBudgetPassed = "Pagination total time budget exceeded"

  private def refusal(message: String): PageOutcome = PageOutcome.Completed(Left(message))

  /** HEL-595: the repeat of a single (unpaged) request, in the time `left` of its limit; out of time it says so, not the paging text. */
  private[connectors] def issueRepeat(
      request: HttpRequest,
      left: () => Option[FiniteDuration],
      limit: Long,
      reads: ReadReservations
  ): Future[Either[String, PageResponse]] =
    issueOutcome(limit, reads, budgetPassed = "Read time limit exceeded")(request, _ => Right(()), left, _ => false).map {
      case PageOutcome.Completed(result)  => result
      case PageOutcome.Retryable(code, _) => Left(s"HTTP $code")
    }

  /** [[issuePage]] with HEL-597's seam: a status `retryable` accepts is returned as a [[PageOutcome.Retryable]] with its
   *  body discarded unread, so no body can reach a message; everything else is exactly [[issuePage]].
   *
   *  HEL-1961: a default-limit read (`limit <= defaultLimit`, `reads` enabled) first takes its principal slot and its body reservation, BEFORE
   *  the request is sent, scans every 2xx body, refuses one whose parse-heap estimate is over budget, and reserves the estimate before decoding.
   *  Those waits are bounded by `bodyTimeout` and the pools' own bound, not by the request's deadline. `onSend` is told the lookup's time as
   *  the request is sent. `budgetPassed` is the refusal when `bodyTimeout` has run out: a paged read's text unless the caller names its own limit. */
  private[connectors] def issueOutcome(
      limit: Long,
      reads: ReadReservations = ReadReservations.Off,
      onSend: FiniteDuration => Unit = _ => (),
      budgetPassed: String = PagingBudgetPassed
  )(
      request: HttpRequest,
      afterGuard: HttpRequest => Either[String, Unit],
      bodyTimeout: () => Option[FiniteDuration],
      retryable: Int => Boolean
  ): Future[PageOutcome] =
    bodyTimeout() match {
      case None => Future.successful(refusal(budgetPassed))
      case Some(within) =>
        val started = System.nanoTime()
        // Only the lookup's failure is mapped here: `send` maps its own, and a failed reservation propagates as it always has.
        guard(request, within.min(requestTimeout)).transformWith {
          case Failure(e) => Future.successful(failed(request, e, limit))
          case Success(guarded) =>
            val lookup = (System.nanoTime() - started).nanos
            guarded.flatMap(address => afterGuard(request).map(_ => address)) match {
              case Left(err) => Future.successful(PageOutcome.Completed(Left(err)))
              case Right(address) =>
                def sent(hold: Option[PageHold]): PinnedExchange.Running[PageOutcome] = {
                  onSend(lookup)
                  send(address, request, limit, bodyTimeout, lookup, retryable, hold, reads, budgetPassed)
                }
                if (reads.enabled && limit <= defaultLimit) reserved(limit, reads, bodyTimeout, budgetPassed)(hold => sent(Some(hold)))
                else sent(None).answer
            }
        }
    }

  /** Takes the slot and the body reservation, then runs `send`. What the page still owns is released when its outcome is known AND its
   *  request has ended (the same moment, unless the request did not end after its abort). */
  private def reserved(limit: Long, reads: ReadReservations, bodyTimeout: () => Option[FiniteDuration], budgetPassed: String)(
      send: PageHold => PinnedExchange.Running[PageOutcome]
  ): Future[PageOutcome] =
    if (bodyTimeout().isEmpty) Future.successful(refusal(budgetPassed))
    else
      reads.begin(limit, bodyTimeout).flatMap {
        case Left(err) =>
          Future.successful(refusal(if (bodyTimeout().isEmpty) budgetPassed else err))
        case Right(hold) =>
          if (bodyTimeout().isEmpty) { hold.releaseAll(); Future.successful(refusal(budgetPassed)) }
          else {
            val running =
              try send(hold)
              catch { case NonFatal(e) => PinnedExchange.Running(Future.failed[PageOutcome](e), Future.unit) }
            running.answer.transform { r => running.ended.onComplete(_ => hold.releaseAll())(ExecutionContext.parasitic); r }
          }
      }

  /** HEL-595: outbound replies are never quoted in the log. What a failure line says of an exception is its class and those of its causes (at
   *  most [[MaxCauses]] classes in all): no message and no throwable. */
  private def failureLine(what: String, request: HttpRequest, connectorId: Option[String], e: Throwable): String = {
    val classes = Iterator.iterate(e)(_.getCause).takeWhile(_ != null).take(MaxCauses).map(_.getClass.getName).toList
    val causes  = if (classes.sizeIs > 1) classes.tail.mkString(" causedBy=", ",", "") else ""
    val id      = connectorId.fold("")(c => s" connector=$c")
    s"$what failed: host=${request.uri.authority.host.address}$id exception=${classes.head}$causes"
  }

  private val MaxCauses = 5

  private def failed(request: HttpRequest, e: Throwable, limit: Long): PageOutcome =
    // HEL-1964: a body over its size limit is the caller's configuration (maxResponseBytes), so it names the limit and how to raise it.
    if (RestResponseReads.isBodyTooLarge(e)) {
      log.warn(s"REST source body over its $limit-byte limit")
      PageOutcome.Completed(Left(SourceReadLimits.bodyTooLargeMessage(limit)))
    } else {
      // HEL-311: keep the "Request failed" category prefix, drop the raw
      // exception tail; log the cause's class.
      log.error(failureLine("REST source request", request, None, e))
      PageOutcome.Completed(Left("Request failed"))
    }

  /** Sends one request and reads its reply to the end inside the deadline; a 2xx body is decoded afterwards, outside it, so neither the
   *  connection nor the deadline covers the parse. */
  private def send(
      address: InetAddress,
      request: HttpRequest,
      limit: Long,
      bodyTimeout: () => Option[FiniteDuration],
      lookup: FiniteDuration,
      retryable: Int => Boolean,
      hold: Option[PageHold],
      reads: ReadReservations,
      budgetPassed: String
  ): PinnedExchange.Running[PageOutcome] =
    bodyTimeout() match {
      case None => PinnedExchange.Running(Future.successful(refusal(budgetPassed)), Future.unit)
      case Some(time) =>
        val timeout  = time.min(requestTimeout - lookup).max(1.millis)
        val exchange = PinnedExchange(request, address, timeout, teardownBound, sender)(readReply(request, limit, bodyTimeout, retryable, hold, budgetPassed))
        reads.track(exchange.ended)
        val outcome = exchange.answer
          .flatMap {
            case Left(finished)            => Future.successful(finished)
            case Right((entity, response)) => decode(entity, response, limit, hold, bodyTimeout, budgetPassed)
          }
          .recover { case e => failed(request, e, limit) }
        PinnedExchange.Running(outcome, exchange.ended)
    }

  private def readReply(
      request: HttpRequest,
      limit: Long,
      bodyTimeout: () => Option[FiniteDuration],
      retryable: Int => Boolean,
      hold: Option[PageHold],
      budgetPassed: String
  )(response: HttpResponse): Future[Either[PageOutcome, (HttpEntity.Strict, HttpResponse)]] = {
    // Never drained in the background: what is not read is cancelled, which closes the connection.
    def cancelled(outcome: PageOutcome): Future[Either[PageOutcome, (HttpEntity.Strict, HttpResponse)]] = {
      response.entity.dataBytes.runWith(Sink.cancelled)
      Future.successful(Left(outcome))
    }
    // HEL-1877: branch on the status BEFORE reading the body, so a non-2xx body is read only up to
    // `RemoteErrorText.MaxBodyBytes` (then the connection is closed) instead of whole.
    // HEL-879 design.md Decision 3: explicit 2xx-range check, matching
    // ContentSourceSupport.fetchUrl's idiom -- `StatusCode.isSuccess()`
    // is `true` for 3xx too (`Redirection` extends the same
    // `HttpSuccess` marker as `Success`), which would otherwise parse
    // a redirect stub's body as though it were the real response.
    val code = response.status.intValue()
    RestSignIn.mark(request, code)
    if (code >= 200 && code < 300) {
      hold.foreach(_.shrinkBody(response.entity.contentLengthOption))
      bodyTimeout() match {
        case None          => cancelled(refusal(budgetPassed))
        case Some(timeout) => response.entity.toStrict(timeout, limit).map(entity => Right((entity, response)))
      }
    } else if (retryable(code)) cancelled(PageOutcome.Retryable(code, PageOutcome.retryAfterOf(response)))
    else RestResponseReads.errorText(response, code, RestTokenRedaction.scrub(request, _)).map(text => Left(PageOutcome.Completed(Left(text))))
  }

  /** The 2xx body, held strictly: opt-in reads are counted against the value budget (HEL-1012 D11); default reads are counted, estimated and
   *  refused over budget, then reserve their estimate (HEL-1961 D3/D4) before the body is decoded and parsed. */
  private def decode(
      entity: HttpEntity.Strict,
      response: HttpResponse,
      limit: Long,
      hold: Option[PageHold],
      bodyTimeout: () => Option[FiniteDuration],
      budgetPassed: String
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
            if (!granted) PageOutcome.Completed(Left(if (bodyTimeout().isEmpty) budgetPassed else LargeReadGate.BusyMessage))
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
   *  The whole test (lookup, connect, headers, the 2xx size count, the error-body prefix) has `deadline`, which is under the
   *  server's request timeout so the caller gets a message instead of a 503. It holds no capacity, so it is answered at the
   *  deadline whether or not the aborted request has ended. */
  private[connectors] def issueTest(
      request: HttpRequest,
      limit: Long = defaultLimit,
      connectorId: Option[String] = None,
      deadline: FiniteDuration = ConnectionTestFailure.TestDeadline,
      // HEL-2293: false keeps the excerpt of the reply out of the log line (Google's `400` repeats the tab's name there).
      logExcerpt: Boolean = true
  ): Future[Either[String, Unit]] = {
    val result = Promise[Either[String, Unit]]()
    def timedOut(): Unit =
      if (result.trySuccess(Left(ConnectionTestFailure.timeoutMessage(deadline)))) logFailure(request, connectorId, "deadline", "", "")
    val timer   = system.classicSystem.scheduler.scheduleOnce(deadline)(timedOut())
    val started = System.nanoTime()
    guard(request, deadline)
      .flatMap {
        case Left(err) => Future.successful(Left(err))
        case Right(address) =>
          val left = (deadline - (System.nanoTime() - started).nanos).max(1.millis)
          runTest(request, address, left, limit, connectorId, logExcerpt)
      }
      .onComplete { outcome =>
        timer.cancel()
        outcome match {
          case Failure(_: PinnedExchange.DeadlinePassed) => timedOut()
          case other                                     => result.tryComplete(other)
        }
      }
    result.future
  }

  private def runTest(request: HttpRequest, address: InetAddress, timeout: FiniteDuration, limit: Long, connectorId: Option[String], logExcerpt: Boolean): Future[Either[String, Unit]] =
    PinnedExchange[Either[String, Unit]](request, address, timeout) { response =>
      val code = response.status.intValue()
      RestSignIn.mark(request, code)
      if (code >= 200 && code < 300) RestResponseReads.countWithinLimit(response.entity, limit).map(_ => Right(()))
      else
        RemoteErrorText.readBodyPrefix(response.entity.dataBytes, RemoteErrorText.MaxBodyBytes, 30.seconds).map { prefix =>
          val body        = prefix.utf8String
          val contentType = response.entity.contentType.mediaType.toString
          val location    = response.headers.find(_.lowercaseName == "location").map(_.value)
          val excerpt     = if (logExcerpt) ConnectionTestFailure.excerpt(body, prefix.length >= RemoteErrorText.MaxBodyBytes, request) else ""
          logFailure(request, connectorId, code.toString, contentKind(response.entity.contentType), excerpt)
          Left(ConnectionTestFailure.forStatus(code, contentType, body, location, request))
        }
    }.answer.recover {
      case e if RestResponseReads.isBodyTooLarge(e) =>
        log.warn(s"REST source body over its $limit-byte limit")
        Left(SourceReadLimits.bodyTooLargeMessage(limit))
      case e if !e.isInstanceOf[PinnedExchange.DeadlinePassed] =>
        log.warn(failureLine("REST connection test", request, Some(connectorId.getOrElse("-")), e))
        Left(ConnectionTestFailure.forException(e))
    }

  /** The kind of a reply's body, as one of a fixed set of words: the log names it without any text of the reply's own header. */
  private def contentKind(contentType: ContentType): String = {
    val media = contentType.mediaType
    if (contentType == ContentTypes.NoContentType) "none"
    else if (media.subType == "json" || media.subType.endsWith("+json")) "json"
    else if (media.subType == "html" || media.subType == "xhtml+xml") "html"
    else if (media.mainType == "text") "text"
    else "other"
  }

  /** The one warn line of a failed test (never request headers, the credential or the URL's user-info). Of the reply it holds the status,
   *  the body's kind (HEL-595: a fixed word) and the redacted excerpt. */
  private def logFailure(request: HttpRequest, connectorId: Option[String], status: String, kind: String, excerpt: String): Unit =
    log.warn(s"""REST connection test failed: host=${request.uri.authority.host.address} connector=${connectorId.getOrElse("-")} status=$status contentType="$kind" excerpt="$excerpt"""")
}
