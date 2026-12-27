package com.helio.domain.connectors

import com.helio.domain.engine.SourceReadLimits
import com.helio.services.sources.PinnedExchange
import org.apache.pekko.actor.Cancellable
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.model.{HttpHeader, HttpRequest, Uri}
import spray.json.JsValue

import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger, AtomicReference}
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}

/** One response of a REST request: its parsed body and its headers. `bodyBytes` (HEL-2218) is the size of the body on the wire, set by
 *  `RestRequestIssuer`; `-1` for a page that was not read from a response. */
final case class PageResponse(json: JsValue, headers: Seq[HttpHeader], bodyBytes: Long = -1L)

/** The rows of a paged fetch (at most `cap`, already cut) and the number of pages requested. `check` (HEL-1901) is the
 *  page-one early-stop verdict: `Clean` for every ordinary ending. */
final case class PagedRows(rows: Vector[JsValue], truncated: Boolean, pages: Int, check: PagingCheck = PagingCheck.Clean)

/** HEL-1013: the paging loop. Every page is issued through `issue`, the driver's single guarded issuer; this class owns
 *  only the sequencing, the stop conditions, the request bound and the total time budget.
 *
 *  `issue(request, afterGuard, bodyTimeout, timeLeft)` must run the egress guard first, then `afterGuard`, and read a 2xx
 *  body within `bodyTimeout()` (`None` = the deadline has passed: discard the body instead). `timeLeft()` is the paging
 *  budget left, on `nowMillis` (HEL-597: a fake clock in tests; monotonic by default), so a retry can refuse a wait that
 *  would cross the deadline. */
final class RestPagedFetch(
    system: ActorSystem[_],
    issue: (HttpRequest, HttpRequest => Either[String, Unit], () => Option[FiniteDuration], () => Option[FiniteDuration]) => Future[Either[String, PageResponse]],
    toRows: JsValue => Either[String, Vector[JsValue]],
    reapplyAuth: Uri => Uri,
    totalTimeout: FiniteDuration,
    // Test seam: replaces the deadline timer, so a test can prove the checks below hold in the window before it fires.
    startTimer: Option[(FiniteDuration, Runnable) => Cancellable] = None,
    nowMillis: () => Long = RestRetryTiming.monotonicMillis,
    // HEL-1961 D4b: the read's reservations. A page's row extraction runs as in-flight work that cannot START once the read is closed (the page is then
    // dropped as the time-budget error) and, once started, keeps the page's parse reservation until it returns, even if the deadline completes the fetch.
    reads: ReadReservations = ReadReservations.Off,
    // HEL-1987 D2: the read's rows account. Each page's kept rows are charged (non-waiting) as they are extracted, BEFORE the page's parse
    // reservation or the opt-in permit is released at the next `begin`/`finish`, so extracted rows are never priced by neither.
    account: RowsAccount = null,
    // HEL-595: the source's own paging budget, when `totalTimeout` is only what a repeated read has left of it.
    reportedTimeout: Option[FiniteDuration] = None
)(implicit ec: ExecutionContext) {

  private def originOf(uri: Uri): (String, String, Int) = (uri.scheme.toLowerCase, uri.authority.host.address.toLowerCase, uri.effectivePort)

  private def budgetText: String = {
    val budget = reportedTimeout.getOrElse(totalTimeout)
    if (budget.toMillis % 1000 == 0) s"${budget.toSeconds} s" else s"${budget.toMillis} ms"
  }

  def fetch(request: HttpRequest, pagination: RestPagination, cap: Int): Future[Either[String, PagedRows]] = {
    val deadlineAt = nowMillis() + totalTimeout.toMillis
    val hit       = new AtomicBoolean(false)
    val completed = new AtomicInteger(0)
    val result    = Promise[Either[String, PagedRows]]()
    def budgetError = Left(s"Pagination exceeded its $budgetText total time budget after ${completed.get} completed pages")

    def overdue: Boolean = hit.get || nowMillis() >= deadlineAt
    // HEL-1901: set only while the advisory page-one probe is outstanding; the deadline then completes the fetch with page
    // one (inconclusive) instead of the budget error, so a probe can never turn a fetch that succeeds today into a failure.
    val probingPageOne = new AtomicReference[Option[PagedRows]](None)
    val onDeadline = new Runnable {
      def run(): Unit = { hit.set(true); result.trySuccess(probingPageOne.get().map(Right(_)).getOrElse(budgetError)); () }
    }
    val timer      = startTimer.fold(system.scheduler.scheduleOnce(totalTimeout, onDeadline))(_(totalTimeout, onDeadline))

    val firstUri = RestPagination.firstUri(pagination, request.uri)
    val first    = if (firstUri == request.uri) request else request.withUri(reapplyAuth(firstUri))
    val origin   = originOf(first.uri)
    val sameOrigin: HttpRequest => Either[String, Unit] = r =>
      if (originOf(r.uri) == origin) Right(())
      else Left("The next page is on a different origin than the source, so it was refused to keep credentials from being sent there")
    val timeLeft: () => Option[FiniteDuration] = () =>
      Some(if (hit.get) Duration.Zero else math.max(0L, deadlineAt - nowMillis()).millis)
    // What a page or probe may take: the request is aborted then. A few ms over the time left, so it ends AFTER the timer above answers.
    val bodyTimeout: () => Option[FiniteDuration] = () => {
      val left = timeLeft().get
      if (left <= Duration.Zero) None else Some(left.min(PinnedExchange.RequestTimeout).max(1.millis) + 5.millis)
    }
    val maxRequests = pagination.effectiveMaxRequests

    def loop(req: HttpRequest, n: Int, acc: Vector[JsValue], seen: Set[String]): Future[Either[String, PagedRows]] =
      if (overdue) Future.successful(budgetError)
      else {
        def named(err: String): Left[String, PagedRows] = Left(if (n == 1) err else s"Page $n: $err")
        issue(req, sameOrigin, bodyTimeout, timeLeft).flatMap {
          case Left(_) if overdue  => Future.successful(budgetError)
          case Left(err)           => Future.successful(named(err))
          case Right(_) if overdue => Future.successful(budgetError)
          case Right(page) =>
            reads.extracting(toRows(page.json).map(rows => (rows, acc ++ rows))) match {
              case None              => Future.successful(budgetError) // the read closed before extraction began
              case Some(Left(err))   => Future.successful(named(err))
              case Some(Right((rows, all))) if account != null && !account.charge(RestRowEstimate.bytes(rows.take(math.max(0, cap - acc.size)))) =>
                // the rows pool is full right now: a non-waiting refusal, the read ends and its unit releases everything
                Future.successful(named(SourceReadLimits.SourceRowsBusyMessage))
              case Some(Right((rows, all))) =>
                completed.set(n)
                if (all.size > cap) Future.successful(Right(PagedRows(all.take(cap), truncated = true, pages = n)))
                else
                  RestPagination.next(pagination, firstUri, req.uri, n, page.json, page.headers, rows.size, seen) match {
                    case Left(err)   => Future.successful(Left(s"Page $n: $err"))
                    case Right(None) =>
                      if (n == 1) pageOneEnded(first, all, page, probingPageOne)
                      else Future.successful(Right(PagedRows(all, truncated = false, pages = n)))
                    case Right(Some(next)) =>
                      if (n >= maxRequests)
                        Future.successful(
                          Left(SourceReadLimits.maxRequestsMessage(maxRequests, RestPagination.MaxMaxRequests))
                        )
                      else loop(first.withUri(reapplyAuth(next.uri)), n + 1, all, seen + next.key)
                  }
            }
        }
      }

    // HEL-1901: paging ended after page one. Path styles check the response itself; page/offset styles probe once when
    // page one was short. Never fails the fetch and never returns probe rows.
    def pageOneEnded(
        firstReq: HttpRequest,
        rows: Vector[JsValue],
        page: PageResponse,
        probing: AtomicReference[Option[PagedRows]]
    ): Future[Either[String, PagedRows]] = {
      def done(check: PagingCheck) = Future.successful(Right(PagedRows(rows, truncated = false, pages = 1, check = check)))
      RestPagination.pathEarlyStop(pagination, rows.size, page.json, page.headers) match {
        case Some(stop) => done(PagingCheck.Stopped(stop))
        case None =>
          RestPagination.probeUri(pagination, firstUri, rows.size) match {
            case None => done(PagingCheck.Clean)
            case Some(_) if maxRequests < 2 => done(PagingCheck.Inconclusive)
            case Some(uri) =>
              probing.set(Some(PagedRows(rows, truncated = false, pages = 1, check = PagingCheck.Inconclusive)))
              if (overdue) done(PagingCheck.Inconclusive)
              else
                issue(firstReq.withUri(reapplyAuth(uri)), sameOrigin, bodyTimeout, timeLeft).map {
                  case Right(probe) if !overdue =>
                    reads.extracting(toRows(probe.json)) match {
                      case Some(Right(probeRows)) if probeRows.nonEmpty && probeRows != rows =>
                        Right(PagedRows(rows, truncated = false, pages = 1, check = PagingCheck.Stopped(RestPagination.clampStop(pagination, rows.size))))
                      case Some(Right(_)) => Right(PagedRows(rows, truncated = false, pages = 1, check = PagingCheck.Clean))
                      case _              => Right(PagedRows(rows, truncated = false, pages = 1, check = PagingCheck.Inconclusive)) // extraction failed, or the read closed first
                    }
                  case _ => Right(PagedRows(rows, truncated = false, pages = 1, check = PagingCheck.Inconclusive))
                }
          }
      }
    }

    val paging = loop(first, 1, Vector.empty, Set(first.uri.toString))
    reads.track(paging) // the timer can answer while the loop is still in a request
    paging.onComplete { t =>
      timer.cancel()
      result.tryComplete(t)
    }
    result.future
  }
}
