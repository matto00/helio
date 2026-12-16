package com.helio.api.http

import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.helio.services.ratelimit.{ClientIpLimits, ClientIpSource, IpLimitPolicy}
import com.helio.testsupport.{CapturingLog, MutableClock}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory

import java.io.ByteArrayOutputStream
import java.net.Socket
import java.nio.charset.StandardCharsets
import scala.concurrent.Await
import scala.concurrent.duration._
import scala.jdk.CollectionConverters._

/** HEL-837 (D2 T1-T4, D8): the real server, bound with the settings `application.conf` gives it, over raw TCP bytes.
 *  A route-testkit request never goes through Pekko's header parser, so a malformed `X-Forwarded-For` (T3) and the
 *  server's `remote-address-attribute` and illegal-header logging settings can only be proven on a socket. */
class ClientIpRealSocketSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val system: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "client-ip-real-socket-spec")

  private val Policy = IpLimitPolicy("test", limit = 2, windowSeconds = 900, "Too many test attempts from your network.")

  private val monitorLog = new CapturingLog
  private val forwarded  = new ClientIpRateLimiter(new ClientIpLimits(ClientIpSource.Forwarded(1), new MutableClock, monitorLog))
  private val peerMode   = new ClientIpRateLimiter(new ClientIpLimits(ClientIpSource.Peer, new MutableClock, monitorLog))

  private val route: Route =
    concat(
      path("fwd") { forwarded.observe { forwarded.limit(Policy) { complete("ok") } } },
      path("peer-limited") { peerMode.limit(Policy) { complete("ok") } },
      path("peer-seen") {
        extractRequest { r =>
          val seen: String = ClientIpRateLimiter.peerOf(r).fold("none")(_.getHostAddress)
          complete(seen)
        }
      }
    )

  private val logs = new ListAppender[ILoggingEvent]
  private val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]

  private var port: Int = _

  override def beforeAll(): Unit = {
    logs.start()
    root.addAppender(logs)
    // Default server settings: everything the production server gets comes from application.conf.
    port = Await.result(Http().newServerAt("127.0.0.1", 0).bind(route), 15.seconds).localAddress.getPort
  }

  override def afterAll(): Unit = {
    root.detachAppender(logs)
    logs.stop()
    system.terminate()
    Await.result(system.whenTerminated, 15.seconds)
    ()
  }

  /** Sends one request with exactly these header lines and returns (status, body). */
  private def send(path: String, headers: Seq[String]): (Int, String) = {
    val socket = new Socket("127.0.0.1", port)
    try {
      socket.setSoTimeout(10000)
      val request = (Seq(s"GET $path HTTP/1.1", "Host: localhost") ++ headers ++ Seq("Connection: close", "", "")).mkString("\r\n")
      socket.getOutputStream.write(request.getBytes(StandardCharsets.ISO_8859_1))
      socket.getOutputStream.flush()
      val out    = new ByteArrayOutputStream()
      val buffer = new Array[Byte](4096)
      Iterator.continually(socket.getInputStream.read(buffer)).takeWhile(_ >= 0).foreach(n => out.write(buffer, 0, n))
      val text   = new String(out.toByteArray, StandardCharsets.ISO_8859_1)
      (text.split(" ", 3)(1).toInt, text.split("\r\n\r\n", 2).lift(1).getOrElse(""))
    } finally socket.close()
  }

  private def statuses(path: String, requests: Seq[Seq[String]]): Seq[Int] = requests.map(h => send(path, h)._1)

  private val OkOkRefused = Seq(200, 200, 429)

  "the forwarded chain over a real connection" should {
    "T3 key on the trusted entry when the caller's entry is not an address" in {
      val reqs = Seq("garbage!!", "<b>x</b>;;", "\"quoted\" nonsense").map(g => Seq(s"X-Forwarded-For: $g, 203.0.113.91"))
      statuses("/fwd", reqs) shouldBe OkOkRefused
    }
    "T1 ignore the caller's leading entries and other address headers" in {
      val reqs = Seq("1.1.1.1", "2.2.2.2", "3.3.3.3").map(c => Seq(s"X-Forwarded-For: $c, 203.0.113.92", s"X-Real-Ip: $c"))
      statuses("/fwd", reqs) shouldBe OkOkRefused
    }
    "T2 take the trusted entry from the last of two header lines" in {
      val reqs = Seq("1.1.1.1", "2.2.2.2", "3.3.3.3").map(c => Seq(s"X-Forwarded-For: $c", "X-Forwarded-For: 203.0.113.93"))
      statuses("/fwd", reqs) shouldBe OkOkRefused
    }
    "T2 and T3 together: a malformed first line does not hide the trusted second line" in {
      val reqs = Seq("a!!", "b!!", "c!!").map(c => Seq(s"X-Forwarded-For: $c", "X-Forwarded-For: 203.0.113.94"))
      statuses("/fwd", reqs) shouldBe OkOkRefused
    }
    "T4 count one host with different ports as one client" in {
      val reqs = Seq("1111", "2222", "3333").map(p => Seq(s"X-Forwarded-For: 203.0.113.95:$p"))
      statuses("/fwd", reqs) shouldBe OkOkRefused
    }
    "T4 count one bracketed IPv6 host with different ports as one client" in {
      val reqs = Seq("1111", "2222", "3333").map(p => Seq(s"X-Forwarded-For: [2001:db8:9:9::7]:$p"))
      statuses("/fwd", reqs) shouldBe OkOkRefused
    }
    "keep two clients apart" in {
      statuses("/fwd", Seq(Seq("X-Forwarded-For: 203.0.113.96"), Seq("X-Forwarded-For: 203.0.113.97"))) shouldBe Seq(200, 200)
    }
    "never limit and report a fault when the trusted entry is missing" in {
      statuses("/fwd", Seq.fill(6)(Seq.empty[String])).distinct shouldBe Seq(200)
      monitorLog.at("ERROR") should not be empty
    }
  }

  "the server settings" should {
    "put the TCP peer on the request (remote-address-attribute is on)" in {
      send("/peer-seen", Nil) shouldBe ((200, "127.0.0.1"))
    }
    "not limit a loopback peer in peer mode" in {
      statuses("/peer-limited", Seq.fill(6)(Seq.empty[String])).distinct shouldBe Seq(200)
    }
    "not write a malformed X-Forwarded-For value, or any address, to a log line" in {
      send("/fwd", Seq("X-Forwarded-For: not an address!!, 203.0.113.98"))
      send("/fwd", Seq("X-Forwarded-For: 203.0.113.99"))
      Thread.sleep(300) // the server logs on its own thread
      val lines = logs.list.asScala.map(_.getFormattedMessage).toVector ++ monitorLog.lines.map(_.text)
      lines.filter(_.contains("203.0.113.9")) shouldBe empty
      lines.filter(_.contains("not an address")) shouldBe empty
    }
  }
}
