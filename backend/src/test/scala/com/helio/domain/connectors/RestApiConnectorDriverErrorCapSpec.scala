package com.helio.domain.connectors

import com.helio.domain.model.EphemeralRestConfig
import com.helio.services.sources.ContentSourceSupport
import com.helio.testkit.{HelioRouteTest, RemoteErrorBodyStub}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.net.{InetAddress, ServerSocket}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future, Promise}
import scala.util.{Failure, Success}
import spray.json.{JsArray, JsNumber}
import java.util.UUID

/** HEL-1841: the REAL driver caps the remote error text it builds (`issueAndParse` for fetches, `issueTest` for
 *  connection tests) against a local server answering 500 with an oversized body. */
class RestApiConnectorDriverErrorCapSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private var binding: Http.ServerBinding = _
  private var port: Int                   = _
  private def cfg(path: String)           = EphemeralRestConfig(url = s"http://localhost:$port/$path", method = "GET")

  private val OverLimit = "The response body is larger than the 8388608-byte limit; raise the source's maxResponseBytes (at most 16777216) or narrow the response"

  /** HEL-1025: a connection test no longer returns `HTTP <code>: <body>`; for a 500 with a non-JSON body it is this message, with no body text. */
  private val Readable500 = "The server answered HTTP 500 (Internal Server Error). The server had an error: try again later."

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
  private lazy val driver = new RestApiConnectorDriver(isBlocked = admitLocalhost)

  override def beforeAll(): Unit = {
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(RemoteErrorBodyStub.route), 10.seconds)
    port = binding.localAddress.getPort
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 15.seconds)

  "RestApiConnectorDriver non-2xx error text" should {
    "cap an oversized body on the fetch path (issueAndParse)" in {
      await(driver.fetchEphemeral(cfg("big"))) shouldBe Left(RemoteErrorBodyStub.ExpectedBig)
    }
    "give a readable message with none of an oversized body on the connection-test path (issueTest)" in {
      await(driver.testConnectionEphemeral(cfg("big"))) shouldBe Left(Readable500)
    }
    "not split a surrogate pair at the cut on the fetch path" in {
      await(driver.fetchEphemeral(cfg("surrogate"))) shouldBe Left(RemoteErrorBodyStub.ExpectedSurrogate)
    }
    "give the readable message for a surrogate-pair body on the connection-test path" in {
      await(driver.testConnectionEphemeral(cfg("surrogate"))) shouldBe Left(Readable500)
    }
    "leave a short error unchanged on the fetch path, and give the readable message on the connection test" in {
      await(driver.fetchEphemeral(cfg("short"))) shouldBe Left(RemoteErrorBodyStub.ExpectedShort)
      await(driver.testConnectionEphemeral(cfg("short"))) shouldBe Left(Readable500)
    }

    // HEL-1877 GUARDs (failable by mutation): the capped text is the one the full body would have produced. The
    // expected values for /multibyte and /malformed are computed from the full body; the literal /big and /surrogate
    // cases above still pin `cap` itself.
    "equal the capped full body for a multibyte body cut inside a character on fetch; the connection test gives the readable message" in {
      await(driver.fetchEphemeral(cfg("multibyte"))) shouldBe Left(RemoteErrorBodyStub.ExpectedMultibyte)
      await(driver.testConnectionEphemeral(cfg("multibyte"))) shouldBe Left(Readable500)
    }
    "equal the capped full body for malformed UTF-8 in the head on fetch; the connection test gives the readable message" in {
      await(driver.fetchEphemeral(cfg("malformed"))) shouldBe Left(RemoteErrorBodyStub.ExpectedMalformed)
      await(driver.testConnectionEphemeral(cfg("malformed"))) shouldBe Left(Readable500)
    }
  }

  // The driver future's completion callback reads the server-side counter into a Promise: an assertion thrown inside
  // `onComplete` would be swallowed, so the assertion runs on the awaited value.
  private def emittedAtCompletion[T](id: String)(run: => Future[T]): (T, Long) = {
    val p = Promise[(T, Long)]()
    run.onComplete {
      case Success(v) => p.success((v, RemoteErrorBodyStub.emittedBytes(id)))
      case Failure(e) => p.failure(e)
    }(ExecutionContext.global)
    await(p.future)
  }

  private val ByteBound = 4096 + 4 * RemoteErrorBodyStub.ChunkBytes

  "RestApiConnectorDriver error body read bound (HEL-1877)" should {
    "stop reading a never-ending error body at the byte bound on the fetch path" in {
      val id = UUID.randomUUID().toString
      val (result, emitted) = emittedAtCompletion(id)(driver.fetchEphemeral(cfg(s"endless?id=$id")))
      info(s"/endless emitted bytes at completion: $emitted")
      result shouldBe Left(RemoteErrorBodyStub.ExpectedBig)
      emitted should be <= ByteBound.toLong
    }
    "stop reading a never-ending error body at the byte bound on the connection-test path" in {
      val id = UUID.randomUUID().toString
      val (result, emitted) = emittedAtCompletion(id)(driver.testConnectionEphemeral(cfg(s"endless?id=$id")))
      info(s"/endless emitted bytes at completion: $emitted")
      result shouldBe Left(Readable500)
      emitted should be <= ByteBound.toLong
    }
    "not read a 64 MiB error body past the old 8 MiB ceiling on the fetch path" in {
      val id = UUID.randomUUID().toString
      val (result, emitted) = emittedAtCompletion(id)(driver.fetchEphemeral(cfg(s"huge?id=$id")))
      info(s"/huge fetch emitted bytes at completion: $emitted")
      result shouldBe Left(RemoteErrorBodyStub.ExpectedBig)
      emitted should be < 8388608L
    }
    "not read a 64 MiB error body past the old 8 MiB ceiling on the connection-test path" in {
      val id = UUID.randomUUID().toString
      val (result, emitted) = emittedAtCompletion(id)(driver.testConnectionEphemeral(cfg(s"huge?id=$id")))
      info(s"/huge test emitted bytes at completion: $emitted")
      result shouldBe Left(Readable500)
      emitted should be < 8388608L
    }
  }

  // Success-path GUARDs, two-sided around the literal 8388608 (never the production accessor).
  "RestApiConnectorDriver 2xx size ceiling (HEL-1877)" should {
    val Ok = Right(JsArray(JsNumber(1)))
    "accept a body of exactly 8388608 bytes, chunked and with Content-Length, on fetch" in {
      await(driver.fetchEphemeral(cfg("exact-chunked"))) shouldBe Ok
      await(driver.fetchEphemeral(cfg("exact-length"))) shouldBe Ok
    }
    "accept a body of exactly 8388608 bytes, chunked and with Content-Length, on the connection test" in {
      await(driver.testConnectionEphemeral(cfg("exact-chunked"))) shouldBe Right(())
      await(driver.testConnectionEphemeral(cfg("exact-length"))) shouldBe Right(())
    }
    "report the curated body-limit message for 8388609 bytes, chunked and with Content-Length, on fetch" in {
      await(driver.fetchEphemeral(cfg("over-chunked"))) shouldBe Left(OverLimit)
      await(driver.fetchEphemeral(cfg("over-length"))) shouldBe Left(OverLimit)
    }
    "report the curated body-limit message for 8388609 bytes, chunked and with Content-Length, on the connection test" in {
      await(driver.testConnectionEphemeral(cfg("over-chunked"))) shouldBe Left(OverLimit)
      await(driver.testConnectionEphemeral(cfg("over-length"))) shouldBe Left(OverLimit)
    }
  }

  // HEL-1964: only a SIZE failure becomes the curated body-limit message; a truncated entity (an EntityStreamException that is not the size one) keeps "Request failed" on a fetch (HEL-1025: a connection test gives the readable transport message).
  "RestApiConnectorDriver a truncated 2xx body (HEL-1964)" should {
    "keep Request failed, never the body-limit message, on fetch; the connection test gives the readable transport message" in {
      val server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress)
      val t = new Thread(() => {
        var n = 0
        while (n < 2) {
          val s = server.accept()
          s.getInputStream.read(new Array[Byte](4096))
          s.getOutputStream.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 100\r\n\r\n[1,".getBytes("UTF-8"))
          s.getOutputStream.flush()
          s.close()
          n += 1
        }
      })
      t.setDaemon(true)
      t.start()
      try {
        val truncated = EphemeralRestConfig(url = s"http://localhost:${server.getLocalPort}/truncated", method = "GET")
        await(driver.fetchEphemeral(truncated)) shouldBe Left("Request failed")
        await(driver.testConnectionEphemeral(truncated)) shouldBe Left("The request could not be completed.")
      } finally server.close()
    }
  }

  "ContentSourceSupport.fetchUrl non-2xx (HEL-1877)" should {
    "stop reading a never-ending non-2xx body and report the status" in {
      val id = UUID.randomUUID().toString
      val (result, emitted) = emittedAtCompletion(id)(
        ContentSourceSupport.fetchUrl(s"http://localhost:$port/endless?id=$id", isBlocked = admitLocalhost)
      )
      info(s"fetchUrl /endless emitted bytes at completion: $emitted")
      result shouldBe Left("Upstream returned HTTP 500")
      emitted should be <= ByteBound.toLong
    }
  }
}
