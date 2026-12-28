package com.helio.infrastructure.persistence.sources

import com.helio.domain.model.{AuditSource, AuthenticatedUser, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.workspace.WorkspaceTeardownRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.sources.DataSourceService
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.typesafe.config.ConfigFactory
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend

import java.sql.{Connection, DriverManager}
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

trait DataSourceReferenceGuardSupport extends BeforeAndAfterAll with TempDirectorySupport { this: AnyWordSpec with Matchers with HelioRouteTest =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def ec: ExecutionContext                       = typedSystem.executionContext
  protected def await[T](f: Future[T]): T                  = Await.result(f, 30.seconds)

  protected var embeddedPostgres: EmbeddedPostgres   = _
  protected var migrationUrl: String                 = _
  protected var appDb: JdbcBackend.Database          = _
  protected var privilegedDb: JdbcBackend.Database   = _
  protected var superDb: JdbcBackend.Database        = _
  protected var ctx: DbContext                       = _
  protected var superCtx: DbContext                  = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var fileSystem: LocalFileSystem          = _
  protected var service: DataSourceService           = _
  protected var teardownRepo: WorkspaceTeardownRepository      = _
  protected var superTeardownRepo: WorkspaceTeardownRepository = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val superConn = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      val stmt = superConn.createStatement()
      stmt.execute("CREATE ROLE helio_migration_test LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'test'")
      stmt.execute("ALTER SCHEMA public OWNER TO helio_migration_test")
      stmt.execute("GRANT CREATE, USAGE ON SCHEMA public TO helio_migration_test")
      stmt.execute("CREATE ROLE helio_privileged BYPASSRLS NOLOGIN")
      stmt.execute("GRANT helio_privileged TO helio_migration_test WITH ADMIN OPTION")
      stmt.close()
    } finally superConn.close()

    migrationUrl = embeddedPostgres.getJdbcUrl("helio_migration_test", "postgres")
    Flyway.configure().dataSource(migrationUrl, "helio_migration_test", "test")
      .locations("classpath:db/migration").load().migrate()

    val sep = if (migrationUrl.contains('?')) "&" else "?"
    appDb = JdbcBackend.Database.forURL(
      s"$migrationUrl${sep}stringtype=unspecified",
      user = "helio_migration_test", password = "test", driver = "org.postgresql.Driver"
    )
    privilegedDb = JdbcBackend.Database.forConfig(
      "privileged",
      ConfigFactory.parseString(
        s"""privileged {
           |  url = "$migrationUrl${sep}stringtype=unspecified"
           |  user = "helio_migration_test"
           |  password = "test"
           |  driver = "org.postgresql.Driver"
           |  connectionInitSql = "SET ROLE helio_privileged"
           |  numThreads = 2
           |  connectionPool = "HikariCP"
           |}""".stripMargin
      )
    )
    // The superuser pool exists ONLY for the pre-fix contrast ("RLS masks the leak"), never for a guarantee.
    val superUrl = embeddedPostgres.getJdbcUrl("postgres", "postgres")
    superDb = JdbcBackend.Database.forURL(
      s"$superUrl${if (superUrl.contains('?')) "&" else "?"}stringtype=unspecified",
      user = "postgres", password = "", driver = "org.postgresql.Driver"
    )

    ctx            = new DbContext(appDb, privilegedDb)(ec)
    superCtx       = new DbContext(superDb, superDb)(ec)
    dataSourceRepo = new DataSourceRepository(ctx)(ec)
    fileSystem     = new LocalFileSystem(newTempDir("hel1252-ref-guard"))(ec)
    service        = new DataSourceService(dataSourceRepo, fileSystem)
    teardownRepo      = new WorkspaceTeardownRepository(ctx)(ec)
    superTeardownRepo = new WorkspaceTeardownRepository(superCtx)(ec)
  }

  override def afterAll(): Unit = {
    if (appDb != null) appDb.close()
    if (privilegedDb != null) privilegedDb.close()
    if (superDb != null) superDb.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  // ── fixture helpers (privileged connection: inserts are never RLS-gated) ──────────────────────

  protected def authUser(id: String): AuthenticatedUser = AuthenticatedUser(UserId(id), AuditSource.Ui, None)
  protected def uuid(): String                          = UUID.randomUUID().toString

  protected def withPriv[T](f: Connection => T): T = {
    val conn = DriverManager.getConnection(migrationUrl, "helio_migration_test", "test")
    try {
      conn.setAutoCommit(true)
      val s = conn.createStatement(); s.execute("SET ROLE helio_privileged"); s.close()
      f(conn)
    } finally conn.close()
  }
  protected def exec(conn: Connection, sql: String): Unit = {
    val s = conn.createStatement()
    try s.execute(sql) finally s.close()
  }
  protected def q(s: String): String = s.replace("'", "''")
  protected def tagSql(tag: Option[String]): String = tag.map(t => s"'${q(t)}'").getOrElse("NULL")

  protected def seedUser(id: String): String = {
    withPriv(exec(_, s"INSERT INTO users (id, email, created_at) VALUES ('$id'::uuid, 'ref1252-$id@test.local', now()) ON CONFLICT (id) DO NOTHING"))
    id
  }

  /** A dataset source owned by `owner`. */
  protected def seedSource(owner: String, name: String, tag: Option[String] = None): String = {
    val id = uuid()
    withPriv(exec(_,
      s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, tag, created_at, updated_at)
         |VALUES ('$id', '${q(name)}', 'dataset', '{"columns":[],"rows":[]}', '$owner'::uuid, ${tagSql(tag)}, now(), now())""".stripMargin))
    id
  }


  /** A pipeline owned by `owner` with one root per `rootSources` (position order); returns (pipelineId, rootIds). */
  protected def seedPipeline(owner: String, name: String, rootSources: Vector[String], tag: Option[String] = None): (String, Vector[String]) = {
    val pid = uuid()
    val rootIds = rootSources.map(_ => uuid())
    withPriv { c =>
      exec(c, s"INSERT INTO pipelines (id, name, owner_id, tag, created_at, updated_at) VALUES ('$pid', '${q(name)}', '$owner'::uuid, ${tagSql(tag)}, now(), now())")
      rootSources.zip(rootIds).zipWithIndex.foreach { case ((ds, rid), i) =>
        exec(c, s"INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ('$rid', '$pid', '$ds', $i)")
      }
    }
    (pid, rootIds)
  }

  protected def seedStep(pipelineId: String, rootId: String, op: String, config: String, enabled: Boolean = true, position: Int = 0): String = {
    val id = uuid()
    withPriv(exec(_,
      s"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, root_id, enabled)
         |VALUES ('$id', '$pipelineId', $position, '$op', '${q(config)}', '$rootId', $enabled)""".stripMargin))
    id
  }

  protected def secondaryJson(src: String) = s"""{"secondaryInput":{"kind":"source","dataSourceId":"$src"}}"""
  protected def upsertJson(src: String)    = s"""{"target":{"kind":"existingSource","dataSourceId":"$src"},"mode":"append"}"""

  protected def seedDashboard(owner: String, name: String, tag: Option[String] = None): String = {
    val id = uuid()
    withPriv(exec(_,
      s"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id, tag)
         |VALUES ('$id', '${q(name)}', '$owner', now(), now(), '{"background":"transparent","gridBackground":"transparent"}', '{"lg":[],"md":[],"sm":[],"xs":[]}', '$owner'::uuid, ${tagSql(tag)})""".stripMargin))
    id
  }

  protected def seedFormPanel(dashboardId: String, owner: String, title: String, src: String): String = {
    val id = uuid()
    withPriv(exec(_,
      s"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id, form_config)
         |VALUES ('$id', '$dashboardId', '${q(title)}', '$owner', now(), now(),
         |        '{"background":"transparent","color":"inherit","transparency":0.0}', 'form', '$owner'::uuid,
         |        '{"dataSourceId":"$src","fields":[],"submit":{}}'::jsonb)""".stripMargin))
    id
  }

  protected def grant(resourceType: String, resourceId: String, grantee: Option[String]): Unit =
    withPriv(exec(_,
      s"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role)
         |VALUES ('$resourceType', '$resourceId', ${grantee.map(g => s"'$g'::uuid").getOrElse("NULL")}, 'viewer')""".stripMargin))

  protected def sourceExists(id: String): Boolean =
    withPriv { c =>
      val rs = c.createStatement().executeQuery(s"SELECT count(*) FROM data_sources WHERE id = '$id'")
      rs.next(); rs.getInt(1) == 1
    }


  /** Fixture liveness (mandatory): the app role, under RLS, genuinely cannot see the foreign pipeline. */
  protected def appRoleSeesPipeline(viewer: String, pipelineId: String): Boolean = {
    val conn = DriverManager.getConnection(migrationUrl, "helio_migration_test", "test")
    try {
      conn.setAutoCommit(true)
      exec(conn, s"SELECT set_config('app.current_user_id', '$viewer', false)")
      val rs = conn.createStatement().executeQuery(s"SELECT count(*) FROM pipelines WHERE id = '$pipelineId'")
      rs.next(); rs.getInt(1) == 1
    } finally conn.close()
  }

  protected def teardown(repo: WorkspaceTeardownRepository, tag: String, dryRun: Boolean, caller: String) =
    await(repo.teardown(tag, dryRun, authUser(caller)))

}
