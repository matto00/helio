package com.helio.api.routes.sources

import com.helio.domain.connectors.{DefaultReadPools, PrincipalSlots, WeightedReadPool}
import com.helio.services.sources.WebhookIngestSettings
import com.helio.services.sources.signing.UnverifiedBodyPool
import com.helio.testsupport.{RootLogCapture, WebhookSigningFixture}
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.stream.scaladsl.Source
import org.apache.pekko.util.ByteString
import org.scalatest.exceptions.TestFailedException
import slick.jdbc.PostgresProfile.api._

import java.io.{BufferedReader, ByteArrayOutputStream, InputStreamReader, OutputStream}
import java.net.{InetAddress, Socket}
import java.nio.charset.StandardCharsets.US_ASCII
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2271 task 4.3: what a sender who has proved nothing can take: its own bounded memory, and nothing else. */
class WebhookSignedExposureSpec extends WebhookSigningFixture {

  private val Mib    = 1024L * 1024L
  private val pool   = new UnverifiedBodyPool(new WeightedReadPool(8 * Mib), new PrincipalSlots(4), maxWait = 200.millis, readDeadline = 2.seconds)
  private val body   = new WeightedReadPool(8 * Mib)
  private val parse  = new WeightedReadPool(64 * Mib)

  override protected def webhookIngestSettings: Option[WebhookIngestSettings] = Some(WebhookIngestSettings(
    deliveriesPerMinute = 2, readPools = new DefaultReadPools(body, parse, new PrincipalSlots()), unverified = pool, masterKeys = masterKeys))

  private var binding: Http.ServerBinding = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http()(system).newServerAt("127.0.0.1", 0).bind(routes), 10.seconds)
  }

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  private val Good = """[{"a":1}]"""

  private def wrongly = githubHeaders("not the secret", Good)

  private def stalled(id: String): HttpRequest = {
    val entity = HttpEntity(ContentTypes.`application/json`, Source.single(ByteString("[")).concat(Source.maybe[ByteString]))
    wrongly.foldLeft(HttpRequest(HttpMethods.POST, ingestUri(id), entity = entity))(_ addHeader _)
  }

  private def from(request: HttpRequest, address: String): HttpRequest =
    request.addAttribute(AttributeKeys.remoteAddress, RemoteAddress(InetAddress.getByName(address)))

  private def nothingHeld(): Unit = eventually {
    pool.bytes.inUse shouldBe 0L
    pool.slots.principalsTracked shouldBe 0
  }

  private def eventually(check: => Unit): Unit = {
    val deadline = 5.seconds.fromNow
    var done     = false
    while (!done) try { check; done = true }
    catch { case e: TestFailedException =>if (deadline.isOverdue()) throw e else Thread.sleep(50) }
  }

  private def fill(pools: WeightedReadPool*)(test: => Unit): Unit = {
    pools.foreach(p => Await.result(p.acquire(p.capacity, 1.second).future, 2.seconds) shouldBe true)
    try test finally pools.foreach(p => p.release(p.capacity))
  }

  "a full unverified pool" should {
    "answer signed deliveries 503 while a token delivery and a preview still succeed" in {
      val (signedId, secret) = newSigned("github")
      val (tokenId, token)   = newHook()
      fill(pool.bytes) {
        val reply = postSigned("github", signedId, secret, Good)
        reply.status shouldBe 503
        reply.headers.map(_._1.toLowerCase) should contain("retry-after")
        post(tokenId, token, Good).status shouldBe 200
        previewRows(tokenId) should have size 1
      }
    }
  }

  "an unverified request" should {
    "take nothing from the shared read pools" in {
      val (id, secret) = newSigned("github")
      fill(body, parse) {
        send(signed(id, wrongly, Good)).status shouldBe 401
        // The control: a verified one does need them.
        postSigned("github", id, secret, Good).status shouldBe 503
      }
      nothingHeld()
    }

    "write nothing and spend none of the source's limit" in {
      val (id, secret)   = newSigned("github")
      val (replies, lines) = RootLogCapture.during((1 to 5).map(_ => send(signed(id, wrongly, Good))))
      replies.map(_.status).distinct shouldBe Vector(401)
      val statements = lines.filter(_.contains("PreparedStatement@"))
      statements.filter(_.contains("webhook_signing_secrets")) should not be empty
      statements.filter(s => s.contains("UPDATE") || s.contains("INSERT") || s.contains("DELETE")) shouldBe empty
      statusOf(id).fields.keySet should contain noneOf ("lastResult", "lastLimitedAt", "lastUsedAt")
      postSigned("github", id, secret, Good).status shouldBe 200
      postSigned("github", id, secret, Good).status shouldBe 200
      postSigned("github", id, secret, Good).status shouldBe 429
    }
  }

  "what a signed delivery held" should {
    "be free again after every outcome" in {
      def after(expected: Int)(reply: => Int): Unit = { reply shouldBe expected; nothingHeld() }
      val (id, secret) = newSigned("github")
      after(200)(postSigned("github", id, secret, Good).status)
      after(401)(send(signed(id, wrongly, Good)).status)
      after(400)(postSigned("github", id, secret, "[").status)
      after(429)(postSigned("github", id, secret, Good).status)
      val (other, otherSecret) = newSigned("github", Some("items"))
      after(422)(postSigned("github", other, otherSecret, Good).status)
      after(200)(send(signed(other, githubHeaders(otherSecret, Good, "ping"), Good)).status)
      val tooLarge = HttpEntity(ContentTypes.`application/json`, Source.repeat(ByteString("x" * 65536)).take(40))
      after(413)(send(wrongly.foldLeft(HttpRequest(HttpMethods.POST, ingestUri(id), entity = tooLarge))(_ addHeader _)).status)
      after(408)(send(stalled(id)).status)
      val (off, offSecret) = newSigned("github")
      privileged(sqlu"UPDATE data_sources SET owner_id = $userC::uuid WHERE id = $off")
      after(401)(postSigned("github", off, offSecret, Good).status)
    }
  }

  "the bodies read at once for one network" should {
    "be four, counting an IPv6 /48 as one network" in {
      val (id, _) = newSigned("github")
      val pending = (1 to 4).map(n => sendF(from(stalled(id), s"2001:db8:1:$n::1")))
      eventually(pool.bytes.inUse shouldBe 4L * UnverifiedBodyPool.InitialBytes)
      send(from(signed(id, wrongly, Good), "2001:db8:1:9::1")).status shouldBe 503
      send(from(signed(id, wrongly, Good), "2001:db8:2:1::1")).status shouldBe 401
      pending.foreach(Await.result(_, 20.seconds).status shouldBe 408)
      nothingHeld()
    }
  }

  private def onSocket(sourceId: String, headers: Seq[HttpHeader], framing: String)(write: OutputStream => Unit)(during: => Unit): String = {
    val socket = new Socket("127.0.0.1", binding.localAddress.getPort)
    try {
      socket.setSoTimeout(20000)
      val out  = socket.getOutputStream
      val head = Seq(s"POST ${ingestUri(sourceId)} HTTP/1.1", "Host: localhost", "Content-Type: application/json", framing,
        "Connection: close") ++ headers.map(h => s"${h.name}: ${h.value}")
      out.write(head.mkString("", "\r\n", "\r\n\r\n").getBytes(US_ASCII))
      write(out)
      out.flush()
      during
      String.valueOf(new BufferedReader(new InputStreamReader(socket.getInputStream, US_ASCII)).readLine())
    } finally socket.close()
  }

  "on a real server, a sender stalled after a few bytes" should {
    "hold only the least reservation, then get 408, whether its length is declared or chunked" in {
      val (id, _) = newSigned("github")
      for ((framing, sent) <- Vector(s"Content-Length: ${2 * Mib}" -> "[1,2,3,", "Transfer-Encoding: chunked" -> "7\r\n[1,2,3,\r\n")) withClue(framing) {
        val status = onSocket(id, wrongly, framing)(_.write(sent.getBytes(US_ASCII))) {
          eventually(pool.bytes.inUse shouldBe UnverifiedBodyPool.InitialBytes.toLong)
        }
        status should include("408")
        nothingHeld()
      }
    }
  }

  "on a real server, a body in one-byte chunks" should {
    "be verified and stored, and leave nothing held" in {
      val (id, secret) = newSigned("github")
      val json         = "[" + Vector.fill(1000)("""{"v":"abcdefgh"}""").mkString(",") + "]" + " " * 60000
      val status       = onSocket(id, githubHeaders(secret, json), "Transfer-Encoding: chunked") { out =>
        val framed = new ByteArrayOutputStream(json.length * 6)
        json.getBytes(US_ASCII).foreach(b => framed.write(Array[Byte]('1', '\r', '\n', b, '\r', '\n')))
        framed.write("0\r\n\r\n".getBytes(US_ASCII))
        out.write(framed.toByteArray)
      }(())
      status should include("200")
      previewRows(id) should have size 10
      nothingHeld()
    }
  }
}
