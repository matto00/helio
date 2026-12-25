package com.helio.api.routes.sources

import com.helio.services.sources.WebhookPayloadReader
import com.helio.testsupport.WebhookIngestFixture
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.settings.ServerSettings

import java.io.{BufferedReader, InputStreamReader}
import java.net.Socket
import java.nio.charset.StandardCharsets
import scala.concurrent.Await
import scala.concurrent.duration._
import scala.util.Try

/** HEL-604: a sender that declares no length may put its whole body in ONE chunk (Node's `http.request` does). Only a real bound server
 *  parses chunks, and it has its own limit on one chunk (`max-chunk-size` in `application.conf`), which the route kit never applies. */
class WebhookIngestChunkSpec extends WebhookIngestFixture {

  private val Cap = WebhookPayloadReader.MaxBodyBytes
  private var binding: Http.ServerBinding = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http()(system).newServerAt("127.0.0.1", 0).bind(routes), 10.seconds)
  }

  override def afterAll(): Unit = {
    Await.result(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  /** A two-row JSON array of exactly `bytes` bytes (one row of this size would be too wide for a run, and refused). */
  private def json(bytes: Int): Array[Byte] = {
    val (open, middle, close) = ("""[{"v":"""", """"},{"v":"""", """"}]""")
    val text                  = bytes - open.length - middle.length - close.length
    (open + "x" * (text / 2) + middle + "x" * (text - text / 2) + close).getBytes(StandardCharsets.US_ASCII)
  }

  /** Sends `body` with chunked transfer encoding in chunks of `chunk` bytes and answers the status line. It writes on a second thread:
   *  a server that refuses early answers, and may close, while the body is still being sent. */
  private def chunked(sourceId: String, token: String, body: Array[Byte], chunk: Int): String = {
    val socket = new Socket("127.0.0.1", binding.localAddress.getPort)
    try {
      socket.setSoTimeout(15000)
      val out    = socket.getOutputStream
      val writer = new Thread(() => {
        Try {
          val head = Seq(s"POST ${ingestUri(sourceId)} HTTP/1.1", "Host: localhost", s"Authorization: Bearer $token",
            "Content-Type: application/json", "Transfer-Encoding: chunked", "Connection: close").mkString("", "\r\n", "\r\n\r\n")
          out.write(head.getBytes(StandardCharsets.US_ASCII))
          body.grouped(chunk).foreach { part =>
            out.write(s"${part.length.toHexString}\r\n".getBytes(StandardCharsets.US_ASCII))
            out.write(part)
            out.write("\r\n".getBytes(StandardCharsets.US_ASCII))
          }
          out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII))
          out.flush()
        }
        ()
      })
      writer.start()
      val status = new BufferedReader(new InputStreamReader(socket.getInputStream, StandardCharsets.US_ASCII)).readLine()
      writer.join(15000)
      String.valueOf(status)
    } finally socket.close()
  }

  "a delivery with no declared length on the real server" should {
    "be stored when it is within the limit, however large its one chunk" in {
      val (id, token) = newHook()
      chunked(id, token, json(3 * 512 * 1024), 64 * 1024) should include("200")
      chunked(id, token, json(3 * 512 * 1024), Cap) should include("200")
      chunked(id, token, json(Cap), Cap) should include("200")
    }

    "be answered 413 past the limit, in small chunks or in one" in {
      val (id, token) = newHook()
      chunked(id, token, json(3 * 1024 * 1024), 64 * 1024) should include("413")
      chunked(id, token, json(Cap + 1), Cap + 1) should include("413")
      chunked(id, token, json(3 * 1024 * 1024), 3 * 1024 * 1024) should include("413")
    }

    "be answered the usual 401 without the token, whatever the chunk" in {
      val (id, _) = newHook()
      chunked(id, "helio_whk_wrong", json(3 * 1024 * 1024), 3 * 1024 * 1024) should include("401")
    }
  }

  // A chunk is buffered before any token is looked at, so this limit is also what an unauthenticated connection can make the server hold.
  "the server's chunk limit" should {
    "be just above the delivery body limit" in {
      ServerSettings(system).parserSettings.maxChunkSize shouldBe (Cap + 1024)
    }
  }
}
