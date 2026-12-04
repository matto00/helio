package com.helio.services.workspace

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.sources.DataSourceService
import com.helio.services.workspace.WorkspaceTeardownService
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.domain.panels.{OutputPanel, OutputPanelConfig}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.api.protocols.sources.{StaticColumnPayload, StaticDataSourceRequest}
import com.helio.api.protocols.workspace.{TeardownRequest, TeardownResponse}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.PipelineRepository.PipelineSummary
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json.JsString
import java.nio.file.Path
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and setup of [[WorkspaceTeardownServiceSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait WorkspaceTeardownServiceSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected implicit val mat: Materializer                 = SystemMaterializer(typedSystem).materializer
  protected def routeEc: ExecutionContext                  = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var appDb: JdbcBackend.Database        = _
  protected var privilegedDb: JdbcBackend.Database = _
  protected var ctx: DbContext                     = _
  protected var tmpDir: Path                       = _

  protected var dataSourceRepo: DataSourceRepository = _
  protected var pipelineRepo: PipelineRepository     = _
  protected var outputRepo: OutputRepository         = _
  protected var panelRepo: PanelRepository           = _
  protected var dashboardRepo: DashboardRepository   = _
  protected var dataSourceService: DataSourceService = _
  protected var teardownService: WorkspaceTeardownService = _

  protected val userAId = UUID.randomUUID().toString
  protected val userBId = UUID.randomUUID().toString
  protected val userA   = AuthenticatedUser(UserId(userAId))
  protected val userB   = AuthenticatedUser(UserId(userBId))

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val superDs   = embeddedPostgres.getPostgresDatabase
    val superJdbc = embeddedPostgres.getJdbcUrl("postgres", "postgres")
    Flyway.configure()
      .dataSource(superJdbc, "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()

    import com.zaxxer.hikari.{HikariConfig, HikariDataSource}

    val privCfg = new HikariConfig()
    privCfg.setDataSource(superDs)
    privCfg.setMaximumPoolSize(5)
    privCfg.setConnectionInitSql("SET ROLE helio_privileged")
    privilegedDb = JdbcBackend.Database.forDataSource(new HikariDataSource(privCfg), Some(5))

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
    } finally {
      superConn.close()
    }

    val appCfg = new HikariConfig()
    appCfg.setDataSource(superDs)
    appCfg.setMaximumPoolSize(5)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(5))

    ctx            = new DbContext(appDb, privilegedDb)(routeEc)
    dataSourceRepo = new DataSourceRepository(ctx)(routeEc)
    pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    outputRepo     = new OutputRepository(ctx)(routeEc)
    panelRepo      = new PanelRepository(ctx)(routeEc)
    dashboardRepo  = new DashboardRepository(ctx)(routeEc)

    tmpDir = newTempDir("helio-teardown-spec")
    val fs = new LocalFileSystem(tmpDir)
    dataSourceService = new DataSourceService(dataSourceRepo, fs)(routeEc, mat, typedSystem)

    val teardownRepo = new WorkspaceTeardownRepository(ctx)(routeEc)
    teardownService = new WorkspaceTeardownService(teardownRepo, fs)(routeEc)

    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userAId::uuid, ${s"a-$userAId@test.local"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userBId::uuid, ${s"b-$userBId@test.local"}, now())"""
    )))
  }

  override def afterAll(): Unit = {
    appDb.close()
    privilegedDb.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  /** A fresh random tag per fixture so tests never collide with each other's
   *  tagged sets — no interstitial `TRUNCATE` needed between tests. */
  protected def freshTag(): String = s"t-${UUID.randomUUID().toString.take(8)}"


  /** Create a `static` DataSource (+ its auto-created, same-tagged companion
   *  DataType — design.md Decision 6 / tasks.md 2.3(a)) owned by `user`. */
  protected def createTaggedSource(
      user: AuthenticatedUser,
      tag: Option[String],
      name: String = s"src-${UUID.randomUUID()}"
  ): DataSource = {
    val req = StaticDataSourceRequest(
      name    = name,
      `type`  = "static",
      columns = Vector(StaticColumnPayload("value", "string")),
      rows    = Vector(Vector(JsString("x"))),
      tag     = tag
    )
    await(dataSourceService.createStatic(req, user)) match {
      case Right(ds)  => ds
      case Left(err)  => fail(s"createStatic failed: $err")
    }
  }


  /** Create a Pipeline (+ its freshly-inserted, same-tagged output DataType —
   *  the only insertion site, tasks.md 2.3(b)) over `sourceId`, owned by `user`. */
  /** Test-only shape mirroring the pre-3.5 `PipelineSummary` -- `id` and
   *  `outputDataTypeId` are the only fields this spec's own assertions
   *  read. */
  protected final case class SeededPipeline(id: String)

  /** HEL-904 task 2.10: the companion-DataType fixture step (a `data_types`
   *  row wired in solely to satisfy `pipelines.output_data_type_id`'s FK)
   *  is removed outright -- that column is dropped by this task, and
   *  `outputDataTypeId` was never actually read by any assertion in this
   *  file. */
  protected def createPipeline(
      user: AuthenticatedUser,
      sourceId: DataSourceId,
      tag: Option[String],
      name: String = s"pipe-${UUID.randomUUID()}",
      outputName: String = s"out-${UUID.randomUUID()}"
  ): SeededPipeline = {
    val summary = await(pipelineRepo.create(name, Vector(sourceId), user, tag)) match {
      case Right(s)  => s
      case Left(err) => fail(s"pipeline create failed: $err")
    }
    SeededPipeline(id = summary.id)
  }

  /** Directly rewrite a pipeline's/data type's/data source's `tag` column via
   *  the privileged pool — the only way to construct an out-of-batch-tagged
   *  dependent whose retagging later "resolves the block" (tag is set-at-
   *  create-only on every real create path per design.md's non-goals; there
   *  is no update-tag endpoint to exercise instead). */
  protected def retagPipeline(id: String, tag: String): Unit =
    await(ctx.withSystemContext(sqlu"UPDATE pipelines SET tag = $tag WHERE id = $id"))

  protected def teardown(user: AuthenticatedUser, tag: String, dryRun: Boolean = false): TeardownResponse =
    await(teardownService.teardown(TeardownRequest(Some(tag), Some(dryRun)), user)) match {
      case Right(resp) => resp
      case Left(err)   => fail(s"teardown failed: $err")
    }

  protected def sourceExists(id: DataSourceId, user: AuthenticatedUser): Boolean =
    await(dataSourceRepo.findByIdOwned(id, user)).isDefined
  // HEL-904 task 4.1: `typeExists` (DataTypeRepository-backed) removed outright -- unused
  // (no test in this file ever called it) and DataTypeRepository no longer exists.
  protected def pipelineExists(id: String, user: AuthenticatedUser): Boolean =
    await(pipelineRepo.findByIdOwned(PipelineId(id), user)).isDefined

  /** HEL-907 task 2.1/5.8: seed an Output on `pipelineId` (no node -- attached
   *  directly to the source) plus a dashboard + a placement Panel bound to
   *  it, so a teardown test can assert the whole chain (pipeline -> Output ->
   *  placement) is torn down transitively via the `ON DELETE CASCADE` FKs
   *  V94 wires (outputs.pipeline_id -> pipelines, panels.output_id ->
   *  outputs) -- Outputs/placements carry no independent tag of their own
   *  (WorkspaceTeardownRepository's own docstring). */
  protected def seedOutputWithPlacement(pipelineId: String, user: AuthenticatedUser): (String, String) = {
    val output = await(
      outputRepo.insertInternal(
        PipelineId(pipelineId), None, user.id, s"out-${UUID.randomUUID()}", OutputKind.Table
      , explicitRootId = None, actor = AuthenticatedUser(user.id))
    )
    val dashboard = await(dashboardRepo.insert(
      Dashboard(
        DashboardId(UUID.randomUUID().toString),
        "Placement dashboard",
        ResourceMeta(user.id.value, Instant.now(), Instant.now()),
        DashboardAppearance("#fff", "#eee"),
        DashboardLayout(Vector.empty, Vector.empty, Vector.empty, Vector.empty),
        user.id
      )
    ))
    val panel = await(panelRepo.insert(
      OutputPanel(
        PanelId(UUID.randomUUID().toString),
        dashboard.id,
        "Placement panel",
        ResourceMeta(user.id.value, Instant.now(), Instant.now()),
        PanelAppearance("#fff", "#000", 1.0),
        user.id,
        OutputPanelConfig(output.id)
      )
    ))
    (output.id.value, panel.id.value)
  }

  protected def outputExists(id: String, user: AuthenticatedUser): Boolean =
    await(outputRepo.findByIdOwned(OutputId(id), user)).isDefined

  protected def panelExists(id: String): Boolean =
    await(panelRepo.findByIdInternal(PanelId(id))).isDefined

  /** HEL-907 evaluator-1 CR3: a real, standalone tagged dashboard (no
   *  pipeline/Output involved) -- proves dashboards participate in
   *  tag-scoped teardown on their own, not just as `seedOutputWithPlacement`'s
   *  incidental cascade target. */
  protected def seedTaggedDashboard(user: AuthenticatedUser, tag: Option[String]): Dashboard =
    await(dashboardRepo.insert(
      Dashboard(
        DashboardId(UUID.randomUUID().toString),
        "Tagged dashboard",
        ResourceMeta(user.id.value, Instant.now(), Instant.now()),
        DashboardAppearance("#fff", "#eee"),
        DashboardLayout(Vector.empty, Vector.empty, Vector.empty, Vector.empty),
        user.id,
        tag
      )
    ))

  protected def dashboardExists(id: DashboardId, user: AuthenticatedUser): Boolean =
    await(dashboardRepo.findByIdOwned(id, user)).isDefined


}
