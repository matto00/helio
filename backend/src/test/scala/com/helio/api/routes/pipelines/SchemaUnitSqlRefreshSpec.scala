package com.helio.api.routes.pipelines

import com.helio.domain.connectors.{SchemaUnits, SourceRowsPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.testsupport.RecordingRowsPool
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import spray.json._

import scala.concurrent.duration._

/** HEL-2215 task 3.5 (evaluation-1 CR2 (b)), spec scenario "A SQL refresh while the pool is momentarily full": `POST /api/sources/:id/refresh` on a SQL source
 *  opens no schema unit (the unit is lazy and only a REST inference opens it) and takes no schema claim: the injected pool is never charged, and the read's own
 *  waiting rows claim is granted after the pool frees, exactly as before this change (a unit-owned claim would have been refused at once, with no wait).
 *  Guard over existing behaviour, labelled so: it passes before and after the change; it fails against a variant that opens the unit for a SQL refresh. */
class SchemaUnitSqlRefreshSpec extends PipelineApplyProposalSpecBase with Eventually {

  private val pool = new RecordingRowsPool()

  override protected def schemaUnits: SchemaUnits = pool.units()

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(15, Seconds), Span(50, Millis))
  implicit val routeTimeout: RouteTestTimeout          = RouteTestTimeout(60.seconds)

  private def createSqlSource(name: String): String = {
    var id = ""
    val body =
      s"""{"name":"$name","type":"sql","config":{"dialect":"postgresql","host":"localhost","port":$sqlPort,"database":"postgres",
         |"user":"postgres","password":"postgres","query":"SELECT 1 AS one","tlsMode":"insecure"}}""".stripMargin
    Post("/api/sources", json(body)).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      withClue(responseAs[String])(status shouldBe StatusCodes.Created)
      id = responseAs[String].parseJson.asJsObject.fields("source").asJsObject.fields("id").convertTo[String]
    }
    id
  }

  "a SQL source refresh" should {
    "take no schema claim: the injected schema pool is never charged" in {
      val id = createSqlSource("sql-refresh-noclaim")
      pool.resetPeak()
      Post(s"/api/sources/$id/refresh").addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        withClue(responseAs[String])(status shouldBe StatusCodes.OK)
      }
      withClue("a schema unit was opened (and its up-front claim taken) for a SQL refresh: ")(pool.peak shouldBe 0L)
      pool.inUse shouldBe 0L
    }

    "wait for its own read claim while the shared rows pool is momentarily full, and be granted it once the pool frees (not refused at once)" in {
      val id     = createSqlSource("sql-refresh-waits")
      val shared = SourceRowsPool.shared
      val before = shared.inUse // the pool is shared by every suite of the JVM: another suite's still-open unit is not this test's to expect gone
      val held   = shared.capacity - before
      shared.tryGrow(held) shouldBe true
      val releaser = new Thread(() => { Thread.sleep(1500); shared.release(held) })
      val started  = System.nanoTime()
      releaser.start()
      try {
        Post(s"/api/sources/$id/refresh").addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
          val elapsed = (System.nanoTime() - started).nanos
          withClue(responseAs[String])(status shouldBe StatusCodes.OK)
          withClue(s"answered after $elapsed: a refresh whose claim does not wait would have been refused at once, with ${SourceReadLimits.SourceRowsBusyMessage}: ")(
            elapsed should be >= 1300.milliseconds
          )
        }
      } finally { releaser.join(); eventually(SourceRowsPool.shared.inUse shouldBe before) }
    }
  }
}
