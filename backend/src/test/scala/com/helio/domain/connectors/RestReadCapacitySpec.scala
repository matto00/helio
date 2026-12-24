package com.helio.domain.connectors

import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.sources.{ContentSourceSupport, PinnedExchange}
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.FakeRetryTiming
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpRequest, HttpResponse}
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.util.concurrent.{CountDownLatch, TimeUnit}
import java.util.concurrent.atomic.{AtomicInteger, AtomicLong}
import scala.concurrent.duration._
import scala.concurrent.{Await, Future, Promise}
import scala.util.{Success, Try}

/** Capacity outlives the answer while a request may still be receiving bytes; the host lookup is inside the deadline; an unpaged run read has
 *  one time limit across its retries. */
class RestReadCapacitySpec extends AnyWordSpec with Matchers with HelioRouteTest with DefaultReadStub {

  private val OptIn = 10L * 1024 * 1024

  private val admitAll: (String, InetAddress) => Boolean = (_, _) => false
  private val loopback: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))

  /** The stub's connectors, pointed at another server. */
  private def repoAt(target: Int): ConnectorRepository = new ConnectorRepository(null, null) {
    override def findByIdInternal(id: ConnectorId): Future[Option[Connector]] =
      Future.successful(Some(connectorOf(id.value).copy(baseUrl = s"http://127.0.0.1:$target")))
  }

  private def retake(gate: LargeReadGate): Either[String, String] =
    Await.result(gate.withPermit(OptIn, Eight)(Future.successful(Right("taken"): Either[String, String]))(typedSystem.executionContext), 5.seconds)

  "a paged opt-in read answered while a page is still arriving" should {
    "keep the large-read permit until that request has ended" in {
      // The retry clock reads 0 once and 29 s behind afterwards, so the paging timer answers at 1 s while page two's request has 30 s left.
      val calls  = new AtomicInteger(0)
      val behind = () => if (calls.getAndIncrement() == 0) 0L else -29000L
      val gate   = new LargeReadGate(1, 500.millis)
      val d      = driverOf(new DefaultReadPools(), gate, deadline = 1.second, clock = Some(behind))
      reset("/pagedblock")
      val err = await(read(d, cfg("owner-p", "/pagedblock", plainPaging, Some(OptIn)))).left.toOption.get
      err should startWith("Pagination exceeded its 1 s total time budget")
      retake(gate) shouldBe Left(LargeReadGate.BusyMessage)
      block("/pagedblock").success(())
      eventually(retake(gate) == Right("taken")) shouldBe true
    }
  }

  "a request that does not end after its abort" should {
    "answer the caller anyway and keep the slot and body reservation until it ends" in {
      val body = Promise[ByteString]()
      // The entity is not tied to the request's connection, so aborting that leaves the body read pending.
      val stuck: PinnedExchange.Sender = (_, _) =>
        Future.successful(HttpResponse(entity = HttpEntity.Default(ContentTypes.`application/json`, 2L, Source.future(body.future))))
      val pools  = new DefaultReadPools()
      val reads  = ReadReservations(pools)
      reads.principal = "stuck"
      val issuer = new RestRequestIssuer(loopback, admitAll, requestTimeout = 500.millis, teardownBound = 500.millis, sender = Some(stuck))
      val result = issuer.issueOutcome(Eight, reads)(HttpRequest(uri = "http://stuck.test/x"), _ => Right(()), () => Some(30.seconds), _ => false)
      await(result, 5.seconds) shouldBe PageOutcome.Completed(Left("Request failed"))
      pools.slots.held("stuck") shouldBe 1
      pools.body.inUse should be > 0L
      reads.idle.isCompleted shouldBe false
      body.success(ByteString("[]"))
      eventually(pools.body.inUse == 0L && pools.slots.held("stuck") == 0 && reads.idle.isCompleted) shouldBe true
    }
  }

  "a host lookup that has not answered by the deadline" should {
    "answer the caller then, hold nothing and open no connection when it answers later" in {
      val release = new CountDownLatch(1)
      val server  = new StallingServer((_, _) => ())
      val slow: String => Try[Array[InetAddress]] = _ => { release.await(20, TimeUnit.SECONDS); Success(Array(InetAddress.getByName("127.0.0.1"))) }
      val pools = new DefaultReadPools()
      val gate  = new LargeReadGate(1, 500.millis)
      val d = new RestApiConnectorDriver(connectorRepoOpt = Some(repoAt(server.port)), resolveHost = slow, isBlocked = admitAll, largeReadGate = gate,
        defaultReadPools = pools, requestTimeout = 1.second, connectionTestDeadline = 1.second)
      val url    = s"http://slow.test:${server.port}/x"
      val config = EphemeralRestConfig(url = url, method = "GET", headers = Map.empty)
      try {
        await(d.fetchEphemeral(config, Some(UserId("s"))), 4.seconds) shouldBe Left("Request failed")
        await(read(d, cfg("owner-s", "/x", maxBytes = Some(OptIn))), 4.seconds) shouldBe Left("Request failed")
        await(d.testConnectionEphemeral(config), 4.seconds) shouldBe Left("The server did not respond within 1 second.")
        await(ContentSourceSupport.fetchUrl(url, slow, admitAll, 1.second), 4.seconds) shouldBe Left("Request failed")
        full(pools, "s", "owner-s")
        retake(gate) shouldBe Right("taken")
        release.countDown()
        Thread.sleep(1000)
        server.accepted shouldBe 0
      } finally { release.countDown(); server.close() }
    }
  }

  "an unpaged run read whose time limit passes while it waits for shared capacity" should {
    "report the read time limit, not a pagination budget, and hold nothing" in {
      val clock = new AtomicLong(0)
      val pools = new DefaultReadPools(parse = new WeightedReadPool(10000), acquireTimeout = 3.seconds)
      await(pools.parse.acquire(10000, 1.second).future) shouldBe true
      val d      = driverOf(pools, clock = Some(() => clock.get))
      val result = read(d, cfg("owner-t", "/ok"))
      eventually(pools.parse.waiting == 1) shouldBe true
      clock.set(200000L) // past the 60 s of one request plus the 60 s retry allowance
      await(result) shouldBe Left("Read time limit exceeded")
      pools.slots.held("owner-t") shouldBe 0
      pools.body.inUse shouldBe 0L
      pools.parse.release(10000)
      pools.parse.inUse shouldBe 0L
    }
  }

  "an unpaged run read whose attempts are answered slowly with 429" should {
    "stop at its read time limit instead of using a full request time per retry" in {
      val fake = new FakeRetryTiming
      val hits = new AtomicInteger(0)
      val server = new StallingServer((_, c) => {
        hits.incrementAndGet()
        fake.advance(50000)
        c.send("HTTP/1.1 429 Too Many Requests\r\nRetry-After: 1\r\nContent-Length: 0\r\n\r\n")
      })
      try {
        val d = new RestApiConnectorDriver(connectorRepoOpt = Some(repoAt(server.port)), isBlocked = admitAll,
          defaultReadPools = new DefaultReadPools(), retryTiming = Some(fake.timing))
        val config = cfg("owner-r", "/x").copy(rateLimit = Some(RestRateLimit(maxRetries = Some(10))))
        val err    = await(read(d, config)).left.toOption.get
        // 60 s for one request plus the 60 s retry allowance: attempts start at 0, 51 and 102 s.
        err shouldBe "HTTP 429: the API asked to wait 1 s, more than the 0 s left in the read time limit"
        hits.get shouldBe 3
      } finally server.close()
    }
  }
}
