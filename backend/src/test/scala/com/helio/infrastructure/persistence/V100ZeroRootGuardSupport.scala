package com.helio.infrastructure.persistence

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport

import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.sources.DataSourceService
import com.typesafe.config.ConfigFactory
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

import java.sql.{Connection, DriverManager}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

trait V100ZeroRootGuardSupport extends BeforeAndAfterAll with TempDirectorySupport { this: AnyWordSpec with Matchers with HelioRouteTest =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  // Not implicit: RouteTest already supplies an implicit `materializer`, and a second implicit Materializer here would be ambiguous.
  protected val mat: Materializer                 = SystemMaterializer(typedSystem).materializer
  protected def ec: ExecutionContext                       = typedSystem.executionContext

  protected def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var migrationUrl: String               = _

  // Two genuinely distinct Slick pools for the D9 harness (design D10).
  protected var appDb: JdbcBackend.Database        = _
  protected var privilegedDb: JdbcBackend.Database = _
  protected var ctx: DbContext                     = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var fileSystem: LocalFileSystem        = _
  protected var service: DataSourceService         = _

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

    Flyway
      .configure()
      .dataSource(migrationUrl, "helio_migration_test", "test")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    // App pool: plain connections as helio_migration_test, no role escalation --
    // matches `Database.initApp`.
    appDb = JdbcBackend.Database.forURL(
      s"$migrationUrl${if (migrationUrl.contains('?')) "&" else "?"}stringtype=unspecified",
      user = "helio_migration_test",
      password = "test",
      driver = "org.postgresql.Driver"
    )

    // Privileged pool: connectionInitSql escalates every pooled connection to helio_privileged
    // (BYPASSRLS) -- byte-for-byte the mechanism `Database.initPrivileged` documents.
    val privilegedConfig = ConfigFactory.parseString(
      s"""privileged {
         |  url = "$migrationUrl${if (migrationUrl.contains('?')) "&" else "?"}stringtype=unspecified"
         |  user = "helio_migration_test"
         |  password = "test"
         |  driver = "org.postgresql.Driver"
         |  connectionInitSql = "SET ROLE helio_privileged"
         |  numThreads = 2
         |  connectionPool = "HikariCP"
         |}""".stripMargin
    )
    privilegedDb = JdbcBackend.Database.forConfig("privileged", privilegedConfig)

    ctx = new DbContext(appDb, privilegedDb)(ec)
    dataSourceRepo = new DataSourceRepository(ctx)(ec)

    val tmpDir = newTempDir("hel974-v100-spec")
    fileSystem = new LocalFileSystem(tmpDir)(ec)
    service = new DataSourceService(dataSourceRepo, fileSystem)
  }

  override def afterAll(): Unit = {
    if (appDb != null) appDb.close()
    if (privilegedDb != null) privilegedDb.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  // ── Low-level SQL-side fixture helpers (tasks 3.1-3.7a) ────────────────────

  protected def freshConn(): Connection = {
    val c = DriverManager.getConnection(migrationUrl, "helio_migration_test", "test")
    c.setAutoCommit(true)
    c
  }

  protected def asPrivileged(conn: Connection): Unit = {
    val s = conn.createStatement()
    try s.execute("SET ROLE helio_privileged")
    finally s.close()
  }

  protected def exec(conn: Connection, sql: String): Unit = {
    val s = conn.createStatement()
    try s.execute(sql)
    finally s.close()
  }
}
