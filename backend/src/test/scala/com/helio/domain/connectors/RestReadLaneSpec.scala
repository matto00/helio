package com.helio.domain.connectors

import com.helio.domain.model.{EphemeralRestConfig, UserId}
import com.helio.services.sources.{ContentSourceSupport, PinnedPoolSettingsCache}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.{InetAddress, ServerSocket}
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.{Success, Try}

/** One request owns one connection at a time: it can be aborted alone, a connection is reused only after a body read to its end, and there is no
 *  queue between requests to one address. */
class RestReadLaneSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val system: ActorSystem[Nothing] = ActorSystem[Nothing](Behaviors.empty[Nothing], "rest-read-lane-spec")
  private implicit val ec: ExecutionContext         = system.executionContext

  override def afterAll(): Unit = { system.terminate(); super.afterAll() }

  private val admitAll: (String, InetAddress) => Boolean = (_, _) => false
  private val loopback: String => Try[Array[InetAddress]] = _ => Success(Array(InetAddress.getByName("127.0.0.1")))

  private def ok(body: String) = s"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n$body"

  private def using[A](server: StallingServer)(body: StallingServer => A): A =
    try body(server) finally server.close()

  private def await[A](f: Future[A], d: FiniteDuration = 20.seconds): A = Await.result(f, d)

  private def fetchUrl(url: String, timeout: FiniteDuration = 10.seconds): Future[Either[String, String]] =
    ContentSourceSupport.fetchUrl(url, loopback, admitAll, timeout).map(_.map(new String(_, "UTF-8")))

  private def driver(timeout: FiniteDuration, resolve: String => Try[Array[InetAddress]] = loopback) =
    new RestApiConnectorDriver(resolveHost = resolve, isBlocked = admitAll, requestTimeout = timeout, defaultReadPools = new DefaultReadPools())

  private def ephemeral(d: RestApiConnectorDriver, url: String, method: String = "GET") =
    d.fetchEphemeral(EphemeralRestConfig(url = url, method = method, headers = Map.empty), Some(UserId("u")))

  "the lane registry" should {
    "give a lane to one request at a time, hand a returned one out again and never a dropped one" in {
      val registry = PinnedPoolSettingsCache(system.classicSystem)
      val address  = InetAddress.getByName("127.0.0.9")
      val first    = registry.checkOut(address)
      val second   = registry.checkOut(address)
      second should not be theSameInstanceAs(first)
      registry.giveBack(first)
      registry.checkOut(address) should be theSameInstanceAs first
      first.drop(new RuntimeException("over"))
      registry.giveBack(first)
      registry.checkOut(address) should not be theSameInstanceAs(first)
      await(first.closed, 1.second)
    }
  }

  "sequential requests to one address" should {
    "reuse one connection" in using(new StallingServer((_, c) => c.send(ok("[]")))) { s =>
      (1 to 3).foreach(_ => await(fetchUrl(s"http://127.0.0.1:${s.port}/x")) shouldBe Right("[]"))
      s.accepted shouldBe 1
    }
  }

  "a read that passes its deadline" should {
    "leave another read to the same destination, still receiving its body, to complete" in {
      val server = new StallingServer((r, c) =>
        if (r.requestLine.contains("/slow")) {
          c.send("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 7\r\n\r\n[1,")
          Thread.sleep(2000)
          c.send("2,3]")
        })
      using(server) { s =>
        val d      = driver(3.seconds)
        val hung   = ephemeral(d, s"http://127.0.0.1:${s.port}/hang")
        Thread.sleep(2000)
        val other  = ephemeral(d, s"http://127.0.0.1:${s.port}/slow")
        await(hung) shouldBe Left("Request failed")
        other.isCompleted shouldBe false
        await(other).map(_.compactPrint) shouldBe Right("[1,2,3]")
      }
    }
  }

  "sixty parallel requests to one address" should {
    "all succeed, none waiting for another's connection" in using(new StallingServer((_, c) => { Thread.sleep(500); c.send(ok("[]")) })) { s =>
      val all = Future.sequence((1 to 60).map(_ => fetchUrl(s"http://127.0.0.1:${s.port}/x")))
      await(all).distinct shouldBe Seq(Right("[]"))
    }
  }

  "a connect that is never answered" should {
    "be answered at the deadline with the capacity free" in {
      val pools = new DefaultReadPools()
      val d = new RestApiConnectorDriver(resolveHost = _ => Success(Array(InetAddress.getByName("192.0.2.1"))), isBlocked = admitAll,
        requestTimeout = 1.second, defaultReadPools = pools)
      await(ephemeral(d, "http://blackhole.test:81/x"), 6.seconds) shouldBe Left("Request failed")
      pools.body.inUse shouldBe 0L
      pools.slots.held("u") shouldBe 0
    }
  }

  "a POST right after an answer whose body was not read" should {
    "not be sent on the closing connection: a cancelled 429, error body and over-limit body" in {
      val partial = "x" * 5000
      val server = new StallingServer((r, c) =>
        if (r.requestLine.contains("/limited")) c.send(StallingServer.head("429 Too Many Requests", 100000L) + partial)
        else if (r.requestLine.contains("/error")) c.send(StallingServer.head("500 Internal Server Error", 100000L) + partial)
        else if (r.requestLine.contains("/big")) c.send(StallingServer.head(length = 100000L) + partial)
        else c.send(ok("[]")))
      using(server) { s =>
        val issuer = new RestRequestIssuer(loopback, admitAll)
        def post(path: String, limit: Long = 8L * 1024 * 1024): PageOutcome =
          await(issuer.issueOutcome(limit)(HttpRequest(HttpMethods.POST, uri = s"http://127.0.0.1:${s.port}$path"), _ => Right(()), () => Some(10.seconds), _ == 429))
        val after = for {
          _    <- 1 to 40
          path <- Seq("/limited", "/error", "/big")
        } yield {
          post(path, if (path == "/big") 1000L else 8L * 1024 * 1024)
          post("/ok")
        }
        val failed = after.collect { case PageOutcome.Completed(Left(err)) => err }
        failed shouldBe empty
      }
    }
  }

  "a lane reused for a second host whose port refuses" should {
    "answer promptly and close the connection it kept to the first" in using(new StallingServer((_, c) => c.send(ok("[]")))) { s =>
      val refused = { val socket = new ServerSocket(0); val p = socket.getLocalPort; socket.close(); p }
      val pools   = new DefaultReadPools()
      val d = new RestApiConnectorDriver(resolveHost = loopback, isBlocked = admitAll, defaultReadPools = pools)
      await(ephemeral(d, s"http://first.test:${s.port}/x", "POST")).isRight shouldBe true
      val started = System.nanoTime()
      await(ephemeral(d, s"http://second.test:$refused/x", "POST")) shouldBe Left("Request failed")
      // An idle connection left open would hold the answer until its 4 s keep-alive ran out.
      (System.nanoTime() - started).nanos should be < 3.seconds
      pools.body.inUse shouldBe 0L
      pools.slots.held("u") shouldBe 0
      s.clientClosedWithin(2.seconds) shouldBe true
    }
  }

  "a lane's dropped connections" should {
    "stay dropped: no connection is opened for it again" in {
      val opened = new AtomicInteger(0)
      using(new StallingServer((_, _) => { opened.incrementAndGet(); () })) { s =>
        await(fetchUrl(s"http://127.0.0.1:${s.port}/x", 1.second)) shouldBe Left("Request failed")
        Thread.sleep(5000) // longer than the pool's retry back-off
        s.accepted shouldBe 1
        opened.get shouldBe 1
      }
    }
  }
}
