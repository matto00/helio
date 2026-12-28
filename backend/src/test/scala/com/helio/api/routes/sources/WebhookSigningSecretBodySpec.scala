package com.helio.api.routes.sources

import ch.qos.logback.classic.Level
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.testsupport.{RootLogCapture, WebhookSigningFixture}
import org.apache.pekko.http.scaladsl.Http

import java.io.OutputStream
import java.net.Socket
import java.nio.charset.StandardCharsets.{ISO_8859_1, US_ASCII}
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-2271: setting a signing secret answers a fixed 4xx for a body it cannot read (too long, stalled, cut off, badly framed), logs no
 *  error for it and quotes none of it. Only a real bound server parses a request body the way these need. */
class WebhookSigningSecretBodySpec extends WebhookSigningFixture {

  private var binding: Http.ServerBinding = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http()(system).newServerAt("127.0.0.1", 0).bind(routes), 10.seconds)
  }

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  private val Marker  = "Qx7marker"
  private val Refusal = "The signing secret must be the one Stripe shows for this endpoint"

  /** A body of exactly `bytes` bytes that names the secret field and holds the marker, too long to be a secret. */
  private def long(bytes: Int): String = {
    val head = s"""{"secret":"${"whsec"}_$Marker"""
    head + "x" * (bytes - head.length - 2) + "\"}"
  }

  /** Sends the request by hand and answers the whole response; `write` sends the body, and `halfClose` ends the sending side early. */
  private def onSocket(sourceId: String, framing: String, halfClose: Boolean = false)(write: OutputStream => Unit): String = {
    val socket = new Socket("127.0.0.1", binding.localAddress.getPort)
    try {
      socket.setSoTimeout(20000)
      val out  = socket.getOutputStream
      val head = Seq(s"POST /api/data-sources/$sourceId/signing-secret HTTP/1.1", "Host: localhost", "Content-Type: application/json", framing,
        s"Cookie: ${SessionCookies.Name}=${tokenOf(userA)}", s"${AuthDirectives.CsrfHeaderName}: ${AuthDirectives.CsrfHeaderValue}",
        "Connection: close")
      out.write(head.mkString("", "\r\n", "\r\n\r\n").getBytes(US_ASCII))
      write(out)
      out.flush()
      if (halfClose) socket.shutdownOutput()
      new String(socket.getInputStream.readAllBytes(), ISO_8859_1)
    } finally socket.close()
  }

  private def declared(id: String, body: String): String =
    onSocket(id, s"Content-Length: ${body.length}")(_.write(body.getBytes(US_ASCII)))

  private def chunk(part: String): Array[Byte] = s"${part.length.toHexString}\r\n$part\r\n".getBytes(US_ASCII)

  private def chunked(id: String, body: String): String =
    onSocket(id, "Transfer-Encoding: chunked") { out =>
      body.grouped(1024).foreach(p => out.write(chunk(p)))
      out.write("0\r\n\r\n".getBytes(US_ASCII))
    }

  private def refused(name: String, status: Int, text: String, id: => String)(send: String => String): Unit =
    s"answer $status for $name, with no error logged and nothing of the body repeated or stored" in {
      val source            = id
      val (response, all)   = RootLogCapture.during(send(source))
      val (_, errors)       = RootLogCapture.during(send(source), Level.ERROR)
      response.linesIterator.next() should include(s" $status ")
      response should include(text)
      response.toLowerCase should include("cache-control: no-store")
      (response +: all).filter(_.contains(Marker)) shouldBe empty
      errors shouldBe empty
      signingLinks(source) shouldBe 0
      secretRows(source) shouldBe 0
    }

  private lazy val stripe = createSigned("stripe")
  private lazy val github = createSigned("github")

  private val Partial = s"""{"secret":"${"whsec"}_$Marker"""

  "a Stripe secret request" should {
    // The positive control: at the limit the body is read and judged by the service.
    behave like refused("4,096 declared bytes", 400, Refusal, stripe)(declared(_, long(4096)))
    behave like refused("4,097 declared bytes", 400, Refusal, stripe)(declared(_, long(4097)))
    behave like refused("a declared megabyte", 400, Refusal, stripe)(declared(_, long(1024 * 1024)))
    behave like refused("5,000 chunked bytes", 400, Refusal, stripe)(chunked(_, long(5000)))
    behave like refused("a declared body that stalls", 408, "not received in time", stripe)(
      onSocket(_, "Content-Length: 100")(_.write(Partial.getBytes(US_ASCII))))
    behave like refused("a chunked body that stalls", 408, "not received in time", stripe)(
      onSocket(_, "Transfer-Encoding: chunked")(_.write(chunk(Partial))))
    behave like refused("a declared body cut off", 400, Refusal, stripe)(
      onSocket(_, "Content-Length: 100", halfClose = true)(_.write(Partial.getBytes(US_ASCII))))
    behave like refused("a chunked body cut off", 400, Refusal, stripe)(
      onSocket(_, "Transfer-Encoding: chunked", halfClose = true)(_.write(chunk(Partial))))
    behave like refused("a chunked body badly framed", 400, Refusal, stripe)(
      onSocket(_, "Transfer-Encoding: chunked") { out =>
        out.write(chunk(Partial))
        out.write("not-a-size\r\n".getBytes(US_ASCII))
      })
  }

  "a GitHub secret request" should {
    behave like refused("5,000 bytes it has no use for", 400, "could not be read", github)(declared(_, long(5000)))
    behave like refused("a body that stalls", 408, "not received in time", github)(
      onSocket(_, "Content-Length: 100")(_.write(Partial.getBytes(US_ASCII))))
  }
}
