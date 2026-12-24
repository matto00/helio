package com.helio.api.routes.patchsets

import com.helio.api.routes.pipelines.PipelineApplyProposalSpecBase
import com.helio.domain.connectors.{PrincipalSlots, SchemaUnits, WeightedReadPool}
import com.helio.domain.engine.SchemaReadLimits
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.testkit.RouteTestTimeout
import org.scalatest.concurrent.Eventually
import org.scalatest.time.{Millis, Seconds, Span}
import slick.jdbc.PostgresProfile.api._
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import scala.concurrent.duration._

/** HEL-2239 D7: the patch-set preview, apply and undo routes hold the request's unit until the response, which carries the column lists, is marshalled, so
 *  two wide sets never build their bodies at once. `schemaHold` closes its unit only once the route has produced the marshalled response; `SchemaUnits
 *  .scoped` closes it when the service's future completes, before. So the pool records how much each route gave back from inside that directive: all of the
 *  set's charge, or (given back anywhere earlier) none of it. */
class PatchSetUnitHoldSpec extends PipelineApplyProposalSpecBase with Eventually {

  override protected val userId = "00000000-0000-0000-0000-00000000239b"

  private val releasedByHold = new AtomicLong(0L)

  private object pool extends WeightedReadPool(64L * 1024L * 1024L) {
    override def release(weight: Long): Unit = {
      if (Thread.currentThread.getStackTrace.exists(_.getClassName.startsWith("com.helio.api.routes.SchemaHold"))) releasedByHold.addAndGet(weight)
      super.release(weight)
    }
  }

  override protected def schemaUnits: SchemaUnits = new SchemaUnits(pool, new PrincipalSlots(1000))

  override implicit val patienceConfig: PatienceConfig = PatienceConfig(Span(30, Seconds), Span(100, Millis))

  private implicit val routeTimeout: RouteTestTimeout = RouteTestTimeout(60.seconds)

  private val Columns = 25000
  /** What the response still carries: the JSON copy. The parsed list's share went back once the copy was built. */
  private val Charge  = SchemaReadLimits.stateCopyBytes(Columns, 16L * Columns)

  /** The body of a successful request, after checking the route's unit gave the whole charge back and nothing is left held. */
  private def held(path: String, body: String): JsObject = {
    releasedByHold.set(0L)
    val answer = Post(path, json(body)).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      withClue(responseAs[String].take(300))(status shouldBe StatusCodes.OK)
      responseAs[String].parseJson.asJsObject
    }
    eventually(pool.inUse shouldBe 0L)
    withClue(s"bytes the route's unit gave back after marshalling, of a charge of $Charge: ")(releasedByHold.get should be >= Charge)
    answer
  }

  private var source = ""

  override def beforeAll(): Unit = {
    super.beforeAll()
    source = UUID.randomUUID().toString
    await(systemDb.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
             VALUES ($source, 'hold-wide', 'csv', '{"path":"w.csv"}'::jsonb, $userId::uuid, now(), now(),
                     (SELECT jsonb_agg(jsonb_build_object('name', 'sleeper_f' || lpad(i::text, 7, '0'), 'type', 'integer') ORDER BY i)
                        FROM generate_series(1, $Columns) AS g(i)))"""
    ))
    ()
  }

  private def rename(to: String) = s"""{"edits":[{"target":{"kind":"dataSource","id":"$source"},"op":"update","patch":{"name":"$to"}}]}"""

  "a patch-set request over a wide source" should {
    "hold its unit until a preview is marshalled" in {
      held("/api/patch-sets/preview", rename("hold-previewed"))
    }

    "hold its unit until an apply is marshalled" in {
      held("/api/patch-sets/apply", rename("hold-applied"))
    }

    "hold its unit until an undo is marshalled" in {
      val applicationId = Post("/api/patch-sets/apply", json(rename("hold-to-undo"))).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
        responseAs[String].parseJson.asJsObject.fields("applicationId").convertTo[String]
      }
      held(s"/api/patch-sets/$applicationId/undo", "{}")
    }
  }
}
