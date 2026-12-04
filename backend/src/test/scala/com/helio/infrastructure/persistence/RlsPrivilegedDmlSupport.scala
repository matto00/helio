package com.helio.infrastructure.persistence

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.infrastructure.persistence.DbContext
import com.helio.domain.model._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

trait RlsPrivilegedDmlSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var privilegedDb: JdbcBackend.Database = _
  protected var appDb: JdbcBackend.Database = _
  protected var ctx: DbContext = _

  protected val ownerA = UserId(UUID.randomUUID().toString)
  protected val ownerB = UserId(UUID.randomUUID().toString)

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    // Run Flyway as postgres superuser — creates helio_privileged (V34),
    // RLS policies (V35/V36), indexes (V37), and table-level GRANTs (V38).
    val superDs   = embeddedPostgres.getPostgresDatabase
    val superJdbc = embeddedPostgres.getJdbcUrl("postgres", "postgres")
    Flyway
      .configure()
      .dataSource(superJdbc, "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    import com.zaxxer.hikari.{HikariConfig, HikariDataSource}

    // Create helio_app_test (non-superuser, non-BYPASSRLS) and grant permissions.
    // Also ensure helio_privileged has the table-level grants it needs
    // (V38 already ran them, but we re-grant idempotently for safety).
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
      // Allow postgres (the login user) to SET ROLE helio_app_test.
      stmt.execute("GRANT helio_app_test TO postgres")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_app_test")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_app_test")
      RlsTestRoleGrants.grantAndProve(stmt.getConnection, "helio_app_test")
      stmt.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO helio_app_test")
      // helio_privileged's table/sequence DML grants come from Flyway V38 — do NOT
      // re-grant here so that a missing V38 causes permission denied, not a silent pass.
      // The function EXECUTE grant is not covered by V38, so we must establish it here.
      stmt.execute("GRANT EXECUTE ON FUNCTION helio_can_access_dashboard(TEXT) TO helio_privileged")
      stmt.close()
    } finally {
      superConn.close()
    }

    // Privileged pool: postgres login → SET ROLE helio_privileged (BYPASSRLS).
    val privCfg = new HikariConfig()
    privCfg.setDataSource(superDs)
    privCfg.setMaximumPoolSize(5)
    privCfg.setConnectionInitSql("SET ROLE helio_privileged")
    privilegedDb = JdbcBackend.Database.forDataSource(new HikariDataSource(privCfg), Some(5))

    // App pool: postgres login → SET ROLE helio_app_test (non-BYPASSRLS).
    val appCfg = new HikariConfig()
    appCfg.setDataSource(superDs)
    appCfg.setMaximumPoolSize(5)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(5))

    ctx = new DbContext(appDb, privilegedDb)

    // Seed user rows (FK prerequisite for owner_id columns).
    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${ownerA.value}::uuid, ${s"${ownerA.value}@test.local"}, now())
             ON CONFLICT DO NOTHING""",
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${ownerB.value}::uuid, ${s"${ownerB.value}@test.local"}, now())
             ON CONFLICT DO NOTHING"""
    )))
  }

  override def afterAll(): Unit = {
    appDb.close()
    privilegedDb.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  /** Delete all rows from ACL'd tables via the privileged pool.
   *  Uses DELETE (not TRUNCATE) because V38 grants DELETE but not TRUNCATE to
   *  helio_privileged, so TRUNCATE would fail the very privilege-regression check
   *  this spec exists to enforce.
   */
  protected def cleanDb(): Unit = {
    // Delete in dependency order to satisfy foreign-key constraints.
    val tables = Seq(
      "resource_permissions",
      "panels",
      "node_payload_history",
      "output_snapshot_history",
      "outputs",
      "pipeline_steps",
      "pipeline_runs",
      "pipelines",
      "dashboards",
      "data_sources"
    )
    await(ctx.withSystemContext(
      DBIO.sequence(tables.map(t => sqlu"DELETE FROM #$t"))
    ))
  }


}
