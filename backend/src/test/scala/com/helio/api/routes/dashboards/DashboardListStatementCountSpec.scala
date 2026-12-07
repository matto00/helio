package com.helio.api.routes.dashboards

import com.helio.testsupport.{CountingDataSource, OutputHistoryFixtures, TwoUserRlsApiFixture}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, StatusCodes}
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource

/** HEL-2002 (AC3): the JDBC statements one `GET /api/dashboards` executes do not grow with the page size, so the
 *  `hasPipelineFedPanels` flag stays a bounded, page-wide cost.
 *
 *  The counter (`CountingDataSource`) counts every JDBC `execute*` call on the app pool (`helio_app_test`) and the
 *  privileged pool, including the `set_config` statements a user/system context issues. It does NOT see the
 *  transaction BEGIN/COMMIT a context wrapper issues through connection autocommit toggling, nor the pool's own
 *  `SET ROLE` init statement: it is a statement-execution count, not a round-trip count. */
class DashboardListStatementCountSpec extends TwoUserRlsApiFixture with OutputHistoryFixtures {

  private val appCount  = new AtomicInteger(0)
  private val privCount = new AtomicInteger(0)

  override protected def seedDb: JdbcBackend.Database = privilegedDb

  override protected def wrapPool(role: Option[String], ds: DataSource): DataSource = role match {
    case Some("helio_app_test")   => CountingDataSource.wrap(ds, appCount)
    case Some("helio_privileged") => CountingDataSource.wrap(ds, privCount)
    case _                        => ds
  }

  private def reset(): Unit =
    await(privilegedDb.run(sqlu"TRUNCATE dashboards, pipelines, data_sources, resource_permissions CASCADE"))

  private def seedOutputPanel(dashboardId: String, owner: String, outputId: String): Unit = {
    val id = UUID.randomUUID().toString
    await(privilegedDb.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, owner_id)
             VALUES ($id, $dashboardId, 'P', $owner, now(), now(),
                     '{"background":"transparent","color":"inherit","transparency":0.0}', 'output', $outputId, $owner::uuid)"""
    ))
  }

  private def grant(dashboardId: String, grantee: String, role: String): Unit =
    await(privilegedDb.run(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('dashboard', $dashboardId, $grantee::uuid, $role, now())"""
    ))

  /** `n` pipeline-fed dashboards owned by A, each shared to B as a viewer. */
  private def seed(n: Int): Unit = {
    reset()
    val (_, out) = seedPipelineWithOutput(userA)
    (1 to n).foreach { i =>
      val d = seedDashboard(userA, s"D$i")
      seedOutputPanel(d, userA, out)
      grant(d, userB, "viewer")
    }
  }

  /** (app executes, privileged executes) of ONE request, after a warm-up request. */
  private def measure(user: String, query: String): (Int, Int) = {
    def go(): Unit = req(HttpMethods.GET, s"/api/dashboards$query", user) ~> routes ~> check { status shouldBe StatusCodes.OK }
    go()
    appCount.set(0); privCount.set(0)
    go()
    (appCount.get, privCount.get)
  }

  "GET /api/dashboards" should {
    "execute the same number of statements for 2 and for 30 dashboards (owner list and shared list)" in {
      seed(2)
      val ownerSmall  = measure(userA, "")
      val sharedSmall = measure(userB, "?include=shared")
      seed(30)
      val ownerLarge  = measure(userA, "")
      val sharedLarge = measure(userB, "?include=shared")
      info(s"HEL-2002 statements (app, privileged): owner list 2 dashboards=$ownerSmall, 30=$ownerLarge; " +
        s"shared list 2 dashboards=$sharedSmall, 30=$sharedLarge")
      ownerLarge shouldBe ownerSmall
      sharedLarge shouldBe sharedSmall
    }
  }
}
