package com.helio.api.routes.pipelines

import com.helio.domain.connectors.SourceRowsPool
import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}

import scala.concurrent.duration._

/** HEL-2215 task 3.5 (b), D3d, C3: the pipeline run INSIDE a proposal apply takes its rows-pool group claim without waiting, while the request's schema
 *  unit holds capacity. The schema unit and the run engine use the same pool (`SourceRowsPool.shared`, held down here to a small free part). A run whose
 *  rows fit the free part succeeds; one that does not is refused busy AT ONCE and rolled back. A variant whose run claim waits (the request's 10 s
 *  budget) refuses it only after the wait (mutation: red-evidence/stage6-runclaim-mutation-*). */
class SchemaUnitRunClaimRouteSpec extends PipelineApplyProposalSpecBase with Eventually {

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(15, Seconds), Span(50, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(60.seconds)

  private val RowCap = 2000
  private val RunClaim = SourceReadLimits.restClaimBytes(RowCap)

  private def proposal(name: String): String =
    s"""{"pipelineName":"$name","roots":[{"type":"rest_api","name":"$name root","config":{"url":"$RestSuccessUrl","rowCap":$RowCap}}],"steps":[],"outputs":[{"kind":"table","name":"$name out"}]}"""

  /** Leaves exactly `free` bytes of the shared rows pool free for `f`, then gives the held part back. */
  private def withFree[A](free: Long)(f: => A): A = {
    val pool = SourceRowsPool.shared
    val held = pool.capacity - free - pool.inUse
    pool.tryGrow(held) shouldBe true
    try f finally pool.release(held)
  }

  "a proposal apply whose run starts inside the request" should {
    "succeed when the run's claim fits what the schema unit left free" in {
      val before = SourceRowsPool.shared.inUse
      withFree(SchemaReadLimits.SchemaClaimBytes + RunClaim + (4L << 20)) {
        apply(proposal("RunClaim fits")) ~> routes ~> check { withClue(responseAs[String])(status shouldBe StatusCodes.Created) }
      }
      eventually(SourceRowsPool.shared.inUse shouldBe before)
    }

    "refuse a run that does not fit at once, with nothing left created, instead of waiting for capacity the request itself holds" in {
      val pipelines = pipelineCount()
      val sources   = dataSourceCount()
      val before    = SourceRowsPool.shared.inUse
      withFree(SchemaReadLimits.SchemaClaimBytes + RunClaim / 2) {
        val started = System.nanoTime()
        apply(proposal("RunClaim busy")) ~> routes ~> check {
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
      pipelineCount() shouldBe pipelines
      dataSourceCount() shouldBe sources
      eventually(SourceRowsPool.shared.inUse shouldBe before)
    }
  }
}
