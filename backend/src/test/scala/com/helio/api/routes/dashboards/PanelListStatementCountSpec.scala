package com.helio.api.routes.dashboards

import com.helio.api.JsonProtocols
import com.helio.testkit.HelioRouteTest
import com.helio.testsupport.{CountingDataSource, Observed, OutputHistoryApiHarness, StatementLog}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.sql.DataSource
import scala.concurrent.ExecutionContext

/** HEL-2048 GUARD (labelled as such: green on the base commit by construction, red only by mutation).
 *
 *  Serving `outputKind` on the panel list must cost no extra SQL statement, however many Output panels the dashboard has.
 *  This counts every JDBC execute of ONE `GET /api/dashboards/:id/panels` read of a dashboard with 12 live Output panels
 *  (mixed kinds, some with controls) on BOTH pools (the standing statement runs under `withSystemContext`, on the
 *  privileged pool), after a warm-up read, as an anonymous public viewer. It asserts that
 *   - the HEL-1863 standing statement is identified by its SQL TEXT (an `outputs` select carrying the standing predicate's
 *     `resource_permissions` check), never by its column label, which moves from `outputs(id)` to `outputs(id,kind)`, and
 *     it runs EXACTLY once;
 *   - the total on each pool is pinned with `==` to the count measured on the base commit (dd7ea5b03).
 *  Measured on the base commit: app=0 priv=34 (the per-panel `outputs(row)`/`pipelines(row)` reads of
 *  `resolveDataAsOf` and `resolveOrphanedControlIds` are the existing N+1; this change neither adds nor removes one).
 *  The head count is recorded in the change's evidence (it must equal this).
 *  Failability is proven by mutation (a second batched `SELECT o.kind ...`, and a per-panel kind read), recorded in the
 *  change's evidence. */
class PanelListStatementCountSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with OutputHistoryApiHarness {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  override protected def harnessEc: ExecutionContext     = typedSystem.executionContext

  private val appCount  = new AtomicInteger(0)
  private val privCount = new AtomicInteger(0)
  private val log       = new StatementLog
  override protected def wrapApp(ds: DataSource): DataSource        = CountingDataSource.wrap(ds, appCount, log, "app")
  override protected def wrapPrivileged(ds: DataSource): DataSource = CountingDataSource.wrap(ds, privCount, log, "priv")

  private var ownerId: String = _
  override def beforeAll(): Unit = { super.beforeAll(); startHarness(); ownerId = seedUser() }
  override def afterAll(): Unit  = { stopHarness(); super.afterAll() }

  /** The counts measured on the base commit for the dashboard seeded below (see the class comment). */
  private val BaseAppStatements  = 0
  private val BasePrivStatements = 34

  private val Kinds = Vector("table", "metric", "chart", "collection", "timeline", "markdown", "insight")

  private def seedDashboardWithOutputPanels(n: Int): String = {
    val dashId = UUID.randomUUID().toString
    awaitDb(db.run(DBIO.seq(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($dashId, 'Many', $ownerId, now(), now(),
                       '{"background":"transparent","gridBackground":"transparent"}',
                       '{"lg":[],"md":[],"sm":[],"xs":[]}', ${ownerId}::uuid)""",
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('dashboard', $dashId, NULL, 'viewer', now())"""
    )))
    (0 until n).foreach { i =>
      val (_, oid) = seedPipelineWithOutput(ownerId, Kinds(i % Kinds.size))
      val panelId  = UUID.randomUUID().toString
      val controls = if (i % 3 == 0) """[{"id":"c1","kind":"dropdown","column":"team","label":"Team"}]""" else "[]"
      awaitDb(db.run(
        sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, output_controls, owner_id)
                 VALUES ($panelId, $dashId, ${s"P$i"}, $ownerId, now(), now(),
                         '{"background":"transparent","color":"inherit","transparency":0.0}',
                         'output', $oid, $controls::jsonb, ${ownerId}::uuid)"""
      ))
    }
    dashId
  }

  private def normalised(o: Observed): String = o.sql.replaceAll("\\s+", " ").toLowerCase

  /** The HEL-1863 standing statement: an `outputs` select over `o.id = any(...)` carrying the standing predicate. */
  private def isStanding(o: Observed): Boolean = {
    val s = normalised(o)
    s.startsWith("select") && s.contains("from outputs o") && s.contains("o.id = any(") && s.contains("resource_permissions rp")
  }

  "the panel-list read of a dashboard with twelve Output panels" should {
    "run the standing statement exactly once and the pinned statement total on each pool" in {
      val dashId = seedDashboardWithOutputPanels(12)
      val route = new PublicDashboardRoutes(
        panelRepo, aclDirective, userOpt = None, outputRepo, Some(pipelineRepo), Some(snapshotRepo), None, Some(historyService),
        None, Some(dashboardRepo)
      )(typedSystem).routes
      def read(): Unit = Get(s"/dashboards/$dashId/panels?limit=500") ~> route ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String].parseJson.asJsObject.fields("items").asInstanceOf[JsArray].elements should have size 12
      }
      read()
      appCount.set(0); privCount.set(0); log.clear()
      read()
      val observed = log.snapshot()
      // scalastyle:off println
      println(s"[HEL-2048 count] 12 output panels: app=${appCount.get()} priv=${privCount.get()}")
      println(s"[HEL-2048 statements] ${observed.map(_.label).mkString(" | ")}")
      observed.count(isStanding) shouldBe 1
      appCount.get() shouldBe BaseAppStatements
      privCount.get() shouldBe BasePrivStatements
    }
  }
}
