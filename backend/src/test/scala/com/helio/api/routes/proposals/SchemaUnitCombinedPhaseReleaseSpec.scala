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

/** HEL-2215 task 3.5 (a), D3b: a combined apply with a wide inline REST root needs the pool for one inference at a time (the dry run's charge is
 *  released when the phase ends). Same method as `SchemaUnitPhaseReleaseRouteSpec`: the pool is limited to one copy's worst stage, from the fitted
 *  charges; a refused charge is counted because the apply would still answer 201 with a `fetchError` source. */
class SchemaUnitCombinedPhaseReleaseSpec extends CombinedApplyProposalSpecBase with Eventually {

  private implicit val phaseSystem: ActorSystem[Nothing] = system.toTyped

  private val pool    = new RecordingRowsPool()
  private val Columns = 20000
  private val chars   = Columns.toLong * 6L
  private val oneCopy = SchemaReadLimits.heldBytes(Columns, chars) + SchemaReadLimits.saveBytes(Columns, chars) + SchemaReadLimits.SchemaClaimBytes + (128L * 1024L)

  override protected def schemaUnits: SchemaUnits = pool.units()
  override protected def restDriver: RestApiConnectorDriver = {
    val row = JsObject((0 until Columns).map(i => f"c$i%05d" -> JsNumber(i)).toMap)
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(JsArray(row)))))
  }

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(15, Seconds), Span(50, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(60.seconds)

  private val combined =
    """{"pipeline":{"pipelineName":"Phase Combined","roots":[{"type":"rest_api","name":"Phase Combined root","config":{"url":"https://rest.test/ok"}}],
      |"steps":[],"outputs":[{"kind":"table","name":"Phase Combined Out"}]},
      |"dashboard":{"dashboardName":"Phase Combined Dashboard","panels":[]}}""".stripMargin

  "a combined apply with a wide inline REST root" should {
    "succeed on a pool with room for one inference at a time: the dry-run phase's charge is released" in {
      pool.limitTo(Some(oneCopy)); pool.resetPeak()
      try apply(combined) ~> routes ~> check { withClue(responseAs[String])(status shouldBe StatusCodes.Created) }
      finally pool.limitTo(None)
      withClue("a charge was refused (a 2xx answer can hide it as a source's fetchError): ")(pool.refusals shouldBe 0)
      pool.peak should be > 0L
      pool.peak should be <= oneCopy
      eventually(pool.inUse shouldBe 0L)
    }
  }
}
