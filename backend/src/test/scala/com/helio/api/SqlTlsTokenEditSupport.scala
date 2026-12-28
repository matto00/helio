package com.helio.api

import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ResourcePermissionRepository, SlickUserSessionRepository, UserPreferenceRepository, UserRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.services.sources.ContentSourceSupport
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Route
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.{InetAddress, ServerSocket}
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}

/** HEL-2281: the full `ApiRoutes` with the real session and token repositories, RLS enforced and a real audit table, plus SQL
 *  sources seeded as raw rows that point at a listener which counts who connects to it. */
trait SqlTlsTokenEditSupport extends ApiTokenAuthSupport { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected val Password = "made-up-db-password-2281"
  protected val TurnOffRefusal =
    "Turning off TLS verification on a source that keeps its password needs a signed-in session, not an access token: change it in the app, in the source's settings"
  protected val MovedRow = "This source changed while you were editing it: reload and try again"

  private val listener   = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
  protected val contacts = new AtomicInteger(0)
  private val accepting  = new Thread(() =>
    try while (true) { val s = listener.accept(); contacts.incrementAndGet(); s.close() }
    catch { case _: java.io.IOException => () })
  accepting.setDaemon(true)
  accepting.start()

  private var handler: HttpRequest => Future[HttpResponse] = _
  protected var token: String = _

  override def beforeAll(): Unit = {
    super.beforeAll()
    val ec             = typedSystem.executionContext
    val dataSourceRepo = new DataSourceRepository(ctx)(ec)
    val pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)(ec)
    routes = new ApiRoutes(
      new DashboardRepository(ctx)(ec), new PanelRepository(ctx)(ec), dataSourceRepo, new ResourcePermissionRepository(ctx)(ec),
      stubFileSystem, new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP in tests")))),
      new UserRepository(appDb)(ec), new SlickUserSessionRepository(appDb)(ec), new UserPreferenceRepository(appDb)(ec),
      pipelineRepo, new PipelineStepRepository(ctx)(ec), new PipelineRunCache(),
      new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(ec),
      auditEventRepo = new AuditEventRepository(ctx)(ec),
      apiTokenRepo = apiTokenRepo,
      dbContext = ctx,
      sqlUrlIsBlocked = (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    ).routes
    handler = Route.toFunction(routes)(system)
    token = createPat(sessionA, "tls-edit")._2
  }

  override def afterAll(): Unit = { listener.close(); super.afterAll() }

  protected def sqlConfig(tlsMode: Option[String], password: String = Password): String = {
    val mode = tlsMode.fold("")(m => s""","tlsMode":"$m"""")
    s"""{"dialect":"postgresql","host":"localhost","port":${listener.getLocalPort},"database":"d","user":"u","password":"$password","query":"SELECT 1","rowCap":2500$mode}"""
  }

  protected def seedSql(tlsMode: Option[String], password: String = Password): String = {
    val id  = UUID.randomUUID().toString
    val cfg = sqlConfig(tlsMode, password)
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($id, 'sql-src', 'sql', $cfg, $userIdA::uuid, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')"""
    ))
    id
  }

  private def scalar(query: DBIO[Vector[String]]): String = await(ctx.withSystemContext(query)).head

  /** The whole row, so "nothing stored changed" covers every column. */
  protected def row(id: String): String      = scalar(sql"SELECT to_jsonb(d)::text FROM data_sources d WHERE id = $id".as[String])
  protected def rawConfig(id: String): String = scalar(sql"SELECT config::text FROM data_sources WHERE id = $id".as[String])
  protected def config(id: String): JsObject = rawConfig(id).parseJson.asJsObject
  protected def mode(id: String): Option[String] = config(id).fields.get("tlsMode").map(_.asInstanceOf[JsString].value)
  protected def name(id: String): String     = scalar(sql"SELECT name FROM data_sources WHERE id = $id".as[String])
  protected def auditRows(id: String): Int   = scalar(sql"SELECT count(*)::text FROM audit_events WHERE resource_id = $id".as[String]).toInt

  protected def asToken(t: String): List[HttpHeader]     = List(bearer(t))
  protected def asSession(s: String): List[HttpHeader]   = List(sessionCookie(s), csrfHeader)

  protected def send(method: HttpMethod, path: String, body: String, as: List[HttpHeader]): Future[(StatusCode, String)] = {
    handler(HttpRequest(method, Uri(path), as, jsonEntity(body)))
      .flatMap(r => r.entity.toStrict(10.seconds).map(e => r.status -> e.data.utf8String)(executor))(executor)
  }

  protected def patch(id: String, body: String, as: List[HttpHeader]): (StatusCode, String) =
    Await.result(send(HttpMethods.PATCH, s"/api/data-sources/$id", body, as), 30.seconds)

  protected def messageOf(body: String): String = body.parseJson.asJsObject.fields("message").asInstanceOf[JsString].value
}
