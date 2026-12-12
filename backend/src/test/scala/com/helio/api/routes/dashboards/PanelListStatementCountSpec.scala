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
 *   - the total on each pool is pinned with `==`.
 *  HEL-2081 batched the per-panel Output and pipeline reads: ONE `outputs` read by id set and ONE `pipelines` read by id set
 *  (privileged pool), whatever the panel count. Measured, 12 panels: base (a599a03f3) app=0 priv=34 -> head app=0 priv=8; the
 *  24-panel seed (still exactly 4 panels with controls) was base priv=58 -> head priv=8, and the spec requires the two
 *  to be equal, so a per-panel read cannot come back without turning this red. The 8 are admission (2), panel count and
 *  page (2), the standing statement, the Outputs batch, the pipelines batch, the dashboard row.
 *  HEL-2091 batched the last per-panel read: the dropdown cardinality reads. A dropdown on a column PRESENT in the Output
 *  schema used to cost one read each: base (ebfdefda9) 8 + 4 = 12 for 4 dropdowns (at 12 and at 24 panels) and 8 + 8 = 16 for 8
 *  dropdowns; head 8 + 1 = 9 for 4 and for 8, the one being the single batched `node_snapshots` read (privileged pool, same
 *  pool and context as the per-control read; the app pool stays 0). The seeds put each dropdown on its OWN Output and pipeline,
 *  so the 8 keys are distinct and cannot dedup to 4; 4 and 8 are pinned equal. No dropdown needing a count means no read: the
 *  8-statement seeds above (empty schema: every dropdown orphaned by the schema check) are unchanged.
 *  Failability is proven by mutation, recorded in the change's evidence. */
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

  /** The pinned counts of the 12-panel and the 24-panel dashboard (see the class comment). Both seeds carry exactly 4
   *  panels with controls, so a count that does not move with the panel count is the proof it is fixed. */
  private val AppStatements    = 0
  private val Priv12Statements = 8
  private val Priv24Statements = 8
  /** With the dropdowns' column present in the schema: the 8 plus ONE batched cardinality read, whatever the dropdown count. */
  private val PrivDropdown12Statements = 9
  private val PrivDropdown24Statements = 9
  /** HEL-2091: 4 and 8 distinct dropdowns on a 24-panel dashboard, pinned equal. */
  private val PrivDropdown4Statements = 9
  private val PrivDropdown8Statements = 9

  private val Kinds = Vector("table", "metric", "chart", "collection", "timeline", "markdown", "insight")

  /** `presentColumn`: the Outputs declare the `team` column the dropdowns bind (so each dropdown costs its cardinality read);
   *  false leaves the schema empty, so every dropdown is orphaned by the schema check with no read. */
  private def seedDashboardWithOutputPanels(n: Int, presentColumn: Boolean, dropdowns: Int): String = {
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
      if (presentColumn) awaitDb(db.run(sqlu"""UPDATE outputs SET schema = '[{"name":"team","type":"string"}]'::jsonb WHERE id = $oid"""))
      val panelId  = UUID.randomUUID().toString
      // exactly `dropdowns` panels carry a dropdown (n = 12, 4 -> every 3rd; n = 24, 4 -> every 6th, 8 -> every 3rd). Each panel
      // has its OWN pipeline and Output, so every dropdown is a DISTINCT (pipeline, node, column) key: 8 never dedups to 4.
      val controls = if (i % (n / dropdowns) == 0) """[{"id":"c1","kind":"dropdown","column":"team","label":"Team"}]""" else "[]"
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

  /** Reads the list of `n` Output panels once as warm-up and once measured; returns (app, priv, observed). */
  private def measure(n: Int, presentColumn: Boolean = false, dropdowns: Int = 4): (Int, Int, Vector[Observed]) = {
    val dashId = seedDashboardWithOutputPanels(n, presentColumn, dropdowns)
    val route = new PublicDashboardRoutes(
      panelRepo, aclDirective, userOpt = None, outputRepo, Some(pipelineRepo), Some(snapshotRepo), None, Some(historyService),
      None, Some(dashboardRepo)
    )(typedSystem).routes
    def read(): Unit = Get(s"/dashboards/$dashId/panels?limit=500") ~> route ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("items").asInstanceOf[JsArray].elements should have size n
    }
    read()
    appCount.set(0); privCount.set(0); log.clear()
    read()
    val observed = log.snapshot()
    // scalastyle:off println
    println(s"[HEL-2048 count] $n output panels: app=${appCount.get()} priv=${privCount.get()}")
    println(s"[HEL-2048 statements] ${observed.map(_.label).mkString(" | ")}")
    observed.zipWithIndex.foreach { case (o, i) => println(s"[HEL-2081 sql] $n ${i + 1} ${o.pool} ${normalised(o).take(220)}") }
    (appCount.get(), privCount.get(), observed)
  }

  "the panel-list read of a dashboard with twelve Output panels" should {
    "run the standing statement exactly once and the pinned statement total on each pool" in {
      val (app, priv, observed) = measure(12)
      observed.count(isStanding) shouldBe 1
      app shouldBe AppStatements
      priv shouldBe Priv12Statements
    }
  }

  "the panel-list read of a dashboard with twenty-four Output panels (still four with controls)" should {
    "run the standing statement exactly once and cost exactly what twelve panels cost" in {
      val (app, priv, observed) = measure(24)
      observed.count(isStanding) shouldBe 1
      app shouldBe AppStatements
      priv shouldBe Priv24Statements
      priv shouldBe Priv12Statements
    }
  }

  "the residual dropdown cardinality reads (dropdowns on a column PRESENT in the Output schema)" should {
    "cost the batch total plus exactly one batched read, equal for 12 and 24 panels" in {
      val (app12, priv12, _) = measure(12, presentColumn = true)
      val (app24, priv24, _) = measure(24, presentColumn = true)
      app12 shouldBe AppStatements
      app24 shouldBe AppStatements
      priv12 shouldBe PrivDropdown12Statements
      priv24 shouldBe PrivDropdown24Statements
      priv24 shouldBe priv12
    }

    "cost the same for 4 and for 8 dropdowns (HEL-2091: a per-control read cannot come back)" in {
      val (app4, priv4, _) = measure(24, presentColumn = true, dropdowns = 4)
      val (app8, priv8, obs8) = measure(24, presentColumn = true, dropdowns = 8)
      app4 shouldBe AppStatements
      app8 shouldBe AppStatements
      priv4 shouldBe PrivDropdown4Statements
      priv8 shouldBe PrivDropdown8Statements
      priv8 shouldBe priv4
      // exactly one statement reads node_snapshots, whatever the dropdown count
      val reads = obs8.filter(o => normalised(o).contains("from node_snapshots"))
      reads should have size 1
      // the exact emitted text (`?` placeholders only), for the EXPLAIN evidence
      // scalastyle:off println
      println(s"[HEL-2091 batch sql] ${reads.head.pool} ${reads.head.sql.replaceAll("\\s+", " ")}")
    }
  }
}
