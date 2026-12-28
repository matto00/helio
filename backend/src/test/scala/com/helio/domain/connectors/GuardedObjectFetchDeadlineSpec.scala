package com.helio.domain.connectors

import com.helio.domain.connectors.GuardedObjectFetch.Failure
import com.helio.domain.model.{ConnectorCredentialId, S3SourceConfig, UserId}
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.{TogetherCases, TogetherCasesSupport}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.{ConnectionContext, Http}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.InetAddress
import java.nio.file.Files
import java.security.KeyStore
import java.time.Instant
import javax.net.ssl.{SSLContext, TrustManagerFactory}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Success

/** HEL-568 P6 (design D3a, C9): one deadline covers connect, TLS, response headers and body of every guarded request; when it passes the caller
 *  gets the typed failure, the large-read permit is free, and the SERVER sees the connection close. Real loopback sockets ([[StallingServer]]);
 *  every assertion waits on an event with a bound. */
class GuardedObjectFetchDeadlineSpec extends AnyWordSpec with Matchers with TempDirectorySupport with TogetherCasesSupport {

  private implicit val system: ActorSystem[Nothing] = ActorSystem[Nothing](Behaviors.empty[Nothing], "deadline-spec")
  private implicit val ec: ExecutionContext         = system.executionContext

  override def afterAll(): Unit = { system.terminate(); super.afterAll() }

  private val Deadline  = 3.seconds
  private val Margin    = 1500.millis
  private val CloseWait = 3.seconds
  private val Bytes     = 1000000L

  private val loopback = (_: String) => Success(Array(InetAddress.getByName("127.0.0.1")))
  private val fetcher  = new GuardedObjectFetch(loopback, (_, _) => false)

  private def url(s: StallingServer, path: String = "/x") = s"http://127.0.0.1:${s.port}$path"

  /** Fails the test (a timeout) when the call has not ended by the deadline plus the margin. */
  private def within[A](f: Future[A]): A = Await.result(f, Deadline + Margin)

  private def serving[A](server: StallingServer)(body: StallingServer => A): A =
    try body(server) finally server.close()

  private def silent = new StallingServer((_, _) => ())

  /** Headers just before the deadline, then a body that never finishes. */
  private def trickledBody = new StallingServer((_, c) => {
    Thread.sleep(2400)
    c.send(StallingServer.head(length = 100000))
    c.trickle("x" * 100000, 100.millis)
  })

  private def trickledHeaders = new StallingServer((_, c) => c.trickle(StallingServer.head(length = 100000, extra = "X-Pad: " + "p" * 2000 + "\r\n"), 100.millis))

  private def s3Client(s: StallingServer): S3ObjectStoreClient = {
    val deadline = Deadline.fromNow
    new S3ObjectStoreClient(Some(url(s, "")), "us-east-1", fetcher,
      () => Future.successful(S3AccessKey.validated("AKIAOK", "secret")), () => deadline.timeLeft, () => Instant.now())
  }

  private def stat(s: StallingServer) = s3Client(s).open(ObjectLocation("my-bucket", "k.csv")).flatMap(_.toOption.get.stat())

  /** The longest any one case may take, its own waits included; the deadline bounds themselves are in [[within]]. */
  private val CaseLimit = 30.seconds

  // The ten cases that wait for the deadline, in two groups of five so that each group's waits overlap.
  private val getCases   = new TogetherCases(CaseLimit, atOnce = 5)
  private val otherCases = new TogetherCases(CaseLimit, atOnce = 5)

  "a GET past its deadline" should {
    "end at the deadline and close the connection when the server never sends a byte".startedWith(getCases)(serving(silent) { s =>
      within(fetcher.get(url(s), Nil, Bytes, Deadline)) shouldBe Left(Failure.Unreachable)
      s.clientClosedWithin(CloseWait) shouldBe true
      s.requests should have size 1
    })

    "end at the ONE deadline, not headers plus timeout, when the body trickles".startedWith(getCases)(serving(trickledBody) { s =>
      within(fetcher.get(url(s), Nil, Bytes, Deadline)) shouldBe Left(Failure.Unreachable)
      s.clientClosedWithin(CloseWait) shouldBe true
    })

    "fail, never return what it has, when the deadline passes part-way through a body of declared length".startedWith(getCases)(serving(new StallingServer((_, c) => {
      c.send(StallingServer.head(length = 100000) + "x" * 50000)
    })) { s =>
      within(fetcher.get(url(s), Nil, Bytes, Deadline)) shouldBe Left(Failure.Unreachable)
      s.clientClosedWithin(CloseWait) shouldBe true
    })

    "fail, never return what it has, when the deadline passes part-way through a close-delimited body".startedWith(getCases)(serving(new StallingServer((_, c) => {
      c.send("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n\r\n" + "x" * 50000)
    })) { s =>
      within(fetcher.get(url(s), Nil, Bytes, Deadline)) shouldBe Left(Failure.Unreachable)
      s.clientClosedWithin(CloseWait) shouldBe true
    })

    "cover the TLS handshake, having sent the URL's host name as the server name".startedWith(getCases)(serving(silent) { s =>
      within(fetcher.get(s"https://s3.example.test:${s.port}/x", Nil, Bytes, Deadline)) shouldBe Left(Failure.Unreachable)
      s.clientClosedWithin(CloseWait) shouldBe true
      s.receivedText should include("s3.example.test")
    })
  }

  "a HEAD past its deadline" should {
    "end at the deadline and close the connection when the server never sends a byte".startedWith(otherCases)(serving(silent) { s =>
      within(stat(s)) shouldBe Left(S3ObjectStoreClient.UnreachableMessage)
      s.clientClosedWithin(CloseWait) shouldBe true
      s.requests should have size 1
    })

    "end at the deadline and close the connection when the headers trickle".startedWith(otherCases)(serving(trickledHeaders) { s =>
      within(stat(s)) shouldBe Left(S3ObjectStoreClient.UnreachableMessage)
      s.clientClosedWithin(CloseWait) shouldBe true
    })
  }

  "the large-read permit" should {
    def readThenRetake(server: StallingServer): Unit = serving(server) { s =>
      val gate = new LargeReadGate(1, 1.second)
      val read = ObjectStorageRead.read(s3Client(s), ObjectLocation("my-bucket", "k.csv"), Some("csv"), Caps.Default, gate, 1000L, () => false, "late")
      within(read) shouldBe Left(S3ObjectStoreClient.UnreachableMessage)
      Await.result(gate.withPermit(Bytes, 1000L)(Future.successful(Right("taken"))), 5.seconds) shouldBe Right("taken")
      s.clientClosedWithin(CloseWait, _.method == "GET") shouldBe true
      ()
    }

    "be free again after a GET that is never answered".startedWith(otherCases)(readThenRetake(new StallingServer((r, c) =>
      if (r.method == "HEAD") c.send(StallingServer.head(length = 4)))))

    "be free again after a GET whose body trickles".startedWith(otherCases)(readThenRetake(new StallingServer((r, c) =>
      if (r.method == "HEAD") c.send(StallingServer.head(length = 4))
      else { c.send(StallingServer.head(length = 100000)); c.trickle("x" * 100000, 100.millis) })))
  }

  "a read that ran out of time" should {
    "report the driver's timeout message from an s3 read of a silent server, with the permit free".startedWith(otherCases)(serving(silent) { s =>
      val gate = new LargeReadGate(1, 1.second)
      val driver = new S3ConnectorDriver(null, _ => Future.successful(Some(true)), loopback, (_, _) => false, Deadline, largeReadGate = gate) {
        override protected def endpointBase: Option[String] = Some(url(s, ""))
        override protected def loadKey(c: S3SourceConfig, o: UserId): Future[Either[String, S3AccessKey]] =
          Future.successful(S3AccessKey.validated("AKIAOK", "secret"))
      }
      val config = S3SourceConfig("my-bucket", "k.csv", "us-east-1", None, None, None, ConnectorCredentialId("c"))
      val read   = driver.fetchInUnit(config, 10, UserId("00000000-0000-0000-0000-000000000009"), null)
      within(read) shouldBe Left("Amazon S3 read did not finish within 3 s")
      s.clientClosedWithin(CloseWait) shouldBe true
    })

    "turn a failure that arrives after the deadline into the timeout message, and nothing else" in {
      ObjectStorageDriverCore.settle(Left("could not be reached"), overdue = true, "timed out") shouldBe Left("timed out")
      ObjectStorageDriverCore.settle(Left("could not be reached"), overdue = false, "timed out") shouldBe Left("could not be reached")
      ObjectStorageDriverCore.settle(Right(1), overdue = true, "timed out") shouldBe Right(1)
    }
  }

  "a connection the fetch is finished with" should {
    "be closed after a success" in serving(new StallingServer((_, c) => c.send(StallingServer.head(length = 5) + "hello"))) { s =>
      new String(within(fetcher.get(url(s), Nil, Bytes, Deadline)).toOption.get) shouldBe "hello"
      s.clientClosedWithin(CloseWait) shouldBe true
    }

    "be closed, not drained, after a non-2xx with an endless body" in serving(new StallingServer((_, c) => {
      c.send(StallingServer.head("403 Forbidden", 1000000000L))
      c.trickle("x" * 100000, 10.millis)
    })) { s =>
      within(fetcher.get(url(s), Nil, Bytes, Deadline)) shouldBe Left(Failure.Status(403))
      s.clientClosedWithin(CloseWait) shouldBe true
    }

    "be closed after a body over the cap" in serving(new StallingServer((_, c) => {
      c.send(StallingServer.head(length = 1000000L))
      c.trickle("x" * 100000, 10.millis)
    })) { s =>
      within(fetcher.get(url(s), Nil, 100L, Deadline)) shouldBe Left(Failure.TooLarge)
      s.clientClosedWithin(CloseWait) shouldBe true
    }
  }

  "the request on the wire" should {
    "carry an IPv6 literal Host with its brackets and port" in serving(new StallingServer((_, c) => c.send(StallingServer.head(length = 2) + "ok"), bind = "::1")) { s =>
      val v6 = new GuardedObjectFetch((_: String) => Success(Array(InetAddress.getByName("::1"))), (_, _) => false)
      within(v6.get(s"http://[::1]:${s.port}/x", Nil, Bytes, Deadline)).isRight shouldBe true
      s.requests.head.headers("host") shouldBe s"[::1]:${s.port}"
    }

    "verify the server certificate against the URL's host name, through the default client TLS context" in {
      val dir   = newTempDir("deadline-tls")
      val certs = SqlTlsTestCerts.mint(dir, "s3", "s3.example.test", "dns:s3.example.test")
      val trust = KeyStore.getInstance("PKCS12")
      val in    = Files.newInputStream(certs.trustStore)
      try trust.load(in, certs.password.toCharArray) finally in.close()
      val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm)
      factory.init(trust)
      val clientContext = SSLContext.getInstance("TLS")
      clientContext.init(null, factory.getTrustManagers, null)

      val tlsSystem = ActorSystem[Nothing](Behaviors.empty[Nothing], "deadline-spec-tls")
      try {
        Http(tlsSystem.classicSystem).setDefaultClientHttpsContext(ConnectionContext.httpsClient(clientContext))
        val tls = new GuardedObjectFetch(loopback, (_, _) => false)(tlsSystem)
        serving(new StallingServer((_, c) => c.send(StallingServer.head(length = 2) + "ok"), tls = Some(certs.serverContext))) { s =>
          within(tls.get(s"https://s3.example.test:${s.port}/x", Nil, Bytes, Deadline)).map(new String(_)) shouldBe Right("ok")
          within(tls.get(s"https://other.example.test:${s.port}/x", Nil, Bytes, Deadline)) shouldBe Left(Failure.Unreachable)
          s.requests should have size 1
        }
      } finally tlsSystem.terminate()
    }
  }
}
