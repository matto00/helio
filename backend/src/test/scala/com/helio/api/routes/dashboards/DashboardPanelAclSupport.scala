package com.helio.api.routes.dashboards

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.mapRequest
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.api.{ApiRoutes, JsonProtocols}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.auth.{ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import java.nio.file.Files
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

/** HEL-1976: shared lifecycle, fixtures and helpers of [[DashboardPanelAclSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait DashboardPanelAclSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContext                   = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres           = _
  protected var db: JdbcBackend.Database                     = _
  protected var ctx: DbContext                               = _
  protected var dashboardRepo: DashboardRepository           = _
  protected var panelRepo: PanelRepository                   = _
  protected var dataSourceRepo: DataSourceRepository         = _
  protected var permissionRepo: ResourcePermissionRepository = _
  protected var userRepo: UserRepository                     = _
  protected var userPrefRepo: UserPreferenceRepository       = _

  // Two distinct users — userA owns resources; userB is the cross-user probe.
  protected val userAId = UUID.randomUUID().toString
  protected val userBId = UUID.randomUUID().toString
  protected val userA   = AuthenticatedUser(UserId(userAId))
  protected val userB   = AuthenticatedUser(UserId(userBId))

  protected val tokenA = "token-user-a"
  protected val tokenB = "token-user-b"

  protected val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(token match {
        case `tokenA` => Some(userA)
        case `tokenB` => Some(userB)
        case _        => None
      })
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db             = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx            = new DbContext(db, db)(routeEc)
    dashboardRepo  = new DashboardRepository(ctx)(routeEc)
    panelRepo      = new PanelRepository(ctx)(routeEc)
    dataSourceRepo = new DataSourceRepository(ctx)(routeEc)
    permissionRepo = new ResourcePermissionRepository(ctx)(routeEc)
    userRepo       = new UserRepository(db)(routeEc)
    userPrefRepo   = new UserPreferenceRepository(db)(routeEc)
    seedUsers()
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)


  protected def seedUsers(): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at)
               VALUES ($userAId::uuid, ${s"user-a-$userAId@helio.test"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at)
               VALUES ($userBId::uuid, ${s"user-b-$userBId@helio.test"}, now())"""
    )))
  }

  protected def seedDashboard(ownerId: String): String = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($id, 'Test Dashboard', $ownerId, now(), now(),
                       '{"background":"transparent","gridBackground":"transparent"}',
                       '{"lg":[],"md":[],"sm":[],"xs":[]}',
                       ${ownerId}::uuid)"""
    ))
    id
  }

  protected def seedPanel(dashId: String, ownerId: String): String = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
               VALUES ($id, $dashId, 'Test Panel', $ownerId, now(), now(),
                       '{"background":"transparent","color":"inherit","transparency":0.0}',
                       'text', ${ownerId}::uuid)"""
    ))
    id
  }

  protected def grantRole(dashId: String, granteeId: String, role: String): Unit = {
    import PostgresProfile.api._
    await(db.run(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('dashboard', $dashId, ${granteeId}::uuid, $role, now())
               ON CONFLICT (resource_type, resource_id, grantee_id) DO UPDATE SET role = EXCLUDED.role"""
    ))
  }

  protected def grantPublicViewer(dashId: String): Unit = {
    import PostgresProfile.api._
    await(db.run(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('dashboard', $dashId, NULL, 'viewer', now())
               ON CONFLICT DO NOTHING"""
    ))
  }

  protected def removeGrant(dashId: String, granteeId: String): Unit = {
    import PostgresProfile.api._
    await(db.run(
      sqlu"""DELETE FROM resource_permissions
               WHERE resource_type = 'dashboard'
                 AND resource_id = $dashId
                 AND grantee_id = ${granteeId}::uuid"""
    ))
  }

  protected def removePublicGrant(dashId: String): Unit = {
    import PostgresProfile.api._
    await(db.run(
      sqlu"""DELETE FROM resource_permissions
               WHERE resource_type = 'dashboard' AND resource_id = $dashId AND grantee_id IS NULL"""
    ))
  }


  protected def mkPipelineRepo =
    new PipelineRepository(ctx, dataSourceRepo)(routeEc)
  protected def mkPipelineStepRepo = new PipelineStepRepository(ctx)(routeEc)

  protected def stubFileSystem = {
    val tmpDir = newTempDir("helio-acl-spec")
    new LocalFileSystem(tmpDir)
  }

  protected def buildRoutes(): ApiRoutes =
    new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo,
      stubFileSystem,
      new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP in tests")))),
      userRepo, stubSessionRepo, userPrefRepo,
      mkPipelineRepo, mkPipelineStepRepo,
      new PipelineRunCache(),
      new SparkJobSubmitter("local", dataSourceRepo, mkPipelineRepo)(routeEc),
      dbContext = ctx
    )

  // HEL-287: session auth moved from an `Authorization` bearer header to a
  // `helio_session` cookie; the CSRF header is required on non-GET requests
  // once that cookie is present.
  protected def fullRoutes(token: String): Route =
    mapRequest { req =>
      val withCookie =
        if (req.header[Cookie].exists(_.cookies.exists(_.name == SessionCookies.Name))) req
        else req.withHeaders(req.headers :+ Cookie(SessionCookies.Name -> token))
      if (withCookie.headers.exists(_.is(AuthDirectives.CsrfHeaderName.toLowerCase))) withCookie
      else withCookie.withHeaders(withCookie.headers :+ RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))
    } {
      buildRoutes().routes
    }

  /** Unauthenticated routes (no session cookie injected). */
  protected def anonRoutes(): Route = buildRoutes().routes

  protected def routesA() = fullRoutes(tokenA)
  protected def routesB() = fullRoutes(tokenB)
}
