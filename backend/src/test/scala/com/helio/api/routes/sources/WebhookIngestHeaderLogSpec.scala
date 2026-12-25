package com.helio.api.routes.sources

import com.helio.testsupport.{RootLogCapture, WebhookIngestFixture}
import org.apache.pekko.http.scaladsl.Http

import java.io.{BufferedReader, InputStreamReader}
import java.net.Socket
import java.nio.charset.StandardCharsets
import scala.concurrent.Await
import scala.concurrent.duration._

/** HEL-604 task 4.5: Pekko logs a header it cannot parse WITH its value, and only a real bound server parses raw header bytes. The server
 *  runs on the spec's actor system, which loads `application.conf`. */
class WebhookIngestHeaderLogSpec extends WebhookIngestFixture {

  private var binding: Http.ServerBinding = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http()(system).newServerAt("127.0.0.1", 0).bind(routes), 10.seconds)
  }

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  /** Sends one request byte for byte and answers its status line. */
  private def raw(head: Seq[String], body: String = "[]"): String = {
    val socket = new Socket("127.0.0.1", binding.localAddress.getPort)
    try {
      socket.setSoTimeout(15000)
      val request = (head ++ Seq("Host: localhost", "Content-Type: application/json", s"Content-Length: ${body.length}", "Connection: close"))
        .mkString("", "\r\n", "\r\n\r\n") + body
      socket.getOutputStream.write(request.getBytes(StandardCharsets.UTF_8))
      socket.getOutputStream.flush()
      new BufferedReader(new InputStreamReader(socket.getInputStream, StandardCharsets.UTF_8)).readLine()
    } finally socket.close()
  }

  "a malformed Authorization header on the real server" should {
    "be answered 401 and never logged with its value" in {
      val (id, token) = newHook()
      val line        = s"POST ${ingestUri(id)} HTTP/1.1"
      val (statuses, lines) = RootLogCapture.during {
        val answers = Vector(
          raw(Seq(line, s"Authorization: Bearer <$token>")),
          raw(Seq(line, s"""Authorization: Bearer "$token""""))
        )
        // Positive control: the capture does see Pekko's WARN for another header it cannot parse.
        raw(Seq(line, "Accept: <hel604-control>"))
        Thread.sleep(1500)
        answers
      }
      statuses.foreach(_ should include("401"))
      lines.exists(_.contains("hel604-control")) shouldBe true
      lines.filter(_.contains(token)) shouldBe empty
    }
  }
}
