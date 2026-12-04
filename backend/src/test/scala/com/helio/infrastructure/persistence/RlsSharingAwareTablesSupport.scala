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

trait RlsSharingAwareTablesSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>


  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var privilegedDb: JdbcBackend.Database = _
  protected var appDb:        JdbcBackend.Database = _
  protected var ctx: DbContext = _

  /** ownerA owns the shared dashboard; ownerB is unrelated; granteeUser receives grants. */
  protected val ownerA    = UserId(UUID.randomUUID().toString)
  protected val ownerB    = UserId(UUID.randomUUID().toString)
  protected val granteeUser = UserId(UUID.randomUUID().toString)

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    // Run Flyway as postgres superuser — creates helio_privileged + RLS policies.
    val superDs   = embeddedPostgres.getPostgresDatabase
    val superJdbc = embeddedPostgres.getJdbcUrl("postgres", "postgres")
    Flyway
      .configure()
      .dataSource(superJdbc, "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    import com.zaxxer.hikari.{HikariConfig, HikariDataSource}

    // Privileged pool — postgres superuser switches to helio_privileged (BYPASSRLS).
    val privCfg = new HikariConfig()
    privCfg.setDataSource(superDs)
    privCfg.setMaximumPoolSize(5)
    privCfg.setConnectionInitSql("SET ROLE helio_privileged")
    privilegedDb = JdbcBackend.Database.forDataSource(new HikariDataSource(privCfg), Some(5))

    // Create helio_app_test non-BYPASSRLS role and grant table permissions.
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
      RlsTestRoleGrants.grantAndProve(stmt.getConnection, "helio_app_test")
      // helio_privileged also needs explicit table access (SET ROLE drops superuser privs).
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_privileged")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public TO helio_privileged")
      stmt.execute("GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO helio_privileged")
      stmt.execute("GRANT EXECUTE ON FUNCTION helio_can_access_dashboard(TEXT) TO helio_privileged")
      stmt.close()
    } finally {
      superConn.close()
    }

    // App pool — connects as postgres but immediately sets ROLE helio_app_test.
    val appCfg = new HikariConfig()
    appCfg.setDataSource(superDs)
    appCfg.setMaximumPoolSize(5)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(5))

    ctx = new DbContext(appDb, privilegedDb)

    // Seed users — required for dashboard.owner_id FK.
    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${ownerA.value}::uuid, ${s"${ownerA.value}@test.local"}, now())
             ON CONFLICT DO NOTHING""",
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${ownerB.value}::uuid, ${s"${ownerB.value}@test.local"}, now())
             ON CONFLICT DO NOTHING""",
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${granteeUser.value}::uuid, ${s"${granteeUser.value}@test.local"}, now())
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

  /** Truncate all tables touched by this spec. Uses the privileged pool so RLS
   *  does not interfere with cleanup. Cascade covers panels and resource_permissions. */
  protected def cleanDb(): Unit =
    await(ctx.withSystemContext(
      sqlu"TRUNCATE TABLE resource_permissions, panels, dashboards CASCADE"
    ))

  // ── Seed helpers — always via withSystemContext so setup is never gated by RLS.

  protected def seedDashboard(ownerId: UserId): String = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
             VALUES ($id, 'dash', ${ownerId.value}, now(), now(),
                    '{"background":"transparent","gridBackground":"transparent"}'::jsonb,
                    '{"lg":[],"md":[],"sm":[],"xs":[]}'::jsonb,
                    ${ownerId.value}::uuid)"""
    ))
    id
  }


  protected def grantRole(dashId: String, granteeId: UserId, role: String): Unit =
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('dashboard', $dashId, ${granteeId.value}::uuid, $role, now())
             ON CONFLICT (resource_type, resource_id, grantee_id) DO UPDATE SET role = EXCLUDED.role"""
    ))



}
