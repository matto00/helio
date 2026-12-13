package com.helio.api.routes.pipelines

import com.helio.services.ratelimit.RateLimitConfig
import com.helio.testsupport.{CountingDataSource, SharedPipelineSeeds => Seeds, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

/** HEL-2096 (AC3): the JDBC statements `GET /api/pipeline-schedules?include=shared` executes do not depend on how many
 *  pipelines are shared with the caller. `CountingDataSource` counts every `execute*` on the app pool and the
 *  privileged pool, `set_config` of each user/system context included; it does not see BEGIN/COMMIT or the pool's
 *  `SET ROLE` init statement. */
class PipelineScheduleSharedListStatementCountSpec extends TwoUserRlsApiFixture {

  override protected def rateLimitConfig: RateLimitConfig = RateLimitConfig(100000, 60)

  private val appCount  = new AtomicInteger(0)
  private val privCount = new AtomicInteger(0)

  override protected def wrapPool(role: Option[String], ds: DataSource): DataSource = role match {
    case Some("helio_app_test")   => CountingDataSource.wrap(ds, appCount)
    case Some("helio_privileged") => CountingDataSource.wrap(ds, privCount)
    case _                        => ds
  }

  private def seed(shared: Int): Unit = {
    await(privilegedDb.run(sqlu"TRUNCATE pipelines, data_sources, resource_permissions CASCADE"))
    (1 to shared).foreach { i =>
      val p = Seeds.pipeline(privilegedDb, userA, f"A shared $i%03d")
      Seeds.schedule(privilegedDb, p, Some("2030-01-01T09:00:00Z"))
      Seeds.grant(privilegedDb, p, Some(userB), "viewer")
    }
  }

  /** (app executes, privileged executes, item count) of ONE request after a warm-up request. */
  private def measure(user: String, query: String): (Int, Int, Int) = {
    def go(): Int = req(HttpMethods.GET, s"/api/pipeline-schedules$query", user) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("items").convertTo[Vector[JsValue]].size
    }
    go()
    appCount.set(0); privCount.set(0)
    val n = go()
    (appCount.get, privCount.get, n)
  }

  "GET /api/pipeline-schedules?include=shared" should {
    "execute the same number of statements for 1 and for 50 shared scheduled pipelines" in {
      seed(1)
      val defaultOne = measure(userB, "")
      val sharedOne  = measure(userB, "?include=shared")
      seed(50)
      val defaultMany = measure(userB, "")
      val sharedMany  = measure(userB, "?include=shared")
      // an owner with no grants at all still pays the access read in shared mode
      seed(0)
      val ownerNoGrantsDefault = measure(userA, "")
      val ownerNoGrantsShared  = measure(userA, "?include=shared")
      info(s"HEL-2096 statements (app, privileged, items): grantee default 1=$defaultOne, 50=$defaultMany; " +
        s"grantee shared 1=$sharedOne, 50=$sharedMany; owner with no grants default=$ownerNoGrantsDefault, shared=$ownerNoGrantsShared")
      sharedOne._3 shouldBe 1
      sharedMany._3 shouldBe 50
      (sharedMany._1, sharedMany._2) shouldBe ((sharedOne._1, sharedOne._2))
      (defaultMany._1, defaultMany._2) shouldBe ((defaultOne._1, defaultOne._2))
      // shared mode adds exactly one access read (app pool) and one privileged schedule read, each with its set_config
      sharedOne._1 should be > defaultOne._1
      sharedOne._2 should be > defaultOne._2
    }
  }
}
