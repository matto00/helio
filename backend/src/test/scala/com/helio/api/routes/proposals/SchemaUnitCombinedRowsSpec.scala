package com.helio.api.routes.proposals

import com.helio.domain.connectors.{RestApiConnectorDriver, SchemaUnits}
import com.helio.domain.engine.SchemaReadLimits
import com.helio.testsupport.RecordingRowsPool
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import spray.json._

import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-2215 task 3.5 (design D3a rows 6 and 11): the combined apply and combined validate routes charge the unit injected into `ApiRoutes`, not a
 *  fallback over the shared production pool (see `SchemaUnitRouteRowsSpec`). */
class SchemaUnitCombinedRowsSpec extends CombinedApplyProposalSpecBase with Eventually {

  private val pool = new RecordingRowsPool()

  private implicit val rowsSystem: ActorSystem[Nothing] = system.toTyped

  override protected def schemaUnits: SchemaUnits = pool.units()
  override protected def restDriver: RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(JsArray(JsObject("name" -> JsString("alice"), "score" -> JsNumber(1)))))))

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(10, Seconds), Span(50, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(30.seconds)

  private val combined =
    """{"pipeline":{"pipelineName":"Rows Combined","roots":[{"type":"rest_api","name":"Inline Combined","config":{"url":"https://rest.test/ok"}}],
      |"steps":[],"outputs":[{"kind":"table","name":"Combined Out"}]},
      |"dashboard":{"dashboardName":"Rows Combined Dashboard","panels":[]}}""".stripMargin

  private def chargedOwnPool(row: String)(send: => Unit): Unit = {
    pool.resetPeak()
    send
    withClue(s"$row: the injected pool was never charged, so another unit (the production fallback) served the route: ") {
      pool.peak should be >= SchemaReadLimits.SchemaClaimBytes
    }
    eventually(pool.inUse shouldBe 0L)
  }

  "the combined routes" should {
    "row 6, POST /api/proposals/apply, charge their own unit" in chargedOwnPool("row 6") {
      apply(combined) ~> routes ~> check { withClue(responseAs[String])(status shouldBe StatusCodes.Created) }
    }

    "row 11, POST /api/proposals/validate, charge their own unit" in chargedOwnPool("row 11") {
      Post("/api/proposals/validate", json(combined)).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.OK)
      }
    }
  }
}
