package com.helio.api.routes.assistant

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

/** HEL-2215 task 3.5 (D3a row 15, D3b): the assistant's proposal apply opens ITS OWN unit (the pool injected into `ApiRoutes`, not the production
 *  fallback), and a pipeline proposal with a wide inline REST root needs the pool for one inference at a time: its `checkStale`/dry-run phase gives its
 *  charge back before the write (red against a variant that holds the phase: red-evidence/stage6-assistant-*). */
class SchemaUnitAssistantRowsSpec extends AssistantProposalOutcomeSpecBase with Eventually {

  private implicit val assistantSystem: ActorSystem[Nothing] = system.toTyped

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

  private def restPipeline(name: String): String =
    s"""{"pipelineName":"$name","roots":[{"type":"rest_api","name":"$name root","config":{"url":"https://rest.test/ok"}}],"steps":[],"outputs":[{"kind":"table","name":"$name out"}]}"""

  "an assistant pipeline-proposal apply with a wide inline REST root" should {
    "row 15: charge its own unit, on a pool with room for one inference at a time (the phase's charge is released), and leave it empty" in {
      val conv = newConversation()
      seedProposal(conv, "tu_rest_pipe", "propose_pipeline", restPipeline("Assistant Rest Pipe"))
      pool.limitTo(Some(oneCopy)); pool.resetPeak()
      try applyReq(conv, "tu_rest_pipe", s"""{"proposal":${restPipeline("Assistant Rest Pipe")}}""") ~> routes ~> check {
        withClue(responseAs[String]) {
          status shouldBe StatusCodes.OK
          responseAs[String].parseJson.asJsObject.fields("outcome").asJsObject.fields("status") shouldBe JsString("applied")
        }
      } finally pool.limitTo(None)
      withClue("a charge was refused (the outcome could still read applied with a fetchError source): ")(pool.refusals shouldBe 0)
      withClue("the injected pool was never charged, so the production fallback served the route: ")(pool.peak should be >= SchemaReadLimits.SchemaClaimBytes)
      pool.peak should be <= oneCopy
      eventually(pool.inUse shouldBe 0L)
    }
  }
}
