package com.helio.api.routes

import com.helio.api.JsonProtocols
import com.helio.api.protocols.ErrorResponse
import com.helio.api.protocols.pipelines.{PipelineProposalApplyResponse, PipelineSummaryResponse, RunResultResponse}
import com.helio.api.protocols.sources._
import com.helio.domain.connectors.{PrincipalSlots, SchemaUnit, SchemaUnits, WeightedReadPool}
import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import org.apache.pekko.NotUsed
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpRequest, HttpResponse, StatusCodes}
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import org.apache.pekko.http.scaladsl.settings.{ClientConnectionSettings, ConnectionPoolSettings}
import org.apache.pekko.io.Inet
import org.apache.pekko.stream.Attributes
import org.apache.pekko.stream.scaladsl.{Sink, Source}
import org.apache.pekko.util.ByteString
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.{Eventually, ScalaFutures}
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec
import spray.json._

import java.net.Socket
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.Executors
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** HEL-2215 D4, D4a, D4b: the `schemaHold` directive on a real server. A response that carries a column list goes out as a body of known length
 *  streamed in chunks, and the request's schema unit stays charged until the bytes are written, the client is dropped at the send deadline, or the
 *  80 s backstop (shortened here) runs. Every other outcome closes the unit at once. */
class SchemaHoldSpec extends AnyWordSpec with Matchers with ScalaFutures with Eventually with BeforeAndAfterAll with Directives with JsonProtocols {

  private implicit val system: ActorSystem[Any] = ActorSystem[Any](Behaviors.empty[Any], "schema-hold-spec")
  private implicit val ec: ExecutionContext     = system.executionContext
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(15, Seconds), Span(50, Millis))

  override def afterAll(): Unit = { system.terminate(); super.afterAll() }

  private val MiB = 1048576L

  private def units(maxOpen: FiniteDuration = SchemaUnit.MaxOpen, slots: Int = 4): (WeightedReadPool, SchemaUnits) = {
    val pool    = new WeightedReadPool(352 * MiB)
    val perUser = new PrincipalSlots(slots) // one instance, shared by every unit this factory opens
    (pool, new SchemaUnits(pool, perUser, maxOpen))
  }

  private def wide(n: Int): Vector[InferredFieldResponse] =
    Vector.tabulate(n)(i => InferredFieldResponse(s"column.$i", s"column.$i", "string", nullable = true))

  private def server[A](route: Route)(test: Int => A): A = {
    val binding = Await.result(Http().newServerAt("127.0.0.1", 0).bind(route), 10.seconds)
    try test(binding.localAddress.getPort) finally Await.result(binding.unbind(), 10.seconds)
  }

  private def get(port: Int, path: String = "/hold"): Future[HttpResponse] = Http().singleRequest(HttpRequest(uri = s"http://127.0.0.1:$port$path"))

  /** As `get`, on a connection whose receive buffer is small and fixed, so a client that stops pulling stops the server. */
  private def getWithSmallReceiveBuffer(port: Int): Future[HttpResponse] = {
    val connection = ClientConnectionSettings(system).withSocketOptions(Vector(Inet.SO.ReceiveBufferSize(65536)))
    Http().singleRequest(HttpRequest(uri = s"http://127.0.0.1:$port/hold"), settings = ConnectionPoolSettings(system).withConnectionSettings(connection))
  }

  /** A route that behaves like an infer route: opens the unit, charges `held`, answers with the column list through the schema directive. */
  private def inferRoute(u: SchemaUnits, deadline: FiniteDuration, fields: Int, held: Long = 50 * MiB, user: String = "u1"): Route =
    path("hold") {
      Directives.get {
        SchemaHold.schemaHold(u, user, deadline) { unit =>
          onSuccess(unit.open()) { _ =>
            unit.charge(held) match {
              case Right(_) => complete(SchemaResponse(StatusCodes.OK, SchemaShells.inferred(InferredSchemaResponse(wide(fields)))))
              case Left(m)  => complete(StatusCodes.ServiceUnavailable, ErrorResponse(m))
            }
          }
        }
      }
    }

  private def expectedBytes(fields: Int): Array[Byte] = InferredSchemaResponse(wide(fields)).toJson.compactPrint.getBytes(UTF_8)

  /** A raw client that sends one request and then never reads (its receive buffer is tiny, so the server cannot buffer the response). */
  private def nonReader(port: Int, path: String = "/hold"): Socket = {
    val s = new Socket()
    s.setReceiveBufferSize(2048)
    s.connect(new java.net.InetSocketAddress("127.0.0.1", port))
    s.getOutputStream.write(s"GET $path HTTP/1.1\r\nHost: x\r\nConnection: keep-alive\r\n\r\n".getBytes(UTF_8))
    s.getOutputStream.flush()
    s
  }

  /** One request on its own connection, answered whole (status line, headers and body) once the server closes it. */
  private val blocking: ExecutionContext = ExecutionContext.fromExecutor(Executors.newCachedThreadPool((r: Runnable) => { val t = new Thread(r); t.setDaemon(true); t })) // the server's own threads must stay free

  private def rawGet(port: Int, path: String): Future[String] = Future {
    val s = new Socket("127.0.0.1", port)
    try {
      s.getOutputStream.write(s"GET $path HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n".getBytes(UTF_8))
      s.getOutputStream.flush()
      new String(s.getInputStream.readAllBytes(), UTF_8)
    } finally s.close()
  }(blocking)

  "a response that carries a column list" should {
    "reach a client that reads steadily whole and byte-identical, with the status, content type and Content-Length of today, and return the pool afterwards" in {
      val (pool, u) = units()
      server(inferRoute(u, 60.seconds, 40000)) { port =>
        val response = get(port).futureValue
        response.status shouldBe StatusCodes.OK
        response.entity.contentType shouldBe ContentTypes.`application/json`
        val body = response.entity.dataBytes.runFold(ByteString.empty)(_ ++ _).futureValue
        body.toArray shouldBe expectedBytes(40000)
        response.entity.contentLengthOption shouldBe Some(body.length.toLong)
        response.entity.isChunked shouldBe false
        eventually(pool.inUse shouldBe 0L)
      }
    }

    "stay charged while the client does not read, then drop the client at the send deadline and return the pool" in {
      val (pool, u) = units()
      server(inferRoute(u, 2.seconds, 250000)) { port =>
        val socket = nonReader(port)
        try {
          eventually(pool.inUse should be >= 50 * MiB)
          Thread.sleep(1000)
          pool.inUse should be >= 50 * MiB // still held: nothing has read it and the deadline has not passed
          eventually(pool.inUse shouldBe 0L)
          val total = expectedBytes(250000).length
          val read  = socket.getInputStream.readAllBytes().length // the connection was aborted: EOF or reset before the whole body
          read should be < total
        } catch { case _: java.net.SocketException => () } finally socket.close()
      }
    }

    "be released at once by a variant that answers with Source.single: the check above is what separates the two" in {
      val (pool, u) = units()
      val variant: Route = path("hold") {
        Directives.get {
          SchemaHold.schemaHold(u, "u1", 2.seconds) { unit =>
            onSuccess(unit.open()) { _ =>
              unit.charge(50 * MiB)
              val all = ByteString(expectedBytes(250000))
              val src = Source.single(all).watchTermination() { (_, done) => done.onComplete(_ => unit.close()); NotUsed }
              complete(HttpResponse(entity = HttpEntity.Default(ContentTypes.`application/json`, all.length.toLong, src)))
            }
          }
        }
      }
      server(variant) { port =>
        val socket = nonReader(port)
        try eventually(pool.inUse shouldBe 0L) // returned although nobody read a byte: the Source.single variant fails the held assertion
        finally socket.close()
      }
    }

    "return the pool when the client goes away before the response, at the latest by the backstop" in {
      val (pool, u) = units(maxOpen = 3.seconds)
      val route: Route = path("hold") {
        Directives.get {
          SchemaHold.schemaHold(u, "u1", 60.seconds) { unit =>
            onSuccess(unit.open()) { _ =>
              unit.charge(50 * MiB)
              onSuccess(Future(Thread.sleep(1000))) {
                complete(SchemaResponse(StatusCodes.OK, SchemaShells.inferred(InferredSchemaResponse(wide(250000)))))
              }
            }
          }
        }
      }
      server(route) { port =>
        val socket = nonReader(port)
        eventually(pool.inUse should be >= 50 * MiB)
        socket.close() // gone before the response exists
        eventually(timeout(Span(10, Seconds)))(pool.inUse shouldBe 0L)
      }
    }

    "return the pool at the backstop even when the route itself outlives it" in {
      val (pool, u) = units(maxOpen = 1500.milliseconds)
      val never = Promise[Unit]()
      val route: Route = path("hold") {
        Directives.get {
          SchemaHold.schemaHold(u, "u1", 60.seconds) { unit =>
            onSuccess(unit.open()) { _ =>
              unit.charge(50 * MiB)
              onSuccess(never.future) { complete(StatusCodes.OK) }
            }
          }
        }
      }
      server(route) { port =>
        get(port)
        eventually(pool.inUse should be >= 50 * MiB)
        eventually(timeout(Span(6, Seconds)))(pool.inUse shouldBe 0L) // the route has not completed: the unit's own timer closed it
        never.success(())
      }
    }
  }

  "a response without a column list, a rejection and an exception" should {
    "close the unit at once" in {
      val (pool, u) = units()
      val route: Route = Route.seal(
        path("ok") {
          Directives.get {
            SchemaHold.schemaHold(u, "u1", 60.seconds) { unit =>
              onSuccess(unit.open()) { _ => unit.charge(50 * MiB); complete(StatusCodes.ServiceUnavailable, ErrorResponse("busy")) }
            }
          }
        } ~ path("rejected") {
          Directives.get {
            SchemaHold.schemaHold(u, "u1", 60.seconds) { unit =>
              onSuccess(unit.open()) { _ => unit.charge(50 * MiB); reject }
            }
          }
        } ~ path("boom") {
          Directives.get {
            SchemaHold.schemaHold(u, "u1", 60.seconds) { unit =>
              onSuccess(unit.open()) { _ => unit.charge(50 * MiB); failWith(new IllegalStateException("boom")) }
            }
          }
        } ~ path("failed") {
          Directives.get {
            SchemaHold.schemaHold(u, "u1", 60.seconds) { unit =>
              onSuccess(unit.open().flatMap { _ => unit.charge(50 * MiB); Future.failed[Unit](new IllegalStateException("failed future")) }.map(_ => ())) { complete(StatusCodes.OK) }
            }
          }
        }
      )
      server(route) { port =>
        get(port, "/ok").futureValue.status shouldBe StatusCodes.ServiceUnavailable
        eventually(pool.inUse shouldBe 0L)
        get(port, "/rejected").futureValue.status shouldBe StatusCodes.NotFound
        eventually(pool.inUse shouldBe 0L)
        get(port, "/boom").futureValue.status shouldBe StatusCodes.InternalServerError
        eventually(pool.inUse shouldBe 0L)
        get(port, "/failed").futureValue.status shouldBe StatusCodes.InternalServerError
        eventually(pool.inUse shouldBe 0L)
      }
    }
  }

  "one user's open units" should {
    "refuse a 5th at once as busy while another user proceeds" in {
      val (pool, u) = units()
      val gate      = Promise[Unit]()
      val route: Route = path("park" / Segment) { user =>
        Directives.get {
          SchemaHold.schemaHold(u, user, 60.seconds) { unit =>
            onSuccess(unit.open()) {
              case Right(_) => onSuccess(gate.future) { complete(StatusCodes.OK, "done") }
              case Left(m)  => complete(StatusCodes.ServiceUnavailable, ErrorResponse(m))
            }
          }
        }
      }
      server(route) { port =>
        // one connection per request (the client pool would queue a 5th behind four parked ones)
        val four = (1 to 4).map(_ => rawGet(port, "/park/u1"))
        eventually(pool.inUse shouldBe 4 * SchemaReadLimits.SchemaClaimBytes)
        val started = System.nanoTime()
        val fifth   = rawGet(port, "/park/u1").futureValue
        fifth should startWith("HTTP/1.1 503")
        fifth should include(SourceReadLimits.PerPrincipalBusyMessage)
        (System.nanoTime() - started) should be < 3000000000L
        val other = rawGet(port, "/park/u2")
        eventually(pool.inUse shouldBe 5 * SchemaReadLimits.SchemaClaimBytes)
        gate.success(())
        other.futureValue should startWith("HTTP/1.1 200")
        four.foreach(_.futureValue should startWith("HTTP/1.1 200"))
        eventually(pool.inUse shouldBe 0L)
      }
    }
  }

  "the two apply routes' chunked responses" should {
    def wideApply(fields: Int, rows: Int): PipelineProposalApplyResponse = {
      val src = RestSourceResponse("id-1", "s", "a", "b", RestApiConfigPayload(connectorId = Some("c")), None, wide(fields))
      PipelineProposalApplyResponse(
        Vector[DataSourceResponse](src),
        PipelineSummaryResponse("p", "pipe", Vector.empty, None, None, None),
        Vector.empty,
        RunResultResponse(Vector.tabulate(rows)(i => JsObject("n" -> JsNumber(i))), rows)
      )
    }
    def applyRoute(u: SchemaUnits, deadline: FiniteDuration, r: PipelineProposalApplyResponse): Route = path("hold") {
      Directives.get {
        SchemaHold.schemaHold(u, "u1", deadline) { unit =>
          onSuccess(unit.open()) { _ =>
            unit.charge(50 * MiB)
            complete(SchemaResponse.chunked(StatusCodes.Created, SchemaShells.applied(r)))
          }
        }
      }
    }

    "stay Chunked, keep the charge until the last chunk, and be byte-identical to the compact printing" in {
      val (pool, u) = units()
      // About 19 MB: far more than the socket buffers between the two ends can take (the server's send buffer grows to 4 MB at most, the
      // client's receive buffer is fixed below), so the server cannot have handed over its last chunk while the client has pulled one.
      val r = wideApply(250000, 10)
      server(applyRoute(u, 60.seconds, r)) { port =>
        val response = getWithSmallReceiveBuffer(port).futureValue
        response.status shouldBe StatusCodes.Created
        response.entity.isChunked shouldBe true
        val chunks = response.entity.dataBytes.runWith(Sink.queue[ByteString]().withAttributes(Attributes.inputBuffer(1, 1)))
        val first  = chunks.pull().futureValue.get
        pool.inUse should be >= 50 * MiB // not released while chunks are still being pulled
        def rest(soFar: ByteString): Future[ByteString] = chunks.pull().flatMap {
          case Some(chunk) => rest(soFar ++ chunk)
          case None        => Future.successful(soFar)
        }
        val body = rest(first).futureValue
        body.utf8String shouldBe CompactPrinter(pipelineProposalApplyResponseFormat.write(r))
        eventually(pool.inUse shouldBe 0L)
      }
    }

    "drop a client that does not read at the deadline and return the pool" in {
      val (pool, u) = units()
      server(applyRoute(u, 2.seconds, wideApply(250000, 10))) { port =>
        val socket = nonReader(port)
        try {
          eventually(pool.inUse should be >= 50 * MiB)
          eventually(pool.inUse shouldBe 0L)
        } finally socket.close()
      }
    }
  }
}
