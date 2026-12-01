package com.helio.testsupport

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import org.apache.pekko.http.scaladsl.model.{HttpMethod, HttpMethods, StatusCode}
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** One dashboard owned by user A with two text panels, both placed in every breakpoint of its stored layout. */
final case class DashSeed(dashboard: String, p1: String, p2: String) {
  def panels: Vector[String] = Vector(p1, p2)
}

/** HEL-1889: the full route tree over a non-BYPASSRLS app pool, with a dashboard A owns (two panels) that a spec grants
 *  to B as editor, viewer or public viewer. Everything is seeded by SQL so a stored row is exactly what the spec states;
 *  `stateOf` reads back every row an editor write could change. */
abstract class DashboardGrantFixture extends TwoUserRlsApiFixture {

  override protected def auditEventRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): AuditEventRepository =
    new AuditEventRepository(ctx)

  /** The guard both repositories share; unarmed it is the production check, so every GUARD runs exactly as production. */
  protected val raceGuard = new RaceDashboardGuard(() => superDb)

  override protected def dashboardRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): DashboardRepository =
    new DashboardRepository(ctx, raceGuard)(ec)
  override protected def panelRepoFor(ctx: DbContext)(implicit ec: ExecutionContext): PanelRepository =
    new PanelRepository(ctx, raceGuard)(ec)

  private val Appearance = """{"background":"transparent","color":"inherit","transparency":0.0}"""

  protected def exec(sql: String): Unit = await(superDb.run(sqlu"#$sql")).intValue()

  protected def queryStrings(sql: String): Vector[String] = await(superDb.run(sql"#$sql".as[String])).toVector

  protected def seedDash(): DashSeed = {
    val s = DashSeed(UUID.randomUUID().toString, UUID.randomUUID().toString, UUID.randomUUID().toString)
    def items = s.panels.zipWithIndex.map { case (p, i) => s"""{"panelId":"$p","x":0,"y":${i * 3},"w":4,"h":3}""" }.mkString("[", ",", "]")
    val layout = s"""{"lg":$items,"md":$items,"sm":$items,"xs":$items}"""
    exec(s"""INSERT INTO dashboards (id,name,created_by,created_at,last_updated,appearance,layout,owner_id) VALUES
      ('${s.dashboard}','d','u',now(),now(),'{"background":"transparent","gridBackground":"transparent"}','$layout','$userA')""")
    s.panels.foreach { p =>
      exec(s"""INSERT INTO panels (id,dashboard_id,title,created_by,created_at,last_updated,appearance,owner_id,kind,content) VALUES
        ('$p','${s.dashboard}','t-$p','u',now(),now(),'$Appearance','$userA','text','c-$p')""")
    }
    s
  }

  protected def grantB(s: DashSeed, role: String): Unit =
    exec(s"INSERT INTO resource_permissions (resource_type,resource_id,grantee_id,role) VALUES ('dashboard','${s.dashboard}','$userB','$role')")

  protected def grantPublic(s: DashSeed): Unit =
    exec(s"INSERT INTO resource_permissions (resource_type,resource_id,grantee_id,role) VALUES ('dashboard','${s.dashboard}',NULL,'viewer')")

  protected def revokeB(s: DashSeed): Future[Any] =
    superDb.run(sqlu"DELETE FROM resource_permissions WHERE resource_type='dashboard' AND resource_id=${s.dashboard} AND grantee_id::text=$userB")

  protected def downgradeB(s: DashSeed): Future[Any] =
    superDb.run(sqlu"UPDATE resource_permissions SET role='viewer' WHERE resource_type='dashboard' AND resource_id=${s.dashboard} AND grantee_id::text=$userB")

  /** Every stored row an editor write on this dashboard could change (panels, layout, layout version, last_updated). */
  protected def stateOf(s: DashSeed): Vector[String] =
    queryStrings(s"SELECT 'panel '||id||'|'||title||'|'||appearance::text||'|'||coalesce(content,'-')||'|'||last_updated::text FROM panels WHERE dashboard_id='${s.dashboard}' ORDER BY id") ++
      queryStrings(s"SELECT 'dashboard '||name||'|'||appearance::text||'|'||layout::text||'|'||layout_version::text||'|'||last_updated::text FROM dashboards WHERE id='${s.dashboard}'")

  protected def panelCount(s: DashSeed): Int = queryStrings(s"SELECT count(*) FROM panels WHERE dashboard_id='${s.dashboard}'").head.toInt

  protected def auditCount(s: DashSeed): Int = {
    val ids = (s.dashboard +: s.panels).map(i => s"'$i'").mkString(",")
    queryStrings(s"SELECT count(*) FROM audit_events WHERE resource_id IN ($ids)").head.toInt
  }

  /** Audit rows are written fire-and-forget; true once at least one for this dashboard's resources has landed. */
  protected def auditAppears(s: DashSeed): Boolean =
    (1 to 40).exists { _ => if (auditCount(s) > 0) true else { Thread.sleep(100); false } }

  protected def send(method: HttpMethod, path: String, user: String, body: Option[String] = None): (StatusCode, String) =
    req(method, path, user, body) ~> routes ~> check { (status, responseAs[String]) }

  protected def messageOf(body: String): String = body.parseJson.asJsObject.fields("message").convertTo[String]
}

/** The six covered writes as a spec drives them through the real routes. */
final case class WritePath(
    name: String,
    method: HttpMethod,
    path: DashSeed => String,
    body: DashSeed => Option[String],
    notFound: DashSeed => String,
    probes: DashSeed => Vector[String],
    publicRace: Boolean
)

object WritePaths {
  private def dashboardLock(s: DashSeed) = s"SELECT 1 FROM dashboards WHERE id='${s.dashboard}' FOR UPDATE NOWAIT"
  private def panelLock(p: String)        = s"SELECT 1 FROM panels WHERE id='$p' FOR UPDATE NOWAIT"

  val all: Vector[WritePath] = Vector(
    WritePath("D1 PATCH panel", HttpMethods.PATCH, s => s"/api/panels/${s.p1}", _ => Some("""{"title":"renamed"}"""),
      _ => "Panel not found", _ => Vector.empty, publicRace = true),
    WritePath("D2 DELETE panel", HttpMethods.DELETE, s => s"/api/panels/${s.p1}", _ => None,
      _ => "Panel not found", _ => Vector.empty, publicRace = true),
    WritePath("D3 duplicate panel", HttpMethods.POST, s => s"/api/panels/${s.p1}/duplicate", _ => None,
      _ => "Panel not found", s => Vector(dashboardLock(s)), publicRace = true),
    WritePath("D4 updateBatch", HttpMethods.POST, _ => "/api/panels/updateBatch",
      s => Some(s"""{"fields":["title"],"panels":[{"id":"${s.p1}","title":"r1"},{"id":"${s.p2}","title":"r2"}]}"""),
      s => s"Panel '${s.p1}' not found", s => s.panels.map(panelLock), publicRace = true),
    WritePath("D5 batch create", HttpMethods.POST, _ => "/api/panels/batch",
      s => Some(s"""{"dashboardId":"${s.dashboard}","panels":[{"title":"n1","type":"text"},{"title":"n2","type":"text"}]}"""),
      _ => "Dashboard not found", s => Vector(dashboardLock(s)), publicRace = false),
    WritePath("D6 replace contents", HttpMethods.PUT, s => s"/api/dashboards/${s.dashboard}/contents",
      _ => Some("""{"panels":[{"title":"n1","type":"text","content":"x"}]}"""),
      _ => "Dashboard not found", s => dashboardLock(s) +: s.panels.map(panelLock), publicRace = false)
  )
}
