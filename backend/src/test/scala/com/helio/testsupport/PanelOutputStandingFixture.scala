package com.helio.testsupport

import com.helio.domain.model.{DashboardId, ShareToken, ShareTokenId, UserId}
import com.helio.infrastructure.crypto.TokenHashing
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.infrastructure.persistence.sharing.ShareTokenRepository
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.model.{HttpMethods, HttpRequest}
import com.helio.api.http.SessionCookies
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.ExecutionContext

/** Who calls a read route: a signed-in user, a share-link holder (no session), or an anonymous visitor. */
sealed trait Caller
object Caller {
  final case class User(id: String)       extends Caller
  final case class ShareLink(raw: String) extends Caller
  case object Anonymous                   extends Caller
}

/** One dashboard, the panels on it, and the Outputs they read. */
final case class StandingWorld(
    dashboard: String,
    tablePanel: String,
    metricPanel: String,
    insightPanel: String,
    ownPanel: String,
    creatorPipeline: String,
    otherPipeline: String,
    tableOutput: String,
    sourceName: String
)

/** HEL-1863: the full route tree over the NOBYPASSRLS app pool and the `helio_privileged` pool, with a dashboard owned by A
 *  that creator B (an `editor` grantee) put Output panels on, and C (a pipeline owner, also a dashboard viewer). Everything
 *  is seeded by SQL so each stored row is exactly what a spec states; the grant helpers mutate `resource_permissions`
 *  the way the owner's share dialog does. Users: A owns the dashboard, B created the Outputs, C is a viewer. */
abstract class PanelOutputStandingFixture extends TwoUserRlsApiFixture with OutputHistoryFixtures {

  override protected def seedDb = superDb

  override protected def pipelineRunRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PipelineRunRepository =
    new PipelineRunRepository(ctx)(ec)

  private val Appearance = """{"background":"transparent","color":"inherit","transparency":0.0}"""

  protected val teamControl = """[{"id":"team-ctl","kind":"dropdown","column":"team","label":"Team"}]"""

  protected def reset(): Unit =
    await(superDb.run(sqlu"TRUNCATE dashboards, pipelines, data_sources, resource_permissions, share_tokens CASCADE"))

  protected def grant(resourceType: String, resourceId: String, grantee: String, role: String): Unit =
    await(superDb.run(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ($resourceType, $resourceId, $grantee::uuid, $role, now())"""
    ))

  protected def grantPublicViewer(dashboardId: String): Unit =
    await(superDb.run(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('dashboard', $dashboardId, NULL, 'viewer', now())"""
    ))

  protected def revoke(resourceType: String, resourceId: String, grantee: String): Unit =
    await(superDb.run(
      sqlu"""DELETE FROM resource_permissions
             WHERE resource_type = $resourceType AND resource_id = $resourceId AND grantee_id = $grantee::uuid"""
    ))

  protected def setRole(resourceType: String, resourceId: String, grantee: String, role: String): Unit =
    await(superDb.run(
      sqlu"""UPDATE resource_permissions SET role = $role
             WHERE resource_type = $resourceType AND resource_id = $resourceId AND grantee_id = $grantee::uuid"""
    ))

  /** A pipeline owned by `owner` with one dataset source named `sourceName` and a recorded last run. */
  protected def seedPipeline(owner: String, sourceName: String): String = {
    val srcId = UUID.randomUUID().toString
    val pid   = UUID.randomUUID().toString
    await(superDb.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($srcId, $sourceName, 'dataset', '{}', $owner::uuid, now(), now())""",
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at, last_run_at, last_run_status)
             VALUES ($pid, 'pipe', $owner::uuid, now(), now(), now(), 'succeeded')""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $srcId, 0)"""
    )))
    pid
  }

  /** An Output on `pipeline` whose creator (`outputs.owner_id`) is `creator`, which need not be the pipeline's owner. */
  protected def seedOutput(pipeline: String, creator: String, kind: String): String = {
    val oid = UUID.randomUUID().toString
    val schema = """[{"name":"region","type":"string"},{"name":"team","type":"string"},{"name":"amount","type":"integer"}]"""
    await(superDb.run(
      sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, root_id)
             VALUES ($oid, $pipeline, NULL, $creator::uuid, ${s"out-$kind"}, $kind, '{"compare":"previous_run"}'::jsonb, $schema::jsonb, $pipeline)"""
    ))
    oid
  }

  protected def seedRows(pipelineId: String, rows: Seq[(String, String, Int)]): Unit =
    rows.zipWithIndex.foreach { case ((region, team, amount), i) =>
      val data = JsObject("region" -> JsString(region), "team" -> JsString(team), "amount" -> JsNumber(amount)).compactPrint
      await(superDb.run(
        sqlu"""INSERT INTO node_snapshots (pipeline_id, node_step_id, row_index, data, root_id)
               VALUES ($pipelineId, NULL, $i, $data::jsonb, $pipelineId)"""
      ))
    }

  protected def seedPanel(dashboardId: String, creator: String, outputId: String, controls: String): String = {
    val id = UUID.randomUUID().toString
    await(superDb.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, output_controls, owner_id)
             VALUES ($id, $dashboardId, 'P', $creator, now(), now(), $Appearance, 'output', $outputId, $controls::jsonb, $creator::uuid)"""
    ))
    id
  }

  /** An `ok` insight row and one history point, so the insight and history routes have something to serve while live. */
  protected def seedInsightAndHistory(pipelineId: String, insightOutput: String, metricOutput: String): Unit =
    await(superDb.run(DBIO.seq(
      sqlu"""INSERT INTO output_insights (output_id, pipeline_id, trigger, status, markdown, citations, created_at)
             VALUES ($insightOutput, $pipelineId, 'on_run', 'ok', 'Three regions.', '[]'::jsonb, now())""",
      sqlu"""INSERT INTO output_snapshot_history (output_id, pipeline_id, node_step_id, root_id, run_id, trigger_source, captured_at, row_count, summary)
             VALUES ($metricOutput, $pipelineId, NULL, $pipelineId, ${UUID.randomUUID().toString}, 'manual', now(), 1, '{"v":1}'::jsonb)"""
    )))

  /** The standard world: B (dashboard `editor`) created a table, a metric and an insight Output on B's own pipeline and put a
   *  panel on A's dashboard for each; A also has a panel on A's own pipeline (always live). C is a dashboard `viewer`. */
  protected def seedStandingWorld(): StandingWorld = {
    reset()
    val dash = seedDashboard(userA, "Board")
    grant("dashboard", dash, userB, "editor")
    grant("dashboard", dash, userC, "viewer")
    val bPipe = seedPipeline(userB, "secret-source-b")
    val aPipe = seedPipeline(userA, "source-a")
    val table   = seedOutput(bPipe, userB, "table")
    val metric  = seedOutput(bPipe, userB, "metric")
    val insight = seedOutput(bPipe, userB, "insight")
    val own     = seedOutput(aPipe, userA, "table")
    seedRows(bPipe, Seq(("East", "a", 1), ("West", "b", 2)))
    seedInsightAndHistory(bPipe, insight, metric)
    StandingWorld(
      dashboard = dash,
      tablePanel = seedPanel(dash, userB, table, teamControl),
      metricPanel = seedPanel(dash, userB, metric, "[]"),
      insightPanel = seedPanel(dash, userB, insight, "[]"),
      ownPanel = seedPanel(dash, userA, own, "[]"),
      creatorPipeline = bPipe,
      otherPipeline = aPipe,
      tableOutput = table,
      sourceName = "secret-source-b"
    )
  }

  protected def newShareLink(dashboardId: String): Caller.ShareLink = {
    val raw = "standing-" + UUID.randomUUID()
    await(new ShareTokenRepository(ctx)(ExecutionContext.global).insert(
      ShareToken(ShareTokenId(UUID.randomUUID().toString), DashboardId(dashboardId), UserId(userA), TokenHashing.sha256Hex(raw), None, None, Instant.now())
    ))
    Caller.ShareLink(raw)
  }

  protected def requestFor(caller: Caller, path: String): HttpRequest = {
    val base = HttpRequest(HttpMethods.GET, path)
    caller match {
      case Caller.User(id)      => req(HttpMethods.GET, path, id)
      case Caller.ShareLink(t)  => base.addHeader(RawHeader("X-Share-Token", t))
      case Caller.Anonymous     => base
    }
  }

  /** (status, body) of a GET as `caller`. */
  protected def fetch(caller: Caller, path: String): (Int, String) =
    requestFor(caller, path) ~> routes ~> check { (response.status.intValue, responseAs[String]) }

  protected def json(body: String): JsObject = body.parseJson.asJsObject

  /** Panel rows whose stored row text (any column) mentions `needle`. */
  protected def panelRowsMentioning(needle: String): Int =
    await(superDb.run(sql"SELECT count(*) FROM panels p WHERE p::text LIKE ${"%" + needle + "%"}".as[Int].head))
}
