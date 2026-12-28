package com.helio.infrastructure.persistence.auth

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.EmailLinkPurpose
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
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1715: dev and CI connect as a superuser, which bypasses RLS and hides a missing grant. This spec migrates as a
 *  NOSUPERUSER NOBYPASSRLS owner with the default table privileges revoked after V158, so the new migration's own GRANT is the
 *  only source of `helio_privileged`'s rights, then runs every statement the repository issues (the `users` update included)
 *  through the real privileged pool and proves the ordinary pool reads and writes nothing. */
class EmailLinkTokensRlsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres         = _
  private var appDb: JdbcBackend.Database  = _
  private var privDb: JdbcBackend.Database = _
  private var ctx: DbContext               = _

  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)
  private def priv[T](a: DBIO[T]): T    = await(ctx.withSystemContext(a))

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
    flyway(Some("158")).migrate()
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

  override def afterAll(): Unit = { appDb.close(); privDb.close(); pg.close() }

  "email_link_tokens" should {
    "be forced-RLS with one deny-all policy" in {
      priv(sql"SELECT relforcerowsecurity FROM pg_class WHERE relname = 'email_link_tokens'".as[Boolean].head) shouldBe true
      priv(sql"SELECT count(*) FROM pg_policies WHERE tablename = 'email_link_tokens' AND qual = 'false'".as[Int].head) shouldBe 1
    }

    "give helio_privileged every statement the repository runs, from V160's own GRANT alone, and hide the rows from the ordinary pool" in {
      val repo = new EmailLinkTokenRepository(ctx)
      val uid  = UUID.randomUUID().toString
      priv(sqlu"INSERT INTO users (id, email, created_at) VALUES ($uid::uuid, 'rls@helio.test', now())")
      val issued = await(repo.issue(UserId(uid), EmailLinkPurpose.VerifyEmail, "rls-hash", EmailLinkTokenRepository.IssueLimits(60, 5, 86400)))
      issued shouldBe EmailLinkTokenRepository.Issued("rls@helio.test")
      await(repo.confirmSent("rls-hash"))
      await(repo.hasLiveToken(UserId(uid), EmailLinkPurpose.VerifyEmail)) shouldBe true
      await(repo.consumeVerifyEmail("rls-hash")) shouldBe Right("rls@helio.test")
      priv(sql"SELECT email_verified_at IS NOT NULL FROM users WHERE id = $uid::uuid".as[Boolean].head) shouldBe true
      await(repo.discard("rls-hash"))

      priv(sqlu"INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, created_at, expires_at) VALUES ('hid', $uid::uuid, 'verify_email', 'rls@helio.test', now(), now() + interval '1 hour')")
      await(ctx.withUserContext(uid)(sql"SELECT count(*) FROM email_link_tokens".as[Int].head)) shouldBe 0
      an[Exception] should be thrownBy await(ctx.withUserContext(uid)(
        sqlu"INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, created_at, expires_at) VALUES ('mine', $uid::uuid, 'verify_email', 'rls@helio.test', now(), now() + interval '1 hour')"))
    }
  }
}
