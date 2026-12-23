package com.helio.api.routes.pipelines

import com.helio.domain.connectors.{RestApiConnectorDriver, SchemaUnits}
import com.helio.domain.engine.SchemaReadLimits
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

/** HEL-2215 task 3.5 (a), D3b: a phase whose schema is thrown away (the apply's dry run, the patch set's `resolveChecked`) gives its charge back when
 *  it ends, so an apply with a wide inline REST root needs the pool for ONE inference at a time. The request is sent on a pool limited to what one
 *  inference needs at its worst (from the fitted charges), and must succeed and leave it empty. A variant that holds the dry run's charge to the end
 *  needs a second held copy and is refused busy (mutation: red-evidence/stage6-phase-mutation-*). */
class SchemaUnitPhaseReleaseRouteSpec extends PipelineApplyProposalSpecBase with Eventually {

  private implicit val phaseSystem: ActorSystem[Nothing] = system.toTyped

  private val pool    = new RecordingRowsPool()
  private val Columns = 20000
  private val Slack   = 128L * 1024L

  override protected def schemaUnits: SchemaUnits = pool.units()
  override protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver = {
    val row = JsObject((0 until Columns).map(i => f"c$i%05d" -> JsNumber(i)).toMap)
    new RestApiConnectorDriver(Some(_ => Future.successful(Right(JsArray(row)))))
  }

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(15, Seconds), Span(50, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(60.seconds)

  private def proposal(name: String): String =
    s"""{"pipelineName":"$name","roots":[{"type":"rest_api","name":"$name root","config":{"url":"$RestSuccessUrl"}}],"steps":[],"outputs":[{"kind":"table","name":"$name out"}]}"""
  private def patchSet(name: String): String =
    s"""{"edits":[{"target":{"kind":"pipeline"},"op":"create","patch":{"name":"$name","roots":[{"type":"rest_api","name":"$name root","restConfig":{"url":"$RestSuccessUrl"}}],"steps":[],"outputs":[]}}]}"""

  /** What ONE inference of this root needs at its worst, from the fitted charges (not from the run under test): the held schema plus the save stage,
   *  beside the unit's up-front claim. A second held copy (a phase that is not released) needs [[Columns]] x 117 B + more on top. */
  private val chars    = Columns.toLong * 6L
  private val oneCopy  = SchemaReadLimits.heldBytes(Columns, chars) + SchemaReadLimits.saveBytes(Columns, chars) + SchemaReadLimits.SchemaClaimBytes + Slack
  private val twoCopies = oneCopy + SchemaReadLimits.heldBytes(Columns, chars)

  /** Sends `send` on a pool limited to one copy's worst stage: it must succeed and leave the pool empty. */
  private def succeedsOnOneCopy(what: String)(send: String => Unit): Unit = {
    oneCopy should be < twoCopies
    pool.limitTo(Some(oneCopy)); pool.resetPeak()
    try send(what) finally pool.limitTo(None)
    info(s"$what: peak ${pool.peak} B, one copy ${oneCopy} B, two copies $twoCopies B")
    withClue(s"$what: a charge was refused (a 2xx answer can hide it as a source's fetchError): ")(pool.refusals shouldBe 0)
    pool.peak should be > 0L
    pool.peak should be <= oneCopy
    eventually(pool.inUse shouldBe 0L)
  }

  "an apply with a wide inline REST root" should {
    "succeed on a pool with room for one inference at a time: the dry-run phase's charge is released (proposal apply)" in succeedsOnOneCopy("phase proposal") { name =>
      apply(proposal(name)) ~> routes ~> check { withClue(responseAs[String])(status shouldBe StatusCodes.Created) }
    }

    "succeed on a pool with room for one inference at a time: resolveChecked's charge is released (patch-set apply)" in succeedsOnOneCopy("phase patchset") { name =>
      Post("/api/patch-sets/apply", json(patchSet(name))).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.OK)
      }
    }
  }
}
