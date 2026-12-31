package com.helio.api.routes.sources

import ch.qos.logback.classic.Level
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.testsupport.{RootLogCapture, WebhookSigningFixture}
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.HttpEntity
import org.apache.pekko.http.scaladsl.server.{Route, RouteResult}

import java.io.{ByteArrayOutputStream, InputStream, OutputStream}
import java.net.{Socket, SocketException}
import java.nio.charset.StandardCharsets.{ISO_8859_1, US_ASCII}
import java.util.concurrent.{CountDownLatch, LinkedBlockingQueue, TimeUnit}
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.{Await, Future}
import scala.concurrent.duration._

/** HEL-2271: setting a signing secret answers a fixed 4xx for a body it cannot read (too long, stalled, cut off, badly framed), logs no
 *  error for it and quotes none of it. Only a real bound server parses a request body the way these need.
 *
 *  The server has TCP half-close off, so for a body cut off, badly framed, or chunked and too long it closes the connection with nothing
 *  sent when the answer is not ready first (the database decides). Those four cases accept that close and then judge the route's own
 *  response instead.
 *
 *  Not seen: a line logged after the route's result is done. */
class WebhookSigningSecretBodySpec extends WebhookSigningFixture {

  private var binding: Http.ServerBinding = _

  /** One entry per request the bound server handed to the routes. */
  private val results = new LinkedBlockingQueue[Future[RouteResult]]()

  private lazy val recorded: Route = { context =>
    val result = routes(context)
    results.add(result)
    result
  }

  private lazy val locker = newPool(None, size = 1)

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http()(system).newServerAt("127.0.0.1", 0).bind(recorded), 10.seconds)
  }

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    locker.close()
    super.afterAll()
  }

  private val Marker  = "Qx7marker"
  private val Refusal = "The signing secret must be the one Stripe shows for this endpoint"

  /** A body of exactly `bytes` bytes that names the secret field and holds the marker, too long to be a secret. */
  private def long(bytes: Int): String = {
    val head = s"""{"secret":"${"whsec"}_$Marker"""
    head + "x" * (bytes - head.length - 2) + "\"}"
  }

  /** Sends the request by hand and answers the whole response; `write` sends the body, and `halfClose` ends the sending side early.
   *  With `mayClose` a reset ends the response too, so "" means the server closed the connection and sent nothing. */
  private def onSocket(sourceId: String, framing: String, halfClose: Boolean = false, mayClose: Boolean = false)(
      write: OutputStream => Unit): String = {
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
      readToEnd(socket.getInputStream, mayClose)
    } finally socket.close()
  }

  private def readToEnd(in: InputStream, mayClose: Boolean): String = {
    val received = new ByteArrayOutputStream
    try { in.transferTo(received); () }
    catch { case e: SocketException if mayClose && e.getMessage == "Connection reset" => () }
    new String(received.toByteArray, ISO_8859_1)
  }

  private def declared(id: String, body: String): String =
    onSocket(id, s"Content-Length: ${body.length}")(_.write(body.getBytes(US_ASCII)))

  private def chunk(part: String): Array[Byte] = s"${part.length.toHexString}\r\n$part\r\n".getBytes(US_ASCII)

  /** All chunks and the end mark in ONE write: the server can close as soon as the body passes its limit, and a later write would then fail.
   *  Only the read may meet the close. */
  private def chunked(id: String, body: String): String =
    onSocket(id, "Transfer-Encoding: chunked", mayClose = true) { out =>
      out.write(body.grouped(1024).flatMap(chunk).toArray ++ "0\r\n\r\n".getBytes(US_ASCII))
    }

  /** Waits until the route has finished the request, which can be after the client has seen the connection close. */
  private def routeResult(): RouteResult = {
    val result = Option(results.poll(10, TimeUnit.SECONDS)).getOrElse(fail("the route was never reached"))
    Await.result(result, 10.seconds)
  }

  /** The route's response in the shape of a received one, so that one set of checks judges both. */
  private def asReceived(result: RouteResult): String = result match {
    case RouteResult.Complete(response) =>
      val body = response.entity match {
        case HttpEntity.Strict(_, data) => data.utf8String
        case other                      => fail(s"the route answered an entity that is not strict: $other")
      }
      val head = s"HTTP/1.1 ${response.status.intValue} ${response.status.reason}" +: response.headers.map(h => s"${h.name}: ${h.value}")
      head.mkString("", "\r\n", "\r\n\r\n") + body
    case rejected => fail(s"the route did not answer: $rejected")
  }

  private def refused(name: String, status: Int, text: String, id: => String, mayClose: Boolean = false)(send: String => String): Unit =
    s"answer $status for $name, with no error logged and nothing of the body repeated or stored" in {
      val source = id
      def exchange(): String = {
        results.clear()
        val received = send(source)
        val result   = routeResult()
        if (mayClose && received.isEmpty) asReceived(result) else received
      }
      val (response, all) = RootLogCapture.during(exchange())
      val (_, errors)     = RootLogCapture.during(exchange(), Level.ERROR)
      response.linesIterator.next() should include(s" $status ")
      response should include(text)
      response.toLowerCase should include("cache-control: no-store")
      (response +: all).filter(_.contains(Marker)) shouldBe empty
      errors shouldBe empty
      signingLinks(source) shouldBe 0
      secretRows(source) shouldBe 0
    }

  /** A slow database made certain: `data_sources` stays locked until the client has its outcome, or for 1.5 s. */
  private def whileLocked(send: => String): String = {
    val connection = locker.source.createConnection()
    try {
      connection.setAutoCommit(false)
      connection.createStatement().execute("LOCK TABLE data_sources IN ACCESS EXCLUSIVE MODE")
      val outcome       = new CountDownLatch(1)
      val doneUnderLock = new AtomicBoolean
      val release       = new Thread(() => {
        outcome.await(1500, TimeUnit.MILLISECONDS)
        doneUnderLock.set(Option(results.peek()).exists(_.isCompleted))
        connection.commit()
      })
      release.start()
      val received =
        try send
        finally { outcome.countDown(); release.join() }
      withClue("the lock no longer holds the route up: ")(doneUnderLock.get shouldBe false)
      received
    } finally connection.close()
  }

  private lazy val stripe = createSigned("stripe")
  private lazy val github = createSigned("github")

  private val Partial = s"""{"secret":"${"whsec"}_$Marker"""

  /** The four requests for which a closed connection is accepted, and no others. */
  private val closable: Seq[(String, String => String)] = Seq(
    "a declared body cut off" ->
      (onSocket(_, "Content-Length: 100", halfClose = true, mayClose = true)(_.write(Partial.getBytes(US_ASCII)))),
    "a chunked body cut off" ->
      (onSocket(_, "Transfer-Encoding: chunked", halfClose = true, mayClose = true)(_.write(chunk(Partial)))),
    "a chunked body badly framed" ->
      (onSocket(_, "Transfer-Encoding: chunked", mayClose = true) { out =>
        out.write(chunk(Partial))
        out.write("not-a-size\r\n".getBytes(US_ASCII))
      }),
    "5,000 chunked bytes" -> (chunked(_, long(5000)))
  )

  "a Stripe secret request" should {
    // The positive control: at the limit the body is read and judged by the service.
    behave like refused("4,096 declared bytes", 400, Refusal, stripe)(declared(_, long(4096)))
    behave like refused("4,097 declared bytes", 400, Refusal, stripe)(declared(_, long(4097)))
    behave like refused("a declared megabyte", 400, Refusal, stripe)(declared(_, long(1024 * 1024)))
    behave like refused("a declared body that stalls", 408, "not received in time", stripe)(
      onSocket(_, "Content-Length: 100")(_.write(Partial.getBytes(US_ASCII))))
    behave like refused("a chunked body that stalls", 408, "not received in time", stripe)(
      onSocket(_, "Transfer-Encoding: chunked")(_.write(chunk(Partial))))
    closable.foreach { case (name, send) =>
      behave like refused(name, 400, Refusal, stripe, mayClose = true)(send)
    }
  }

  "a Stripe secret request on a slow database" should {
    closable.foreach { case (name, send) =>
      behave like refused(s"$name while the database is held", 400, Refusal, stripe, mayClose = true)(source => whileLocked(send(source)))
    }
  }

  "a GitHub secret request" should {
    behave like refused("5,000 bytes it has no use for", 400, "could not be read", github)(declared(_, long(5000)))
    behave like refused("a body that stalls", 408, "not received in time", github)(
      onSocket(_, "Content-Length: 100")(_.write(Partial.getBytes(US_ASCII))))
  }
}
