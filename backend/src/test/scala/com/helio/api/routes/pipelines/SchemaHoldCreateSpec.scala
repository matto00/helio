package com.helio.api.routes.pipelines

import com.helio.domain.connectors.{PrincipalSlots, RestApiConnectorDriver, SchemaUnits}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.testsupport.RecordingRowsPool
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import spray.json._

import java.net.{InetSocketAddress, Socket}
import java.nio.charset.StandardCharsets.UTF_8
import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}

/** HEL-2215 task 3.5 (evaluation-1 CR2 (c)), owner ruling `deadline-60s`: a client too slow for the send deadline on a CREATE (`POST /api/sources` with a wide REST
 *  reply) is dropped, but the source is already saved (the response is written after the save, the connection is the only thing the deadline ends) and the rows
 *  pool is back to full. The REAL create route runs on a real server; its unit's backstop is shortened to 4 s (the send deadline is the smaller of 60 s and the
 *  unit's time left), the client never reads, and 250,000 columns of response cannot sit in its receive buffer. */
class SchemaHoldCreateSpec extends PipelineApplyProposalSpecBase with Eventually {

  private implicit val holdSystem: ActorSystem[Nothing] = system.toTyped

  private val pool = new RecordingRowsPool()

  override protected def schemaUnits: SchemaUnits = new SchemaUnits(pool, new PrincipalSlots(1000), maxOpen = 4.seconds)
  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver = {
    val reply: JsValue = JsObject((0 until 250000).map(i => f"col_$i%07d" -> JsNumber(i)).toMap)
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(reply))))
  }

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(60.seconds)

  "a create whose client does not read" should {
    "keep the saved source, drop the connection at the send deadline, and return the rows pool to full" in {
      val connectorId = await(
        connectorRepo.create(ownerId = UserId(userId), name = s"hold-conn-${UUID.randomUUID()}", kind = "rest_api", baseUrl = RestSuccessUrl,
          config = """{"authType":"none"}""", credentialPlaintext = "", credentialName = "cred")
      ).id.value
      val name    = s"slow-client-${UUID.randomUUID()}"
      val payload = s"""{"name":"$name","type":"rest_api","config":{"connectorId":"$connectorId"}}"""
      val before  = dataSourceCount()
      val binding = Await.result(Http()(system).newServerAt("127.0.0.1", 0).bind(routes), 10.seconds)
      val socket  = new Socket()
      try {
        socket.setReceiveBufferSize(2048)
        socket.setSoTimeout(20000) // a server that never drops the client fails this spec instead of hanging it
        socket.connect(new InetSocketAddress("127.0.0.1", binding.localAddress.getPort))
        val body    = payload.getBytes(UTF_8)
        val headers = Seq(sessionCookie, csrfHeader).map(h => s"${h.name}: ${h.value}").mkString("\r\n")
        socket.getOutputStream.write(
          (s"POST /api/sources HTTP/1.1\r\nHost: x\r\n$headers\r\nContent-Type: application/json\r\nContent-Length: ${body.length}\r\n\r\n").getBytes(UTF_8) ++ body
        )
        socket.getOutputStream.flush()
        eventually(pool.inUse should be > SourceReadLimits.SourceRowsPoolBytes / 1000L) // the unit holds its charge while the response is unsent
        eventually(dataSourceCount() shouldBe before + 1) // saved before the response is written
        eventually(pool.inUse shouldBe 0L) // the deadline ended the connection and the unit closed
        val read = try socket.getInputStream.readAllBytes().length catch { case _: java.net.SocketException => 0 }
        withClue(s"the whole response ($read bytes) reached a client that never read: ")(read should be < 20000000)
      } finally { socket.close(); Await.result(binding.unbind(), 10.seconds) }
      dataSourceCount() shouldBe before + 1 // the drop did not roll the source back
      pool.inUse shouldBe 0L
    }
  }
}
