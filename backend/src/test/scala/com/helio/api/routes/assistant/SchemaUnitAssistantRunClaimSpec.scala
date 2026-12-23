package com.helio.api.routes.assistant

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

/** HEL-2215 task 3.5 (b), D3d, C3: the run inside an assistant pipeline-proposal apply takes its rows-pool claim without waiting while the schema unit
 *  holds capacity (unit and run engine share `SourceRowsPool.shared`, held down to a small free part). See `SchemaUnitRunClaimRouteSpec`; the
 *  assistant records a `failed` outcome for the refused run, which names the busy refusal, and creates nothing. */
class SchemaUnitAssistantRunClaimSpec extends AssistantProposalOutcomeSpecBase with Eventually {

  private implicit val claimSystem: ActorSystem[Nothing] = system.toTyped

  override protected def restDriver: RestApiConnectorDriver =
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(JsArray(JsObject("name" -> JsString("alice"), "score" -> JsNumber(1)))))))

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(15, Seconds), Span(50, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(60.seconds)

  private val RowCap   = 2000
  private val RunClaim = SourceReadLimits.restClaimBytes(RowCap)

  private def pipeline(name: String): String =
    s"""{"pipelineName":"$name","roots":[{"type":"rest_api","name":"$name root","config":{"url":"https://rest.test/ok","rowCap":$RowCap}}],"steps":[],"outputs":[{"kind":"table","name":"$name out"}]}"""

  private def withFree[A](free: Long)(f: => A): A = {
    val pool = SourceRowsPool.shared
    val held = pool.capacity - free - pool.inUse
    pool.tryGrow(held) shouldBe true
    try f finally pool.release(held)
  }

  "an assistant pipeline apply whose run starts inside the request" should {
    "succeed when the run's claim fits what the schema unit left free" in {
      val conv = newConversation()
      seedProposal(conv, "tu_run_fits", "propose_pipeline", pipeline("AsstRun fits"))
      withFree(SchemaReadLimits.SchemaClaimBytes + RunClaim + (4L << 20)) {
        applyReq(conv, "tu_run_fits", s"""{"proposal":${pipeline("AsstRun fits")}}""") ~> routes ~> check {
          withClue(responseAs[String]) {
            status shouldBe StatusCodes.OK
            responseAs[String].parseJson.asJsObject.fields("outcome").asJsObject.fields("status") shouldBe JsString("applied")
          }
        }
      }
    }

    "refuse a run that does not fit at once, creating nothing, instead of waiting for capacity the request itself holds" in {
      val conv   = newConversation()
      seedProposal(conv, "tu_run_busy", "propose_pipeline", pipeline("AsstRun busy"))
      val before = counts()
      withFree(SchemaReadLimits.SchemaClaimBytes + RunClaim / 2) {
        val started = System.nanoTime()
        applyReq(conv, "tu_run_busy", s"""{"proposal":${pipeline("AsstRun busy")}}""") ~> routes ~> check {
          val elapsed = (System.nanoTime() - started).nanos
          withClue(responseAs[String])(responseAs[String] should not include "\"status\":\"applied\"")
          withClue(s"refused after $elapsed (a waiting run claim takes the request's ${SourceReadLimits.SourceRowsRequestWaitSeconds} s budget): ")(
            elapsed should be < 4.seconds
          )
        }
      }
      counts() shouldBe before
    }
  }

  /** evaluation-1 CR2 (a): the assistant COMBINED apply (`propose_combined`) starts the same in-request run. */
  private def combined(name: String): String =
    s"""{"pipeline":${pipeline(name)},"dashboard":{"dashboardName":"$name board","panels":[]}}"""

  "an assistant combined apply whose run starts inside the request" should {
    "succeed when the run's claim fits what the schema unit left free" in {
      val conv = newConversation()
      seedProposal(conv, "tu_comb_fits", "propose_combined", combined("AsstComb fits"))
      withFree(SchemaReadLimits.SchemaClaimBytes + RunClaim + (4L << 20)) {
        applyReq(conv, "tu_comb_fits", s"""{"proposal":${combined("AsstComb fits")}}""") ~> routes ~> check {
          withClue(responseAs[String]) {
            status shouldBe StatusCodes.OK
            responseAs[String].parseJson.asJsObject.fields("outcome").asJsObject.fields("status") shouldBe JsString("applied")
          }
        }
      }
    }

    "refuse a run that does not fit at once, creating nothing, instead of waiting for capacity the request itself holds" in {
      val conv   = newConversation()
      seedProposal(conv, "tu_comb_busy", "propose_combined", combined("AsstComb busy"))
      val before = counts()
      withFree(SchemaReadLimits.SchemaClaimBytes + RunClaim / 2) {
        val started = System.nanoTime()
        applyReq(conv, "tu_comb_busy", s"""{"proposal":${combined("AsstComb busy")}}""") ~> routes ~> check {
          val elapsed = (System.nanoTime() - started).nanos
          withClue(responseAs[String])(responseAs[String] should not include "\"status\":\"applied\"")
          withClue(s"refused after $elapsed (a waiting run claim takes the request's ${SourceReadLimits.SourceRowsRequestWaitSeconds} s budget): ")(
            elapsed should be < 4.seconds
          )
        }
      }
      counts() shouldBe before
    }
  }
}
