package com.helio.infrastructure.persistence.auth

import com.helio.domain.model.UserId
import com.helio.infrastructure.persistence.DbContext
import com.helio.services.auth.{EmailLinkPurpose, LoginThrottle}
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

/** HEL-1716: the whole reset transaction run as `helio_privileged`, with no superuser anywhere on the connection, so a missing
 *  GRANT shows here and not first in production (a superuser fixture hides it, HEL-974). Migrated as a NOSUPERUSER NOBYPASSRLS owner
 *  with default table privileges revoked after V158: V161's own GRANTs (and V160's) are the only source of the pool's rights. */
class PasswordResetGrantsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres         = _
  private var privDb: JdbcBackend.Database = _
  private var ctx: DbContext               = _

  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)
  private def priv[T](a: DBIO[T]): T    = await(ctx.withSystemContext(a))

  private def seed(statements: String*): Unit = {
    val conn = pg.getPostgresDatabase.getConnection
    try { val st = conn.createStatement(); statements.foreach(s => st.execute(s)); st.close() }
    finally conn.close()
  }

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    seed(
      "CREATE ROLE helio_migration_test LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'test'",
      "ALTER SCHEMA public OWNER TO helio_migration_test",
      "CREATE ROLE helio_privileged BYPASSRLS NOLOGIN",
      "GRANT helio_privileged TO helio_migration_test WITH ADMIN OPTION"
    )
    val url = pg.getJdbcUrl("helio_migration_test", "postgres")
    def flyway(target: Option[String]) = {
      val c = Flyway.configure().dataSource(url, "helio_migration_test", "test").locations("classpath:db/migration")
      target.foreach(c.target)
      c.load()
    }
    flyway(Some("158")).migrate()
    val ownerConn = DriverManager.getConnection(url, "helio_migration_test", "test")
    try {
      val st = ownerConn.createStatement()
      st.execute("ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE ALL ON TABLES FROM helio_privileged")
      // api_tokens and mcp_refresh_families predate V158, so they already hold the pool's default rights; take them away so that
      // V161's own GRANTs (D6) are what the delete and the count run on.
      st.execute("REVOKE ALL ON api_tokens, mcp_refresh_families FROM helio_privileged")
      st.close()
    } finally ownerConn.close()
    flyway(None).migrate()

    val cfg = new HikariConfig()
    cfg.setJdbcUrl(url + "&stringtype=unspecified")
    cfg.setUsername("helio_migration_test")
    cfg.setPassword("test")
    cfg.setMaximumPoolSize(5)
    cfg.setConnectionInitSql("SET ROLE helio_privileged")
    privDb = JdbcBackend.Database.forDataSource(new HikariDataSource(cfg), Some(5))
    ctx    = new DbContext(privDb, privDb)
  }

  override def afterAll(): Unit = { privDb.close(); pg.close() }

  "The reset transaction as helio_privileged" should {
    "update the password, spend the other links, end sessions, delete challenges and clear the lock, all on V161's grants" in {
      val uid   = UUID.randomUUID().toString
      val email = "grants@helio.test"
      val key   = LoginThrottle.emailKey(email)
      val tokenId    = UUID.randomUUID().toString
      val pipelineId = UUID.randomUUID().toString
      val runId      = UUID.randomUUID().toString
      val sourceId   = UUID.randomUUID().toString
      seed(
        s"INSERT INTO users (id, email, created_at, password_hash, email_verified_at) VALUES ('$uid', '$email', now(), 'old-hash', now())",
        s"INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at) VALUES ('tok-1', '$uid', now(), now() + interval '1 day')",
        s"INSERT INTO mfa_login_challenges (user_id, token_hash, expires_at) VALUES ('$uid', 'chal-1', now() + interval '5 minutes')",
        s"INSERT INTO login_attempts (email_key, failure_count, window_started_at, locked_until) VALUES ('$key', 5, now(), now() + interval '10 minutes')",
        s"INSERT INTO email_link_tokens (token_hash, user_id, purpose, email, created_at, expires_at) VALUES ('other-link', '$uid', 'reset_password', '$email', now(), now() + interval '1 hour')",
        // D6: an access token with a refresh family behind it and a pipeline run it started, so the delete, the V147 cascade and
        // V74's ON DELETE SET NULL all really run as helio_privileged under FORCE ROW LEVEL SECURITY.
        s"INSERT INTO api_tokens (id, user_id, token_hash, name, created_at) VALUES ('$tokenId', '$uid', 'pat-hash-1', 'grants', now())",
        s"""INSERT INTO mcp_refresh_families (user_id, api_token_id, client_id_hash, resource, current_jti_hash, expires_at)
            VALUES ('$uid', '$tokenId', 'client', 'https://mcp.example.test/mcp', 'jti', now() + interval '30 days')""",
        s"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ('$pipelineId', 'pipe', '$uid', now(), now())",
        s"""INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, trigger_source, heartbeat_at, triggered_by_token_id)
            VALUES ('$runId', '$pipelineId', 'succeeded', now(), 'manual', now(), '$tokenId')""",
        // HEL-604: V170 is applied after the default privileges are revoked, so its own GRANTs are all the pool holds on the webhook tables.
        s"INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at) VALUES ('$sourceId', 'hook', 'webhook', '{}', '$uid', now(), now())",
        s"INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows) VALUES (gen_random_uuid(), '$sourceId', 1, now(), 0, 2, '[]')",
        s"INSERT INTO webhook_ingest_tokens (data_source_id, token_hash, created_at) VALUES ('$sourceId', 'whk-hash-1', now())"
      )
      priv(sql"SELECT data_source_id FROM webhook_ingest_tokens WHERE token_hash = 'whk-hash-1'".as[String].head) shouldBe sourceId
      priv(sql"SELECT rows FROM webhook_payloads WHERE data_source_id = $sourceId".as[String].head) shouldBe "[]"
      val repo = new EmailLinkTokenRepository(ctx)
      val issued = await(repo.issue(UserId(uid), EmailLinkPurpose.ResetPassword, "grants-hash", EmailLinkTokenRepository.IssueLimits(0, 10, 3600)))
      issued shouldBe EmailLinkTokenRepository.Issued(email)
      await(repo.confirmSent("grants-hash"))
      await(repo.classify("grants-hash", EmailLinkPurpose.ResetPassword)) shouldBe None
      val consumed = await(repo.consumeResetPassword("grants-hash", "new-hash"))
      consumed.isRight shouldBe true
      consumed.toOption.get.revoked shouldBe EmailLinkTokenRepository.Revoked(sessions = 1, accessTokens = 1, refreshFamilies = 1, webhookTokens = 1)
      priv(sql"SELECT count(*) FROM webhook_ingest_tokens WHERE data_source_id = $sourceId".as[Int].head) shouldBe 0
      priv(sql"SELECT count(*) FROM webhook_payloads WHERE data_source_id = $sourceId".as[Int].head) shouldBe 1
      priv(sql"SELECT count(*) FROM api_tokens WHERE user_id = $uid::uuid".as[Int].head) shouldBe 0
      priv(sql"SELECT count(*) FROM mcp_refresh_families WHERE user_id = $uid::uuid".as[Int].head) shouldBe 0
      priv(sql"SELECT triggered_by_token_id IS NULL FROM pipeline_runs WHERE id = $runId".as[Boolean].head) shouldBe true

      priv(sql"SELECT password_hash FROM users WHERE id = $uid::uuid".as[String].head) shouldBe "new-hash"
      priv(sql"SELECT count(*) FROM user_sessions WHERE user_id = $uid::uuid".as[Int].head) shouldBe 0
      priv(sql"SELECT count(*) FROM mfa_login_challenges WHERE user_id = $uid::uuid".as[Int].head) shouldBe 0
      priv(sql"SELECT count(*) FROM login_attempts WHERE email_key = $key".as[Int].head) shouldBe 0
      priv(sql"SELECT count(*) FROM email_link_tokens WHERE user_id = $uid::uuid AND consumed_at IS NULL".as[Int].head) shouldBe 0
    }

    "leave the lock of an account with enabled MFA alone" in {
      val uid   = UUID.randomUUID().toString
      val email = "grants-mfa@helio.test"
      val key   = LoginThrottle.emailKey(email)
      seed(
        s"INSERT INTO users (id, email, created_at, password_hash, email_verified_at) VALUES ('$uid', '$email', now(), 'old-hash', now())",
        s"INSERT INTO user_mfa (user_id, totp_secret, enabled, last_used_step, verified_at) VALUES ('$uid', 'JBSWY3DPEHPK3PXP', true, 7, now())",
        s"INSERT INTO login_attempts (email_key, failure_count, window_started_at, locked_until) VALUES ('$key', 5, now(), now() + interval '10 minutes')"
      )
      val repo = new EmailLinkTokenRepository(ctx)
      await(repo.issue(UserId(uid), EmailLinkPurpose.ResetPassword, "grants-mfa-hash", EmailLinkTokenRepository.IssueLimits(0, 10, 3600)))
      await(repo.confirmSent("grants-mfa-hash"))
      await(repo.consumeResetPassword("grants-mfa-hash", "new-hash")).isRight shouldBe true
      priv(sql"SELECT count(*) FROM login_attempts WHERE email_key = $key".as[Int].head) shouldBe 1
      priv(sql"SELECT last_used_step FROM user_mfa WHERE user_id = $uid::uuid".as[Int].head) shouldBe 7
    }
  }
}
