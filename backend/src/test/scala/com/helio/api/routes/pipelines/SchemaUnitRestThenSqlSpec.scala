package com.helio.api.routes.pipelines

import ch.qos.logback.classic.Level
import com.helio.domain.connectors.SourceRowsPool
import com.helio.domain.engine.{SchemaReadLimits, SourceReadLimits}
import com.helio.testsupport.RootLogCapture
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}

import scala.concurrent.duration._

/** HEL-2215 task 3.5, C3, D3c: a request whose first root is REST and whose second is SQL opens the schema unit at the REST inference; the SQL root's
 *  rows claim then comes from the unit and never waits. Held down to a free part that cannot take the SQL claim, both a work-scoped route
 *  (validate-proposal) and a response-held route (apply-proposal) have the SQL read refused ("the per-instance rows pool is full", logged by the SQL
 *  driver) AT ONCE instead of after the SQL read's 10 s budget. (Both answer 2xx: a source whose schema fetch fails is still created, with its
 *  fetch error, so the refusal is read from the SQL driver's log line and the elapsed time.) A variant whose SQL claim is today's waiting one (the unit
 *  not consulted) answers only after the wait (mutation: red-evidence/stage6-restsql-mutation-*). */
class SchemaUnitRestThenSqlSpec extends PipelineApplyProposalSpecBase with Eventually {

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(15, Seconds), Span(50, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(60.seconds)

  private def proposal(name: String): String =
    s"""{"pipelineName":"$name","roots":[
       |{"type":"rest_api","name":"$name rest","config":{"url":"$RestSuccessUrl"}},
       |{"type":"sql","name":"$name sql","config":{"dialect":"postgresql","host":"localhost","port":$sqlPort,"database":"postgres",
       |"user":"postgres","password":"postgres","query":"SELECT 1 AS one","tlsMode":"insecure"}}],
       |"steps":[],"outputs":[]}""".stripMargin

  private def withFree[A](free: Long)(f: => A): A = {
    val pool = SourceRowsPool.shared
    val held = pool.capacity - free - pool.inUse
    pool.tryGrow(held) shouldBe true
    try f finally pool.release(held)
  }

  /** Sends through `send` on a pool with no room for the SQL root and reports how long it took and what was logged. */
  private def underFullPool(send: => Unit): (FiniteDuration, Vector[String]) =
    withFree(SchemaReadLimits.SchemaClaimBytes + (64L << 10)) {
      val started = System.nanoTime()
      val (_, logs) = RootLogCapture.during(send, Level.WARN)
      ((System.nanoTime() - started).nanos, logs)
    }

  private def assertRefusedAtOnce(what: String, elapsed: FiniteDuration, logs: Vector[String]): Unit = {
    withClue(s"$what: the SQL read was not refused by the full pool (log: ${logs.take(3)}): ")(logs.exists(_.contains("rows pool is full")) shouldBe true)
    withClue(s"$what answered after $elapsed (a SQL root that waits takes the read's ${SourceReadLimits.SourceRowsRequestWaitSeconds} s budget): ")(
      elapsed should be < 4.seconds
    )
  }

  "a REST root followed by a SQL root" should {
    "not make the SQL root wait on a work-scoped route (validate-proposal)" in {
      val before = SourceRowsPool.shared.inUse
      val (elapsed, logs) = underFullPool {
        Post("/api/pipelines/validate-proposal", json(proposal("RestSql validate"))).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
          responseAs[String]; ()
        }
      }
      assertRefusedAtOnce("validate-proposal", elapsed, logs)
      eventually(SourceRowsPool.shared.inUse shouldBe before)
    }

    "not make the SQL root wait on a response-held route (apply-proposal)" in {
      val before = SourceRowsPool.shared.inUse
      val (elapsed, logs) = underFullPool {
        apply(proposal("RestSql apply")) ~> routes ~> check { responseAs[String]; () }
      }
      assertRefusedAtOnce("apply-proposal", elapsed, logs)
      eventually(SourceRowsPool.shared.inUse shouldBe before)
    }
  }
}
