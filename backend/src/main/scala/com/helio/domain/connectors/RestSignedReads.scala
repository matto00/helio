package com.helio.domain.connectors

import com.helio.domain.model.{Connector, RestApiConfig}
import org.apache.pekko.http.scaladsl.model.HttpRequest

import java.util.concurrent.atomic.{AtomicInteger, AtomicReference}
import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future, Promise}

/** The reads of [[RestApiConnectorDriver]] over a resolved Connector: each composes its request from the Connector's credential and, for a
 *  client-credentials Connector whose cached token the API refused, is repeated once within the read's own time limit (HEL-595 D4). The
 *  paged read moved here from the driver with that change. */
private[connectors] trait RestSignedReads { self: RestApiConnectorDriver =>

  private implicit def readContext: ExecutionContext = self.ec

  /** Resolves the Connector and its credential, then runs `attempt` on the composed request (again, once, after a refused cached token). */
  protected def signedRead[A](
      config: RestApiConfig,
      resolveContext: ConnectorResolveContext,
      reads: ReadReservations,
      mayRepeat: () => Boolean = () => true,
      timeLeft: () => Option[FiniteDuration] = () => None
  )(attempt: HttpRequest => Future[Either[String, A]]): Future[Either[String, A]] =
    resolver.resolveConnector(config.connectorId, resolveContext).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(connector) =>
        reads.principal = connector.ownerId.value // HEL-1961 D4a: the tenant who configured the upstream owns the slots
        signedAs(config, connector, mayRepeat, timeLeft)(c => composed(config, connector, c).fold(err => Future.successful(Left(err)), attempt))
    }

  private def signedAs[A](config: RestApiConfig, connector: Connector, mayRepeat: () => Boolean, timeLeft: () => Option[FiniteDuration])(
      attempt: ResolvedCredential => Future[Either[String, A]]
  ): Future[Either[String, A]] = {
    def resolve() = resolver.credentialFor(connector, config)
    resolve().flatMap {
      case Left(err)    => Future.successful(Left(err))
      case Right(first) => signInRepeat(connector, first, () => resolve(), mayRepeat, timeLeft)(attempt)
    }
  }

  protected def composed(config: RestApiConfig, connector: Connector, credential: ResolvedCredential): Either[String, HttpRequest] =
    RestRequestComposer.composeRequest(config, connector, credential.value, sheetsBaseUrl, Some(credential))

  /** The one request of a non-paging read and its time limit: the request timeout covers the first attempt as before, and a repeat gets only
   *  what is left of it. */
  protected final class OneRequest(limit: Long, reads: ReadReservations) {
    // Its own clock, not the retry clock: an unrefused read must not read that one (a spec scripts its readings).
    private val time     = new ReadTimeLimit(requestTimeout, RestRetryTiming.monotonicMillis)
    private val attempts = new AtomicInteger(0)

    def mayRepeat(): Boolean                 = time.left > Duration.Zero
    def timeLeft(): Option[FiniteDuration]   = Some(time.left)

    def send(request: HttpRequest): Future[Either[String, PageResponse]] =
      if (attempts.getAndIncrement() == 0) { time.requestSent(Duration.Zero); issuer.issuePage(request, limit = limit, reads = reads) }
      else issuer.issueRepeat(request, () => Some(time.left).filter(_ > Duration.Zero), limit, reads)
  }

  protected def signedFirstPage(
      config: RestApiConfig,
      resolveContext: ConnectorResolveContext,
      limit: Long,
      reads: ReadReservations
  ): Future[Either[String, PageResponse]] = {
    val page = new OneRequest(limit, reads)
    signedRead(config, resolveContext, reads, page.mayRepeat _, page.timeLeft _)(page.send)
  }

  /** The connection test of a resolved Connector. For one that signs in at a token URL its limit covers the token fetch and the repeat too; every
   *  other auth type is tested as before. */
  protected def signedTest(config: RestApiConfig, resolveContext: ConnectorResolveContext, limit: Long): Future[Either[String, Unit]] =
    resolver.resolveConnector(config.connectorId, resolveContext).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(connector) =>
        val authType = ConnectorAuthShape.parse(connector.config).authType
        val signsIn  = SignInRules.isSignInType(authType)
        val deadline = connectionTestDeadline.fromNow
        def left     = if (signsIn) deadline.timeLeft else connectionTestDeadline
        def test(request: HttpRequest): Future[Either[String, Unit]] =
          if (!signsIn) issuer.issueTest(request, limit, Some(config.connectorId), connectionTestDeadline, logExcerpt = authType != "oauth2")
          else if (left <= Duration.Zero) Future.successful(Left(ConnectionTestFailure.timeoutMessage(connectionTestDeadline)))
          // The outer timer answers first, with the test's own limit in its message.
          else issuer.issueTest(request, limit, Some(config.connectorId), left + 250.millis)
        val tested = signedAs(config, connector, () => left > Duration.Zero, () => None)(c =>
          composed(config, connector, c).fold(err => Future.successful(Left(err)), test))
        if (!signsIn) tested else answeredWithin(connectionTestDeadline, tested)
    }

  private def answeredWithin(limit: FiniteDuration, tested: Future[Either[String, Unit]]): Future[Either[String, Unit]] = {
    val result = Promise[Either[String, Unit]]()
    val timer  = scheduler.scheduleOnce(limit) { result.trySuccess(Left(ConnectionTestFailure.timeoutMessage(limit))); () }
    tested.onComplete { outcome => timer.cancel(); result.tryComplete(outcome) }
    result.future
  }

  /** HEL-1013: follows the configured paging up to `maxRows`. A truncated outcome carries `pagesFetched` and no
   *  `availableRowCount` (the total is unknown); any failure on any page fails the whole fetch. */
  protected def fetchPaged(
      config: RestApiConfig,
      pagination: RestPagination,
      maxRows: Int,
      resolveContext: ConnectorResolveContext,
      limit: Long,
      reads: ReadReservations,
      account: RowsAccount
  ): Future[Either[String, FetchOutcome]] = {
    val completed = new AtomicInteger(0)
    val started   = new AtomicReference[Option[Long]](None)
    def left: FiniteDuration =
      started.get.fold(pagingTotalTimeout)(at => math.max(0L, at + pagingTotalTimeout.toMillis - RestRetryTiming.monotonicMillis()).millis)
    resolver.resolveConnector(config.connectorId, resolveContext).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(connector) =>
        reads.principal = connector.ownerId.value
        // One retrier for both attempts, so a repeat keeps the source's `minIntervalMs` since the refused request.
        val issue = retrier(config, limit, reads).issue _
        signedAs(config, connector, () => completed.get == 0 && left > Duration.Zero, () => Some(left)) { credential =>
          composed(config, connector, credential) match {
            case Left(err) => Future.successful(Left(err))
            case Right(request) =>
              val authShape = ConnectorAuthShape.parse(connector.config)
              val budget    = left
              if (started.get.isEmpty) started.set(Some(RestRetryTiming.monotonicMillis()))
              new RestPagedFetch(
                actorSystem,
                (r, guard, bodyTimeout, timeLeft) =>
                  issue(r, guard, bodyTimeout, timeLeft).map { page => if (page.isRight) completed.incrementAndGet(); page },
                json => toRowsEither(json, config.rootSelector, config.rowShape),
                uri => RestRequestComposer.injectAuthQueryParam(uri, authShape, credential.value),
                budget,
                nowMillis = timing.nowMillis,
                reads = reads,
                account = account,
                reportedTimeout = Some(pagingTotalTimeout)
              ).fetch(request, pagination, maxRows).map(_.map { paged =>
                if (paged.truncated) FetchOutcome(paged.rows, truncated = true, availableRowCount = None, pagesFetched = Some(paged.pages), pagingCheck = Some(paged.check))
                else FetchOutcome(paged.rows, truncated = false, availableRowCount = Some(paged.rows.size.toLong), pagingCheck = Some(paged.check))
              })
          }
        }
    }
  }
}
