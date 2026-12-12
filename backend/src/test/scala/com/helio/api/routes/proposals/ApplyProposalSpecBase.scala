package com.helio.api.routes.proposals

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.api._
import com.helio.api.http.{AuthDirectives, SessionCookies}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.auth.{ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.sql.Connection
import java.util.UUID
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** Shared fixture for the `POST /api/dashboards/apply-proposal` route specs
 *  (HEL-225) under real RLS (non-BYPASSRLS app pool, mirroring ApiTokenAuthSpec).
 *
 *  Holds the embedded-Postgres + Flyway migration, the real-RLS
 *  `helio_app_test`/`helio_privileged` pools, seeded users / data-source /
 *  three DataTypes (pipeline-output, source-companion, other-user), teardown,
 *  and the request helpers (`await`, `sessionCookie`, `csrfHeader`, `json`,
 *  `dashboardCount`, `apply`) shared by every concrete apply-proposal spec.
 *
 *  Note: `import` statements are file-scoped and are NOT inherited through this
 *  base — each concrete spec declares its own top-of-file imports for the
 *  symbols its test bodies reference (e.g. `StatusCodes`, `spray.json._`,
 *  `UUID`). */
abstract class ApplyProposalSpecBase
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private var embeddedPostgres: EmbeddedPostgres = _
  private var appDb: JdbcBackend.Database        = _
  private var privilegedDb: JdbcBackend.Database = _
  private var ctx: DbContext                     = _
  protected var routes: Route                    = _

  protected val userId = "00000000-0000-0000-0000-0000000000a1"
  protected val otherId = "00000000-0000-0000-0000-0000000000a2"
  protected val session = "valid-session"

  // Seeded DataTypes (set in beforeAll).
  protected var pipelineOutputTypeId = ""
  protected var companionTypeId = ""
  protected var otherUserTypeId = ""
  // HEL-904 task 3.9: a real, bindable Output row (an "output"-kind panel's
  // dataTypeId/config.dataTypeId must resolve via OutputRepository now, not
  // DataTypeRepository — OutputPanelConfig's outputId also carries a real
  // FK to outputs(id) at the DB layer).
  protected var pipelineOutputId = ""
  // HEL-1083: the seeded `dataset`-kind data source (owned by `userId`) that
  // `pipelineForOutputId` itself reads from — reused as a `form` panel's
  // bindable `dataSourceId` fixture so form-panel specs don't need their own
  // seed.
  protected var datasetSourceId = ""
  // HEL-1083: a second `dataset`-kind source owned by `otherId` — the
  // cross-owner fixture for form-panel `dataSourceId` rejection specs
  // (design.md D6).
  protected var otherDatasetSourceId = ""
  // HEL-1084 task 4.3: a THIRD `dataset`-kind source owned by `userId`,
  // declaring `note` but NOT `quantity` — the re-bind fixture for the
  // "PATCH re-binding dataSourceId re-validates existing fields" spec
  // (design.md D1/C2).
  protected var datasetSourceIdWithoutQuantity = ""
  // HEL-1083/1084: a `csv`-kind source owned by `userId` — the non-dataset
  // fixture for the "form must bind a dataset-kind source" rejection spec
  // (design.md D1(a)).
  protected var csvSourceId = ""

  private val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(if (token == session) Some(AuthenticatedUser(UserId(userId))) else None)
  }

  private val stubFileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit]                                        = Future.successful(())
    def read(path: String): Future[Array[Byte]]                                                      = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                                                           = Future.successful(())
    def exists(path: String): Future[Boolean]                                                        = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val superDs = embeddedPostgres.getPostgresDatabase
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration").load().migrate()

    val superConn = superDs.getConnection
    try {
      val stmt = superConn.createStatement()
      stmt.execute(
        """DO $$ BEGIN
          |  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'helio_app_test') THEN
          |    CREATE ROLE helio_app_test NOSUPERUSER NOCREATEDB NOCREATEROLE NOLOGIN;
          |  END IF;
          |END $$""".stripMargin
      )
      stmt.execute("GRANT helio_app_test TO postgres")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_app_test")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_app_test")
      // HEL-1498: panel writers call the SECURITY DEFINER lock function; production's app role is the migrating role (EXECUTE granted by V129), this fixture's is not.
      RlsTestRoleGrants.grantAndProve(stmt.getConnection, "helio_app_test")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_privileged")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public TO helio_privileged")
      stmt.execute("GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO helio_privileged")
      stmt.close()
    } finally superConn.close()

    val privCfg = new HikariConfig()
    privCfg.setDataSource(superDs); privCfg.setMaximumPoolSize(5)
    privCfg.setConnectionInitSql("SET ROLE helio_privileged")
    privilegedDb = JdbcBackend.Database.forDataSource(new HikariDataSource(privCfg), Some(5))

    val appCfg = new HikariConfig()
    appCfg.setDataSource(superDs); appCfg.setMaximumPoolSize(5)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(5))

    ctx = new DbContext(appDb, privilegedDb)(typedSystem.executionContext)

    val routeEc          = typedSystem.executionContext
    val dashboardRepo    = new DashboardRepository(ctx)(routeEc)
    val panelRepo        = new PanelRepository(ctx)(routeEc)
    val dataSourceRepo   = new DataSourceRepository(ctx)(routeEc)
    val userRepo         = new UserRepository(appDb)(routeEc)
    val userPrefRepo     = new UserPreferenceRepository(appDb)(routeEc)
    val permissionRepo   = new ResourcePermissionRepository(ctx)(routeEc)
    val pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    val pipelineStepRepo = new PipelineStepRepository(ctx)(routeEc)

    routes = new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo,
      stubFileSystem, new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP")))),
      userRepo, stubSessionRepo, userPrefRepo, pipelineRepo, pipelineStepRepo,
      new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(routeEc),
      // HEL-549: wires a real MetricRepository so apply-proposal specs can
      // exercise the metricId validation path (nullable-optional default
      // otherwise, mirroring ApiRoutes's own convention).
      // HEL-904 task 3.9: wires a real OutputRepository (via `dbContext`) so
      // `DashboardProposalService`/`DashboardContentsService` can validate an
      // "output"-kind panel's binding.
      dbContext = ctx
    ).routes

    // Seed users, a data source, and three DataTypes via the privileged pool.
    val srcId = UUID.randomUUID().toString
    pipelineOutputTypeId = UUID.randomUUID().toString
    companionTypeId = UUID.randomUUID().toString
    otherUserTypeId = UUID.randomUUID().toString
    val pipelineForOutputId = UUID.randomUUID().toString
    pipelineOutputId = UUID.randomUUID().toString
    datasetSourceId = srcId
    val otherSrcId = UUID.randomUUID().toString
    otherDatasetSourceId = otherSrcId
    val noQuantitySrcId = UUID.randomUUID().toString
    datasetSourceIdWithoutQuantity = noQuantitySrcId
    val csvSrcId = UUID.randomUUID().toString
    csvSourceId = csvSrcId
    // HEL-1084 task 4.3: `datasetSourceId`'s declared schema — `quantity` (integer, required),
    // `note` (string), `when` (timestamp), `flag` (boolean), plus `total` (integer) which the
    // pre-existing "persist a config PATCH's new fields" spec below already binds a field to.
    val datasetSchemaJson =
      """[{"name":"quantity","type":"integer","required":true},
        | {"name":"note","type":"string","required":false},
        | {"name":"when","type":"timestamp","required":false},
        | {"name":"flag","type":"boolean","required":false},
        | {"name":"total","type":"integer","required":false}]""".stripMargin.replaceAll("\n", "")
    val noQuantitySchemaJson = """[{"name":"note","type":"string","required":false}]"""
    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userId::uuid, 'a1@helio.test', now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($otherId::uuid, 'a2@helio.test', now())""",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, dataset_schema)
             VALUES ($srcId::uuid, 'src', 'dataset', '{}'::jsonb, $userId::uuid, now(), now(), $datasetSchemaJson::jsonb)""",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, dataset_schema)
             VALUES ($otherSrcId::uuid, 'other-src', 'dataset', '{}'::jsonb, $otherId::uuid, now(), now(), $datasetSchemaJson::jsonb)""",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, dataset_schema)
             VALUES ($noQuantitySrcId::uuid, 'src-no-quantity', 'dataset', '{}'::jsonb, $userId::uuid, now(), now(), $noQuantitySchemaJson::jsonb)""",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($csvSrcId::uuid, 'src-csv', 'csv', '{"path":"csv/test.csv"}'::jsonb, $userId::uuid, now(), now())""",
      // Pipeline-output type: source_id NULL, owned by userId → bindable.
      
      // Companion type: source_id set → NOT bindable.
      
      // Pipeline-output type owned by the OTHER user → invisible under RLS.
      
      // HEL-904 task 3.9: a real pipeline + Output, owned by userId — the
      // "output"-kind panel binding target every test below now uses
      // (`pipelineOutputId`, NOT `pipelineOutputTypeId`, which stays only for
      // the legacy DataType-shaped fixtures/tests still exercising other kinds).
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipelineForOutputId, 'Sales Pipeline', $userId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pipelineForOutputId, $pipelineForOutputId, $srcId::uuid, 0)""",
      sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, position, created_at, updated_at, root_id)
             VALUES ($pipelineOutputId, $pipelineForOutputId, NULL, $userId::uuid, 'Sales Output', 'table', '{}'::jsonb,
                     '[{"name":"region","type":"string"}]'::jsonb, 0, now(), now(), $pipelineForOutputId)"""
    )))
  }

  override def afterAll(): Unit = {
    appDb.close(); privilegedDb.close(); embeddedPostgres.close(); super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)
  // HEL-287: session auth moved from an `Authorization` bearer header to a
  // `helio_session` cookie; mutating requests also need the CSRF header.
  protected def sessionCookie = Cookie(SessionCookies.Name -> session)
  protected def csrfHeader = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
  protected def json(s: String) = HttpEntity(ContentTypes.`application/json`, s)

  protected def dashboardCount(): Int =
    Get("/api/dashboards").addHeader(sessionCookie) ~> routes ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("total").convertTo[Int]
    }

  protected def apply(body: String) =
    Post("/api/dashboards/apply-proposal", json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  /** Seed a dashboard row directly (bypassing the HTTP layer) owned by an
   *  arbitrary user id — used by HEL-363 cross-tenant / owner-scoping specs
   *  that need a dashboard owned by `otherId` without a second stubbed
   *  session. Mirrors `DashboardPanelAclSupport.seedDashboard`'s raw-SQL insert. */
  protected def seedDashboardForOwner(name: String, ownerId: String): String = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($id, $name, $ownerId, now(), now(),
                     '{"background":"transparent","gridBackground":"transparent"}',
                     '{"lg":[],"md":[],"sm":[],"xs":[]}',
                     $ownerId::uuid)"""
    ))
    id
  }

  /** Seed a dashboard row owned by `ownerId` with an arbitrary raw layout JSON, bypassing the HTTP
   *  layer and therefore layout validation — used to build a stored-bad layout (HEL-1071), which the
   *  API can no longer produce. */
  protected def seedDashboardWithLayout(name: String, ownerId: String, layoutJson: String): String = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($id, $name, $ownerId, now(), now(),
                     '{"background":"transparent","gridBackground":"transparent"}',
                     $layoutJson,
                     $ownerId::uuid)"""
    ))
    id
  }

  /** Overwrite an existing dashboard's stored layout with raw JSON, bypassing layout validation. */
  protected def overwriteStoredLayout(dashboardId: String, layoutJson: String): Unit =
    await(ctx.withSystemContext(
      sqlu"""UPDATE dashboards SET layout = $layoutJson WHERE id = $dashboardId"""
    ))

  /** Re-own an existing panel row (HEL-1456): a panel on `userId`'s dashboard created by someone else, as an editor's is. */
  protected def setPanelOwner(panelId: String, ownerId: String): Unit =
    await(ctx.withSystemContext(sqlu"""UPDATE panels SET owner_id = $ownerId::uuid WHERE id = $panelId"""))

  /** Insert a minimal divider panel row with a CHOSEN id (HEL-1456): a layout update now keeps only items of panels that
   *  exist on the dashboard, so a spec that writes layouts for named panels needs real rows with those ids. */
  protected def seedPanelWithId(dashboardId: String, panelId: String, ownerId: String): Unit =
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
             VALUES ($panelId, $dashboardId, 'seeded', $ownerId, now(), now(), '{}'::jsonb, 'divider', $ownerId::uuid)"""
    ))

  /** A fresh superuser session on the same database (HEL-1457): lets a spec hold a row lock in a real second
   *  transaction while a route request runs on the NOBYPASSRLS app pool, and observe `pg_stat_activity`. */
  protected def superuserConnection(): Connection = embeddedPostgres.getPostgresDatabase.getConnection

  /** The dashboard's stored layout JSON, read straight from the table (ACL-free). */
  protected def storedLayoutJson(dashboardId: String): JsObject =
    await(ctx.withSystemContext(
      sql"""SELECT layout::text FROM dashboards WHERE id = $dashboardId""".as[String]
    )).head.parseJson.asJsObject

  /** Grant `granteeId` a role (`"editor"` / `"viewer"`) on `dashboardId` —
   *  used by HEL-370 batch-create cross-tenant/grantee specs. Mirrors
   *  `DashboardPanelAclSupport.grantRole`'s raw-SQL insert. */
  protected def grantRole(dashboardId: String, granteeId: String, role: String): Unit =
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('dashboard', $dashboardId, ${granteeId}::uuid, $role, now())
             ON CONFLICT (resource_type, resource_id, grantee_id) DO UPDATE SET role = EXCLUDED.role"""
    ))

  // HEL-904 task 2.10: `seedMetric` removed outright -- `metrics` is
  // dropped, and its only caller was already retired in task 4.1 (see
  // `AuditMutationInstrumentationSupport`'s own comment).

  /** HEL-1260: what the APP pool (the one `withUserContext` uses) actually is, read through that pool:
   *  `(superuser or BYPASSRLS, dashboards has FORCE RLS, panels has FORCE RLS)`. A test that claims to
   *  prove behaviour under row-level security asserts `(false, true, true)` first, so it cannot pass
   *  vacuously on a harness that quietly bypasses RLS. */
  protected def appPoolRlsPosture(): (Boolean, Boolean, Boolean) =
    await(ctx.withUserContext(userId)(
      sql"""SELECT (r.rolsuper OR r.rolbypassrls),
                   (SELECT relforcerowsecurity FROM pg_class WHERE relname = 'dashboards' AND relkind = 'r'),
                   (SELECT relforcerowsecurity FROM pg_class WHERE relname = 'panels' AND relkind = 'r')
            FROM pg_roles r WHERE r.rolname = current_user""".as[(Boolean, Boolean, Boolean)].head
    ))

  /** HEL-1148: ACL-free count of rows appended to a dataset source (proves a form submit landed). */
  protected def datasetRowCount(dataSourceId: String): Int =
    await(ctx.withSystemContext(
      sql"""SELECT count(*) FROM dataset_rows WHERE data_source_id = $dataSourceId""".as[Int].head
    ))

  /** HEL-2084: an `image_uploads` row owned by `owner` (ACL-free seed); returns its canonical lowercase id. */
  protected def seedImageUpload(owner: String): String = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO image_uploads (id, owner_id, storage_key, mime_type, filename, size_bytes)
             VALUES ($id, $owner::uuid, ${"k-" + id}, 'image/png', 'a.png', 1)"""
    ))
    id
  }

  /** HEL-1148: ACL-free total panel count, to prove a rejected proposal created nothing. */
  protected def totalPanelCount(): Int =
    await(ctx.withSystemContext(sql"""SELECT count(*) FROM panels""".as[Int].head))

  /** ACL-free read of a dashboard's panel titles, via the privileged pool —
   *  used by HEL-370 cross-tenant/no-grant specs to prove "nothing created"
   *  on a dashboard the test's own session user cannot GET (the HTTP export
   *  route itself 404s for a non-owner/non-grantee, so it can't be used to
   *  observe the dashboard's contents in that scenario). */
  protected def panelTitlesForDashboard(dashboardId: String): Vector[String] =
    await(ctx.withSystemContext(
      sql"""SELECT title FROM panels WHERE dashboard_id = $dashboardId""".as[String]
    )).toVector
}
