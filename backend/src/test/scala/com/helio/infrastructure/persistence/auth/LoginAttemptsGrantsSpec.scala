package com.helio.infrastructure.persistence.auth

import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.LoginThrottleConfig
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.sql.DriverManager
import java.time.Instant
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-499 4.8: `login_attempts` is written only on the privileged pool, and a missing grant is invisible to every
 *  superuser fixture. V38's `ALTER DEFAULT PRIVILEGES` would also hide it in the shared telemetry harness (the same role
 *  creates the table and owns the default privileges, so the explicit GRANT in V152 is redundant there). This spec therefore
 *  migrates to V151 as a NOSUPERUSER NOBYPASSRLS owner, REVOKES the default table privileges, and only then applies the rest
 *  of the chain: V152's own GRANT is then the sole source of `helio_privileged`'s rights. Mutation that must turn the first
 *  test red: drop UPDATE from V152's GRANT. */
class LoginAttemptsGrantsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres         = _
  private var appDb: JdbcBackend.Database  = _
  private var privDb: JdbcBackend.Database = _
  private var ctx: DbContext               = _

  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)
  private def priv[T](a: DBIO[T]): T    = await(ctx.withSystemContext(a))
  private def has(privilege: String): Boolean =
    priv(sql"SELECT has_table_privilege('helio_privileged', 'login_attempts', $privilege)".as[Boolean].head)

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val superConn = pg.getPostgresDatabase.getConnection
    try {
      val st = superConn.createStatement()
      st.execute("CREATE ROLE helio_migration_test LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'test'")
      st.execute("ALTER SCHEMA public OWNER TO helio_migration_test")
      st.execute("CREATE ROLE helio_privileged BYPASSRLS NOLOGIN")
      st.execute("GRANT helio_privileged TO helio_migration_test WITH ADMIN OPTION")
      st.close()
    } finally superConn.close()

    val url = pg.getJdbcUrl("helio_migration_test", "postgres")
    def flyway(target: Option[String]) = {
      val c = Flyway.configure().dataSource(url, "helio_migration_test", "test").locations("classpath:db/migration")
      target.foreach(c.target)
      c.load()
    }
    flyway(Some("151")).migrate()
    val ownerConn = DriverManager.getConnection(url, "helio_migration_test", "test")
    try ownerConn.createStatement().execute("ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE ALL ON TABLES FROM helio_privileged")
    finally ownerConn.close()
    flyway(None).migrate()

    def pool(initSql: Option[String]): JdbcBackend.Database = {
      val cfg = new HikariConfig()
      cfg.setJdbcUrl(url + "&stringtype=unspecified")
      cfg.setUsername("helio_migration_test")
      cfg.setPassword("test")
      cfg.setMaximumPoolSize(5)
      initSql.foreach(cfg.setConnectionInitSql)
      JdbcBackend.Database.forDataSource(new HikariDataSource(cfg), Some(5))
    }
    appDb  = pool(None)
    privDb = pool(Some("SET ROLE helio_privileged"))
    ctx    = new DbContext(appDb, privDb)
  }

  override def afterAll(): Unit = {
    appDb.close()
    privDb.close()
    pg.close()
  }

  "helio_privileged, from V152's own GRANT alone (default privileges revoked)," should {
    "hold SELECT, INSERT, UPDATE and DELETE on login_attempts" in {
      has("SELECT") shouldBe true
      has("INSERT") shouldBe true
      has("UPDATE") shouldBe true
      has("DELETE") shouldBe true
    }
    "see login_attempts guarded by a forced deny-all policy" in {
      priv(sql"SELECT relforcerowsecurity FROM pg_class WHERE relname = 'login_attempts'".as[Boolean].head) shouldBe true
      priv(sql"SELECT count(*) FROM pg_policies WHERE tablename = 'login_attempts' AND qual = 'false'".as[Int].head) shouldBe 1
    }
    // HEL-1989: admit's single `INSERT ... ON CONFLICT DO UPDATE ... RETURNING` runs here as helio_privileged on the
    // conflict path (attempts 2..6), so it needs SELECT, INSERT and UPDATE from V152's own GRANT alone.
    "admit, refuse and reset through the real privileged pool" in {
      val repo = new LoginAttemptRepository(ctx)
      val cfg  = LoginThrottleConfig.Defaults
      val t    = Instant.parse("2026-12-05T10:00:00Z")
      (1 to 5).foreach(_ => await(repo.admit("grants-k", t, cfg)))
      await(repo.admit("grants-k", t, cfg)) shouldBe a[LoginAttemptRepository.Refused]
      await(repo.refund("grants-k", cfg))
      await(repo.reset("grants-k"))
      await(repo.admit("grants-k", t, cfg)) shouldBe LoginAttemptRepository.Admitted(1)
    }
    "show no row to the ordinary (RLS-bound) pool" in {
      val repo = new LoginAttemptRepository(ctx)
      await(repo.admit("grants-hidden", Instant.parse("2026-12-05T10:00:00Z"), LoginThrottleConfig.Defaults))
      priv(sql"SELECT count(*) FROM login_attempts WHERE email_key = 'grants-hidden'".as[Int].head) shouldBe 1
      await(ctx.withUserContext("00000000-0000-0000-0000-000000000001")(sql"SELECT count(*) FROM login_attempts".as[Int].head)) shouldBe 0
    }
  }
}
