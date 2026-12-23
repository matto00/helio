package com.helio.api.routes.pipelines

import com.helio.domain.connectors.{RestApiConnectorDriver, SchemaUnits}
import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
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

/** HEL-2215 task 5.6 (a), C4: a Sleeper-SIZED reply (656,710 columns of 16 characters, the real dictionary's column count and close to its 10.7 million name characters, as one flat object)
 *  through the real `POST /api/pipelines/apply-proposal` route, on an EMPTY injected rows pool of the real size (352 MiB). The dry run, the create and
 *  the save are admitted: no charge is refused and the unit never takes more than the pool. The run that follows is refused by the pre-existing
 *  2,000,000-character row limit (a dictionary is one row 18 MB wide as JSON), which is a 422 and not the busy refusal, and nothing is created. */
class SchemaUnitSleeperApplyRouteSpec extends PipelineApplyProposalSpecBase with Eventually {

  private implicit val sleeperSystem: ActorSystem[Nothing] = system.toTyped

  private val pool = new RecordingRowsPool(SourceReadLimits.SourceRowsPoolBytes)

  override protected def schemaUnits: SchemaUnits = pool.units()
  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver = {
    val reply: JsValue = JsObject((0 until 656710).map(i => f"sleeper_f$i%07d" -> JsNumber(i)).toMap)
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(reply))))
  }

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(60, Seconds), Span(100, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(240.seconds)

  "a Sleeper-sized apply on an empty pool of the real size" should {
    "pass its dry run, create and save, charge only its own unit, and answer the run's row-width refusal, not busy" in {
      val pipelines = pipelineCount()
      val sources   = dataSourceCount()
      pool.resetPeak()
      apply(s"""{"pipelineName":"Sleeper sized","roots":[{"type":"rest_api","name":"Sleeper root","config":{"url":"$RestSuccessUrl"}}],"steps":[],"outputs":[{"kind":"table","name":"Sleeper out"}]}""") ~> routes ~> check {
        info(s"status ${status.intValue}, unit peak ${pool.peak / 1048576} MiB of ${pool.capacity / 1048576} MiB, refusals ${pool.refusals}")
        status shouldBe StatusCodes.UnprocessableEntity
        responseAs[String] should include("more than 2000000")
        responseAs[String] should not include SourceReadLimits.SourceRowsBusyMessage
      }
      pool.refusals shouldBe 0
      pool.peak should be > SchemaReadLimits.heldBytes(600000, 10000000L) // the wide inference really was charged here
      pool.peak should be <= pool.capacity
      eventually(pool.inUse shouldBe 0L)
      pipelineCount() shouldBe pipelines
      dataSourceCount() shouldBe sources
    }
  }
}
