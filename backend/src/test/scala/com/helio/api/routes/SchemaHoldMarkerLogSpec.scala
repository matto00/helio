package com.helio.api.routes

import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources._
import com.helio.domain.connectors.{PrincipalSlots, SchemaUnits, WeightedReadPool}
import com.helio.testsupport.RootLogCapture
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.{Directives, Route}
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.{Eventually, ScalaFutures}
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.{Millis, Seconds, Span}
import org.scalatest.wordspec.AnyWordSpec

import java.net.Socket
import java.nio.charset.StandardCharsets.UTF_8
import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration._

/** HEL-2215 task 4.1 (the stream abort): the send deadline aborts the stream of a client that does not read, and Pekko logs that abort (at ERROR). The
 *  column names of the response carry a marker, and the marker is in no log line of any logger at any level, throwable messages included. (The body
 *  itself of course carries the names: it is the client's own column list.) */
class SchemaHoldMarkerLogSpec extends AnyWordSpec with Matchers with ScalaFutures with Eventually with BeforeAndAfterAll with Directives with JsonProtocols {

  private implicit val system: ActorSystem[Any]            = ActorSystem[Any](Behaviors.empty[Any], "schema-hold-marker-log-spec")
  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(50, Millis))

  private implicit val ec: ExecutionContext                = system.executionContext

  override def afterAll(): Unit = { system.terminate(); super.afterAll() }

  private val Marker = "zq9marker7"
  private val Fields = 250000

  "the abort of a stream the client does not read" should {
    "log no field name at any level" in {
      val pool  = new WeightedReadPool(352L << 20)
      val units = new SchemaUnits(pool, new PrincipalSlots(4))
      val wide  = Vector.tabulate(Fields)(i => InferredFieldResponse(s"${Marker}_$i", s"${Marker}_$i", "string", nullable = true))
      val route: Route = path("hold") {
        Directives.get {
          SchemaHold.schemaHold(units, "u1", 2.seconds) { unit =>
            onSuccess(unit.open()) { _ =>
              unit.charge(50L << 20) match {
                case Right(_) => complete(SchemaResponse(StatusCodes.OK, SchemaShells.inferred(InferredSchemaResponse(wide))))
                case Left(m)  => complete(StatusCodes.ServiceUnavailable, m)
              }
            }
          }
        }
      }
      val binding = Await.result(Http().newServerAt("127.0.0.1", 0).bind(route), 10.seconds)
      val (_, logs) = RootLogCapture.during {
        val socket = new Socket()
        try {
          socket.setReceiveBufferSize(2048)
          socket.connect(new java.net.InetSocketAddress("127.0.0.1", binding.localAddress.getPort))
          socket.getOutputStream.write("GET /hold HTTP/1.1\r\nHost: x\r\nConnection: keep-alive\r\n\r\n".getBytes(UTF_8))
          socket.getOutputStream.flush()
          eventually(pool.inUse should be >= (50L << 20))
          eventually(pool.inUse shouldBe 0L) // the deadline dropped the client and the unit closed
          Thread.sleep(500) // the abort's log line is written as the stream fails
        } finally socket.close()
      }
      Await.result(binding.unbind(), 10.seconds)
      info(s"${logs.size} log lines captured during the abort; ${logs.count(_.toLowerCase.contains("deadline"))} mention the deadline")
      logs.filter(_.contains(Marker)) shouldBe empty
      logs should not be empty // the abort IS logged (Pekko's own line), so the check above had something to look at
    }
  }
}
