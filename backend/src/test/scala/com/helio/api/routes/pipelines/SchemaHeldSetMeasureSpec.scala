package com.helio.api.routes.pipelines

import com.helio.domain.connectors.{RestApiConnectorDriver, SchemaUnits}
import com.helio.domain.engine.SchemaReadLimits
import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.testsupport.RecordingRowsPool
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.util.ByteString
import spray.json._

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Paths, StandardOpenOption}
import java.util.UUID
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}

/** HEL-2215 task 3.5/1.2 follow-up (held set): the live heap a Sleeper-sized response HOLDS while the unit is still charged (the response is built and
 *  not yet read), measured through the real routes on the real Sleeper dictionary with the task 1.2 method (stable heap minus the heap before the
 *  request), against `heldBytes`. Env-gated like the other measurement harnesses: HELIO_SLEEPER_PATH (the reply) and HELIO_HELD_EVIDENCE_PATH (the
 *  evidence file, appended by the runner). Never part of a green `testFull` (it cancels). */
class SchemaHeldSetMeasureSpec extends PipelineApplyProposalSpecBase {

  private implicit val measureSystem: ActorSystem[Nothing] = system.toTyped

  private val sleeperPath = sys.env.get("HELIO_SLEEPER_PATH")
  private val evidence    = sys.env.get("HELIO_HELD_EVIDENCE_PATH")
  private val pool        = new RecordingRowsPool()

  override protected def schemaUnits: SchemaUnits = pool.units()
  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver = {
    val reply: JsValue = sleeperPath.fold[JsValue](JsArray())(p => new String(Files.readAllBytes(Paths.get(p)), UTF_8).parseJson)
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(reply))))
  }

  private def line(s: String): Unit = {
    println(s)
    evidence.foreach(p => Files.write(Paths.get(p), (s + "\n").getBytes(UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND))
  }

  private def stable(): Long = {
    var i = 0
    while (i < 4) { System.gc(); Thread.sleep(150); i += 1 }
    val r = Runtime.getRuntime
    r.totalMemory - r.freeMemory
  }
  private def mib(b: Long): Double = b / 1048576.0

  /** Sends `request`, keeps the answered response unread (its entity is the stream the unit is held for) and reports the live heap it adds. */
  private def measureHeld(label: String, request: HttpRequest): Unit = {
    val before    = stable()
    val resp: HttpResponse = Await.result(Route.toFunction(routes)(measureSystem)(request), 10.minutes)
    val chargedMiB = mib(pool.inUse)
    val held      = stable() - before
    val columnsOk = resp.status.isSuccess()
    line(f"HELD $label status=${resp.status.intValue} heldLiveHeapMiB=${mib(held)}%.1f unitChargedMiB=$chargedMiB%.1f heldBytesSleeperMiB=${mib(SchemaReadLimits.heldBytes(656710, 10721855L))}%.1f ratio(charge/held)=${chargedMiB / math.max(0.1, mib(held))}%.2f")
    Await.result(resp.entity.dataBytes.runWith(Sink.ignore), 10.minutes)
    (columnsOk, pool.inUse) shouldBe ((true, 0L))
  }

  "the held set of a Sleeper-sized response" should {
    "be measured through the real create and apply routes" in {
      if (sleeperPath.isEmpty || evidence.isEmpty) cancel("set HELIO_SLEEPER_PATH and HELIO_HELD_EVIDENCE_PATH")
      line(s"== SchemaHeldSetMeasure maxHeap=${Runtime.getRuntime.maxMemory / 1048576} MiB java=${System.getProperty("java.version")}")
      val connectorId = await(
        connectorRepo.create(ownerId = UserId(userId), name = s"held-conn-${UUID.randomUUID()}", kind = "rest_api", baseUrl = RestSuccessUrl,
          config = """{"authType":"none"}""", credentialPlaintext = "", credentialName = "cred")
      ).id.value
      def authed(r: HttpRequest) = r.addHeader(sessionCookie).addHeader(csrfHeader)
      measureHeld("infer", authed(Post("/api/sources/infer", json(s"""{"url":"$RestSuccessUrl","method":"GET"}"""))))
      measureHeld("create", authed(Post("/api/sources", json(s"""{"name":"held-create","type":"rest_api","config":{"connectorId":"$connectorId"}}"""))))
      // The whole Sleeper dictionary is ONE row 18 MB wide as JSON: the run (after the dry run and the create, which this request charged) refuses it
      // with the pre-existing 2,000,000-character row limit, so no apply of it ever answers with a column list: its held set is the error body.
      pool.resetPeak()
      val applied = Await.result(Route.toFunction(routes)(measureSystem)(apply(s"""{"pipelineName":"Held apply","roots":[{"type":"rest_api","name":"Held root","config":{"url":"$RestSuccessUrl"}}],"steps":[],"outputs":[{"kind":"table","name":"Held out"}]}""")), 10.minutes)
      val body    = Await.result(applied.entity.dataBytes.runFold(ByteString.empty)(_ ++ _), 1.minute).utf8String
      line(s"APPLY Sleeper: status=${applied.status.intValue} body=${body.take(260)}")
      line(f"APPLY Sleeper: unitPeakMiB=${mib(pool.peak)}%.1f refusals=${pool.refusals} unitInUseAfterMiB=${mib(pool.inUse)}%.1f")
    }
  }
}
