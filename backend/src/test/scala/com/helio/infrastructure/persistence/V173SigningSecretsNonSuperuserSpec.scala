package com.helio.infrastructure.persistence

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, DriverManager, SQLException}
import java.util.UUID

/** HEL-2271 task 2.1: the whole chain, V173 included, applied by a role shaped like production's `DB_USER` (non-superuser, NOBYPASSRLS,
 *  owner of the schema) and exercised as that role, which FORCE ROW LEVEL SECURITY binds although it owns the tables. */
class V173SigningSecretsNonSuperuserSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var pg: EmbeddedPostgres = _
  private var url: String          = _

  private val owner      = UUID.randomUUID().toString
  private val stranger   = UUID.randomUUID().toString
  private val source     = UUID.randomUUID().toString
  private val credential = UUID.randomUUID().toString

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    withConn(pg.getPostgresDatabase.getConnection) { c =>
      exec(c, "CREATE ROLE helio_migration_test LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'test'")
      exec(c, "ALTER SCHEMA public OWNER TO helio_migration_test")
      exec(c, "GRANT CREATE, USAGE ON SCHEMA public TO helio_migration_test")
      exec(c, "CREATE ROLE helio_privileged BYPASSRLS NOLOGIN")
      exec(c, "GRANT helio_privileged TO helio_migration_test WITH ADMIN OPTION")
    }
    url = pg.getJdbcUrl("helio_migration_test", "postgres")
    Flyway.configure().dataSource(url, "helio_migration_test", "test").locations("classpath:db/migration").load().migrate()
    app { c =>
      exec(c, "SET ROLE helio_privileged")
      for (u <- Vector(owner, stranger)) exec(c, s"INSERT INTO users (id, email, created_at) VALUES ('$u'::uuid, '$u@v173.test', now())")
      ()
    }
  }

  override def afterAll(): Unit = if (pg != null) pg.close()

  private def withConn[T](c: Connection)(body: Connection => T): T = try body(c) finally c.close()
  private def app[T](body: Connection => T): T                     = withConn(DriverManager.getConnection(url, "helio_migration_test", "test"))(body)

  private def exec(c: Connection, sql: String): Int = {
    val s = c.createStatement()
    try s.executeUpdate(sql) finally s.close()
  }

  private def scalar(c: Connection, sql: String): String = {
    val s = c.createStatement()
    try { val rs = s.executeQuery(sql); rs.next(); rs.getString(1) } finally s.close()
  }

  private def as[T](user: String)(body: Connection => T): T = app { c =>
    scalar(c, s"SELECT set_config('app.current_user_id', '$user', false)")
    body(c)
  }

  private def privileged[T](body: Connection => T): T = app { c => exec(c, "SET ROLE helio_privileged"); body(c) }

  "V173, applied by a non-superuser" should {
    "force row-level security and grant helio_privileged what it uses" in app { c =>
      scalar(c, "SELECT relrowsecurity::text || relforcerowsecurity::text FROM pg_class WHERE relname = 'webhook_signing_secrets'") shouldBe "truetrue"
      for (privilege <- Vector("SELECT", "INSERT", "UPDATE", "DELETE"))
        scalar(c, s"SELECT has_table_privilege('helio_privileged', 'webhook_signing_secrets', '$privilege')") shouldBe "t"
      for (privilege <- Vector("SELECT", "DELETE"))
        scalar(c, s"SELECT has_table_privilege('helio_privileged', 'connector_credentials', '$privilege')") shouldBe "t"
    }

    "hold the owner's link, keep another user out, and go with the credential" in {
      as(owner) { c =>
        exec(c, s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                    VALUES ('$source', 'h', 'webhook', '{"service":"github"}', '$owner'::uuid, now(), now())""")
        exec(c, s"""INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value)
                    VALUES ('$credential'::uuid, '$owner'::uuid, 'webhook:$source', 'k', ''::bytea, ''::bytea, ''::bytea, ''::bytea)""")
        exec(c, s"INSERT INTO webhook_signing_secrets (data_source_id, credential_id, created_at) VALUES ('$source', '$credential'::uuid, now())")
      }
      as(stranger) { c =>
        scalar(c, "SELECT count(*) FROM webhook_signing_secrets") shouldBe "0"
        exec(c, "DELETE FROM webhook_signing_secrets") shouldBe 0
        an[SQLException] should be thrownBy exec(c,
          s"INSERT INTO webhook_signing_secrets (data_source_id, credential_id, created_at) VALUES ('$source', '$credential'::uuid, now())")
      }
      as(owner) { c =>
        an[SQLException] should be thrownBy exec(c,
          s"UPDATE webhook_signing_secrets SET last_result = 'other' WHERE data_source_id = '$source'")
      }
      privileged { c =>
        scalar(c, "SELECT count(*) FROM webhook_signing_secrets") shouldBe "1"
        exec(c, s"DELETE FROM connector_credentials WHERE id = '$credential'") shouldBe 1
        scalar(c, "SELECT count(*) FROM webhook_signing_secrets") shouldBe "0"
      }
    }
  }
}
