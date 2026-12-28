package com.helio.domain.connectors

import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.sources.ContentSourceSupport
import com.helio.testsupport.{TogetherCases, TogetherCasesSupport}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.time.Instant
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}

/** One deadline covers connect, TLS, response headers and body of every REST read, REST connection test and URL source fetch. When it passes the
 *  caller gets the curated error, the SERVER sees the connection close and no capacity stays held. Real loopback sockets ([[StallingServer]]). */
class RestReadDeadlineSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TogetherCasesSupport {

  private implicit val system: ActorSystem[Nothing] = ActorSystem[Nothing](Behaviors.empty[Nothing], "rest-read-deadline-spec")
  private implicit val ec: ExecutionContext         = system.executionContext

  override def afterAll(): Unit = { system.terminate(); super.afterAll() }

  private val Deadline  = 2.seconds
  private val Margin    = 4.seconds
  private val CloseWait = 5.seconds
  /** Longer than the pool's retry back-off, so a connection a retry would still open is seen. */
  private val RetryWatch = 5.seconds
  private val Default    = 8L * 1024 * 1024
  private val OptIn      = 10L * 1024 * 1024

  private val admitAll: (String, InetAddress) => Boolean = (_, _) => false
  private val Owner = "11111111-1111-1111-1111-111111111111"

  // ---- the servers ----

  private def silent = new StallingServer((_, _) => ())

  private def trickledHeaders = new StallingServer((_, c) => c.trickle(StallingServer.head(length = 100000, extra = "X-Pad: " + "p" * 2000 + "\r\n"), 100.millis))

  /** Headers late, well inside the deadline, then a body of declared length that never finishes. */
  private def trickledBody = new StallingServer((_, c) => {
    Thread.sleep(1200)
    c.send(StallingServer.head(length = 100000))
    c.trickle("[" + " " * 100000, 100.millis)
  })

  /** The same with no `Content-Length`: a cut body must not read as a complete one. */
  private def trickledCloseDelimited = new StallingServer((_, c) => {
    Thread.sleep(1200)
    c.send("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n\r\n[1,2]")
    c.trickle(" " * 100000, 100.millis)
  })

  private val stalls: Seq[(String, () => StallingServer)] = Seq(
    "never sends a byte"                  -> (() => silent),
    "trickles the headers"                -> (() => trickledHeaders),
    "trickles a body of declared length"  -> (() => trickledBody),
    "trickles a body with no length"      -> (() => trickledCloseDelimited)
  )

  // ---- the callers ----

  private def url(s: StallingServer, scheme: String = "http") = s"$scheme://127.0.0.1:${s.port}/x"

  private final class Fixture(server: StallingServer) {
    val pools = new DefaultReadPools()
    val gate  = new LargeReadGate(1, 1.second)

    private val repo: ConnectorRepository = new ConnectorRepository(null, null) {
      override def findByIdInternal(id: ConnectorId): Future[Option[Connector]] =
        Future.successful(Some(Connector(id, UserId(Owner), "stub", DataSourceKind.RestApi, s"http://127.0.0.1:${server.port}", "{}",
          Some(ConnectorCredentialId("cred")), Instant.EPOCH, Instant.EPOCH)))
    }

    val driver = new RestApiConnectorDriver(connectorRepoOpt = Some(repo), isBlocked = admitAll, largeReadGate = gate, defaultReadPools = pools,
      pagingTotalTimeout = Deadline, connectionTestDeadline = Deadline, requestTimeout = Deadline)

    def fetchUrl(target: String): Future[Either[String, Array[Byte]]] =
      ContentSourceSupport.fetchUrl(target, ContentSourceSupport.defaultResolveHost, admitAll, Deadline)

    def single(method: String, scheme: String = "http"): Future[Either[String, Any]] =
      driver.fetchEphemeral(EphemeralRestConfig(url = url(server, scheme), method = method, headers = Map.empty), Some(UserId(Owner)))

    def read(pagination: Option[RestPagination] = None, maxBytes: Option[Long] = None): Future[Either[String, FetchOutcome]] =
      driver.fetch(RestApiConfig(connectorId = "c", endpoint = "/x", pagination = pagination, maxResponseBytes = maxBytes), 100, ConnectorResolveContext.Internal)

    def connectionTest(): Future[Either[String, Unit]] =
      driver.testConnectionEphemeral(EphemeralRestConfig(url = url(server), method = "GET", headers = Map.empty))

    /** Nothing is held: the slot, both byte pools and (by taking it) the large-read permit. */
    def assertCapacityFree(): Unit = {
      pools.slots.held(Owner) shouldBe 0
      pools.body.inUse shouldBe 0L
      pools.parse.inUse shouldBe 0L
      Await.result(gate.withPermit(OptIn, Default)(Future.successful(Right("taken"))), 5.seconds) shouldBe Right("taken")
      ()
    }
  }

  private def serving(server: StallingServer)(body: (StallingServer, Fixture) => Unit): Unit =
    try body(server, new Fixture(server)) finally server.close()

  /** The call's answer, which must arrive at the deadline: not before it and not later than the margin after it. */
  private def atDeadline[A](call: => Future[A]): A = {
    val started = System.nanoTime()
    val result  = Await.result(call, Deadline + Margin)
    (System.nanoTime() - started).nanos should be > (Deadline - 200.millis)
    result
  }

  private val PagingError = "Pagination exceeded its 2 s total time budget after 0 completed pages"
  private val TestError   = "The server did not respond within 2 seconds."

  /** The longest any one case may take, its own waits included; the deadline bounds themselves are in [[atDeadline]]. */
  private val CaseLimit = 30.seconds

  stalls.foreach { case (name, server) =>
    val group = new TogetherCases(CaseLimit)
    s"a server that $name" should {
      "fail a single REST GET at the deadline, close the connection and free the slot and reservation".startedWith(group)(serving(server()) { (s, f) =>
        atDeadline(f.single("GET")) shouldBe Left("Request failed")
        f.assertCapacityFree()
        s.clientClosedWithin(CloseWait) shouldBe true
      })

      "fail a single REST POST at the deadline and close the connection".startedWith(group)(serving(server()) { (s, f) =>
        atDeadline(f.single("POST")) shouldBe Left("Request failed")
        f.assertCapacityFree()
        s.clientClosedWithin(CloseWait) shouldBe true
      })

      "fail an opt-in REST read at the deadline, close the connection and free the permit".startedWith(group)(serving(server()) { (s, f) =>
        atDeadline(f.read(maxBytes = Some(OptIn))) shouldBe Left("Request failed")
        f.assertCapacityFree()
        s.clientClosedWithin(CloseWait) shouldBe true
      })

      "fail a paged read at its budget and close the connection".startedWith(group)(serving(server()) { (s, f) =>
        atDeadline(f.read(pagination = Some(RestPagination.Page(pageParam = Some("page"))))) shouldBe Left(PagingError)
        s.clientClosedWithin(CloseWait) shouldBe true
        eventuallyFree(f)
      })

      "fail a connection test at its deadline and close the connection".startedWith(group)(serving(server()) { (s, f) =>
        atDeadline(f.connectionTest()) shouldBe Left(TestError)
        s.clientClosedWithin(CloseWait) shouldBe true
      })

      "fail a URL fetch at the deadline and close the connection".startedWith(group)(serving(server()) { (s, f) =>
        atDeadline(f.fetchUrl(url(s))) shouldBe Left("Request failed")
        s.clientClosedWithin(CloseWait) shouldBe true
      })
    }
  }

  private def eventuallyFree(f: Fixture): Unit = {
    val end = CloseWait.fromNow
    while ((f.pools.body.inUse > 0 || f.pools.slots.held(Owner) > 0) && end.hasTimeLeft()) Thread.sleep(10)
    f.assertCapacityFree()
  }

  /** The retry and TLS cases, which follow the four stall kinds, as one group. */
  private val rest = new TogetherCases(CaseLimit)

  "a GET past its deadline" should {
    Seq("never sends a byte" -> (() => silent), "trickles the headers" -> (() => trickledHeaders)).foreach { case (name, server) =>
      s"open no further connection, the pool's retries included, when the server $name".startedWith(rest)(serving(server()) { (s, f) =>
        atDeadline(f.single("GET")) shouldBe Left("Request failed")
        s.clientClosedWithin(CloseWait) shouldBe true
        Thread.sleep(RetryWatch.toMillis)
        s.accepted shouldBe 1
      })
    }
  }

  "a server that accepts TCP and never answers the TLS handshake" should {
    "fail a single REST GET at the deadline and close the connection".startedWith(rest)(serving(silent) { (s, f) =>
      atDeadline(f.single("GET", "https")) shouldBe Left("Request failed")
      f.assertCapacityFree()
      s.clientClosedWithin(CloseWait) shouldBe true
    })

    "fail a URL fetch at the deadline and close the connection".startedWith(rest)(serving(silent) { (s, f) =>
      atDeadline(f.fetchUrl(url(s, "https"))) shouldBe Left("Request failed")
      s.clientClosedWithin(CloseWait) shouldBe true
    })
  }
}
