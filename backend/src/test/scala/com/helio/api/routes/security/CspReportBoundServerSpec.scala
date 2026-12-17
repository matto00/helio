package com.helio.api.routes.security

import com.helio.services.security.CspReportLogger
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.Http.ServerBinding
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.io.{ByteArrayOutputStream, InputStream, OutputStream, PrintStream}
import java.net.Socket
import java.nio.charset.StandardCharsets
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-1859 evaluation 1, CR1: the 204 answers of a report whose body is NOT fully read make Pekko's HTTP server layer log
 *  `Sending an 2xx 'early' response before end of request for <full URL with query>` at WARN. That line comes from the
 *  server, not from the route, so the route-test kit cannot see it: this spec drives a REALLY BOUND server with raw sockets
 *  (so the body can be left unread) and reads what the production logback configuration (`logback.xml`, in effect in the
 *  test JVM: no `logback-test.xml` exists) writes to the console. A token in the query must reach no log line, and no line at
 *  all may be written for the request. */
class CspReportBoundServerSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  private val Token = "BOUNDTOKEN9f3a"
  private var binding: ServerBinding = _
  private var port: Int = 0

  override def beforeAll(): Unit = {
    super.beforeAll()
    val routes = new CspReportRoutes(new CspReportLogger(() => System.currentTimeMillis()), readTimeout = 300.millis).routes
    binding = Await.result(Http().newServerAt("127.0.0.1", 0).bind(routes), 10.seconds)
    port = binding.localAddress.getPort
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  private def readStatus(in: InputStream): String = {
    val line = new ByteArrayOutputStream()
    var b    = in.read()
    while (b != -1 && b != '\n') { line.write(b); b = in.read() }
    line.toString(StandardCharsets.ISO_8859_1.name).trim
  }

  /** Sends the head and `sendBody`'s bytes, never finishes the body, reads only the status line, then closes. */
  private def exchange(path: String, headers: Seq[String], sendBody: OutputStream => Unit): String = {
    val socket = new Socket("127.0.0.1", port)
    try {
      socket.setSoTimeout(8000)
      val out  = socket.getOutputStream
      val head = (s"POST $path HTTP/1.1" +: s"Host: 127.0.0.1:$port" +: headers).mkString("", "\r\n", "\r\n\r\n")
      out.write(head.getBytes(StandardCharsets.ISO_8859_1))
      sendBody(out)
      out.flush()
      readStatus(socket.getInputStream)
    } finally socket.close()
  }

  private def chunk(out: OutputStream, size: Int): Unit = {
    out.write(f"$size%x\r\n".getBytes(StandardCharsets.ISO_8859_1))
    out.write(Array.fill[Byte](size)('a'.toByte))
    out.write("\r\n".getBytes(StandardCharsets.ISO_8859_1))
  }

  /** What the production console appender wrote while `body` ran (the appender writes through `System.out`). */
  private def console(body: => Unit): String = {
    val original = System.out
    val sink     = new ByteArrayOutputStream()
    System.setOut(new PrintStream(sink, true, StandardCharsets.UTF_8.name))
    try {
      body
      Thread.sleep(1500)
    } finally System.setOut(original)
    sink.toString(StandardCharsets.UTF_8.name)
  }

  private def shapes(token: String): Seq[(String, () => String)] = {
    val path = "/api/csp-reports?t=" + token
    val csp  = "Content-Type: application/csp-report"
    Seq(
      "a declared-oversized body that never arrives" -> (() => exchange(path, Seq(csp, "Content-Length: 90000"), _ => ())),
      "a chunked oversized body" -> (() => exchange(path, Seq(csp, "Transfer-Encoding: chunked"), out => (1 to 4).foreach(_ => chunk(out, 10000)))),
      "a wrong-type chunked body" -> (() => exchange(path, Seq("Content-Type: text/plain", "Transfer-Encoding: chunked"), out => chunk(out, 2000))),
      "a body that times out" -> (() => exchange(path, Seq(csp, "Content-Length: 100"), out => out.write("{\"csp-report\":".getBytes(StandardCharsets.ISO_8859_1))))
    )
  }

  "POST /api/csp-reports on a really bound server" should {
    // Positive control: the capture really sees this route's output, so "no line" above cannot be an empty capture.
    "write its csp_violation line into the same capture for a valid, complete report" in {
      val body = "{\"csp-report\":{\"effective-directive\":\"img-src\",\"blocked-uri\":\"https://control.example.com/p\",\"disposition\":\"report\"}}"
      val raw  = body.getBytes(StandardCharsets.UTF_8)
      var status = ""
      val written = console {
        status = exchange(
          "/api/csp-reports?t=" + Token, Seq("Content-Type: application/csp-report", s"Content-Length: ${raw.length}"), out => out.write(raw)
        )
      }
      status should include("204")
      withClue(s"console output:\n$written\n") {
        written should include("csp_violation")
        written.toLowerCase should not include Token.toLowerCase
        written should not include "early"
      }
    }

    shapes(Token).foreach { case (name, run) =>
      s"answer 204 to $name and write no log line at all (no URL, no query)" in {
        var status = ""
        val written = console { status = run() }
        status should include("204")
        withClue(s"console output:\n$written\n") {
          written.toLowerCase should not include Token.toLowerCase
          written should not include "early"
          written should not include "csp-reports"
        }
      }
    }
  }
}
