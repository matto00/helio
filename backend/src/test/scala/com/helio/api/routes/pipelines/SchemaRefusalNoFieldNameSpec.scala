package com.helio.api.routes.pipelines

import com.helio.domain.connectors.{RestApiConnectorDriver, SchemaUnits}
import com.helio.domain.engine.SchemaReadLimits
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.testsupport.{RecordingRowsPool, RootLogCapture}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.slf4j.LoggerFactory
import spray.json._

import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-2215 task 4.1: a refused wide reply (more than 750,000 columns, too wide for the pool, busy) quotes no field name. Each reply's columns carry a
 *  marker; the marker is in neither the response nor any line any logger wrote at any level (root capture, throwable messages included). The three
 *  refusals are the ones the ticket names. */
class SchemaRefusalNoFieldNameSpec extends PipelineApplyProposalSpecBase {

  private implicit val refusalSystem: ActorSystem[Nothing] = system.toTyped

  private val Marker = "zq9marker7"
  private val pool   = new RecordingRowsPool(64L << 20)

  @volatile private var columns = 0

  override protected def schemaUnits: SchemaUnits = pool.units()
  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver =
    new RestApiConnectorDriver(Some { _ =>
      Future.successful(Right(JsObject((0 until columns).map(i => s"${Marker}_$i" -> JsNumber(i)).toMap): JsValue))
    })

  implicit val routeTimeout: RouteTestTimeout = RouteTestTimeout(120.seconds)

  private def infer(count: Int): (String, Int, Vector[String]) = {
    columns = count
    val (out, logs) = RootLogCapture.during {
      Post("/api/sources/infer", json(s"""{"url":"$RestSuccessUrl","method":"GET"}""")).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        (responseAs[String], status.intValue)
      }
    }
    (out._1, out._2, logs)
  }

  private def assertNoMarker(what: String, body: String, logs: Vector[String]): Unit = {
    withClue(s"$what: the response quotes a field name: ")(body should not include Marker)
    withClue(s"$what: a log line quotes a field name: ")(logs.filter(_.contains(Marker)) shouldBe empty)
    info(s"$what: ${logs.size} log lines captured, none with the marker")
  }

  "the log capture" should {
    "see a marker a logger writes at any level, in the message or in a throwable's message (so its silence below means something)" in {
      val log      = LoggerFactory.getLogger("com.helio.some.other.category")
      val (_, got) = RootLogCapture.during {
        log.debug(s"debug $Marker")
        log.error("failed", new RuntimeException(s"cause $Marker"))
      }
      got.count(_.contains(Marker)) shouldBe 2
    }
  }

  "a refused wide reply" should {
    "quote no field name when it has more than 750,000 columns" in {
      val (body, status, logs) = infer(SchemaReadLimits.MaxReplyColumns + 1)
      status should (be >= 400 and be < 600)
      body should include(SchemaReadLimits.TooManyColumnsMessage)
      assertNoMarker("column cap", body, logs)
    }

    "quote no field name when the columns are too wide for the whole pool" in {
      val (body, status, logs) = infer(300000) // 64 MiB pool: the build charge is 90 MiB or more
      status should (be >= 400 and be < 600)
      body should include(SchemaReadLimits.TooWideMessage)
      assertNoMarker("too wide", body, logs)
    }

    "quote no field name when the pool has no room (busy)" in {
      pool.limitTo(Some(1L << 20))
      try {
        val (body, status, logs) = infer(50000)
        status shouldBe StatusCodes.ServiceUnavailable.intValue
        assertNoMarker("busy", body, logs)
      } finally pool.limitTo(None)
    }
  }
}
