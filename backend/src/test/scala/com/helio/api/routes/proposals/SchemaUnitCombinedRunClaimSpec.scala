package com.helio.api.routes.proposals

import com.helio.domain.connectors.{RestApiConnectorDriver, SourceRowsPool}
import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import spray.json._

import scala.concurrent.Future
import scala.concurrent.duration._

/** HEL-2215 task 3.5 (b), D3d, C3: the run inside a combined apply takes its rows-pool claim without waiting while the schema unit holds capacity
 *  (the unit and the run engine share `SourceRowsPool.shared`, held down to a small free part). See `SchemaUnitRunClaimRouteSpec`. */
class SchemaUnitCombinedRunClaimSpec extends CombinedApplyProposalSpecBase with Eventually {

  private implicit val claimSystem: ActorSystem[Nothing] = system.toTyped

  override protected def restDriver: RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(JsArray(JsObject("name" -> JsString("alice"), "score" -> JsNumber(1)))))))

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(15, Seconds), Span(50, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(60.seconds)

  private val RowCap   = 2000
  private val RunClaim = SourceReadLimits.restClaimBytes(RowCap)

  private def combined(name: String): String =
    s"""{"pipeline":{"pipelineName":"$name","roots":[{"type":"rest_api","name":"$name root","config":{"url":"https://rest.test/ok","rowCap":$RowCap}}],
       |"steps":[],"outputs":[{"kind":"table","name":"$name out"}]},
       |"dashboard":{"dashboardName":"$name board","panels":[]}}""".stripMargin

  private def withFree[A](free: Long)(f: => A): A = {
    val pool = SourceRowsPool.shared
    val held = pool.capacity - free - pool.inUse
    pool.tryGrow(held) shouldBe true
    try f finally pool.release(held)
  }

  "a combined apply whose run starts inside the request" should {
    "succeed when the run's claim fits what the schema unit left free" in {
      withFree(SchemaReadLimits.SchemaClaimBytes + RunClaim + (4L << 20)) {
        apply(combined("CombinedRun fits")) ~> routes ~> check { withClue(responseAs[String])(status shouldBe StatusCodes.Created) }
      }
    }

    "refuse a run that does not fit at once, with nothing left created, instead of waiting for capacity the request itself holds" in {
      val before = allCounts()
      withFree(SchemaReadLimits.SchemaClaimBytes + RunClaim / 2) {
        val started = System.nanoTime()
        apply(combined("CombinedRun busy")) ~> routes ~> check {
          val elapsed = (System.nanoTime() - started).nanos
          withClue(responseAs[String]) {
            status should not be StatusCodes.Created
            responseAs[String] should include(SourceReadLimits.SourceRowsBusyMessage)
          }
          withClue(s"refused after $elapsed (a waiting run claim takes the request's ${SourceReadLimits.SourceRowsRequestWaitSeconds} s budget): ")(
            elapsed should be < 4.seconds
          )
        }
      }
      allCounts() shouldBe before
    }
  }
}
