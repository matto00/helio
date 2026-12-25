package com.helio.infrastructure.persistence

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, DriverManager, SQLException}
import java.util.UUID

/** HEL-604 task 2.1: the whole migration chain, V170 included, applied by a role shaped like production's `DB_USER` (non-superuser,
 *  NOBYPASSRLS, owner of the schema), then exercised as that role, which FORCE ROW LEVEL SECURITY binds although it owns the tables. */
class V170WebhookIngestNonSuperuserSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var pg: EmbeddedPostgres = _
  private var url: String          = _

  private val owner    = UUID.randomUUID().toString
  private val stranger = UUID.randomUUID().toString
  private val source   = UUID.randomUUID().toString

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    withConn(pg.getPostgresDatabase.getConnection) { c =>
      exec(c, "CREATE ROLE helio_migration_test LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'test'")
      exec(c, "ALTER SCHEMA public OWNER TO helio_migration_test")
      exec(c, "GRANT CREATE, USAGE ON SCHEMA public TO helio_migration_test")
      exec(c, "CREATE ROLE helio_privileged BYPASSRLS NOLOGIN")
      exec(c, "GRANT helio_privileged TO helio_migration_test WITH ADMIN OPTION")
    }
    url = pg.getJdbcUrl("helio_migration_test", "postgres")
    Flyway.configure().dataSource(url, "helio_migration_test", "test").locations("classpath:db/migration").load().migrate()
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

  "V170, applied by a non-superuser" should {
    "force row-level security on both tables and grant helio_privileged what it uses" in app { c =>
      for (table <- Vector("webhook_payloads", "webhook_ingest_tokens")) {
        scalar(c, s"SELECT relforcerowsecurity FROM pg_class WHERE relname = '$table'") shouldBe "t"
        for (privilege <- Vector("SELECT", "INSERT", "UPDATE", "DELETE"))
          scalar(c, s"SELECT has_table_privilege('helio_privileged', '$table', '$privilege')") shouldBe "t"
      }
    }

    "add the auto-run arming columns and the index of unarmed deliveries, usable by helio_privileged" in app { c =>
      scalar(c, "SELECT count(*) FROM pg_indexes WHERE indexname = 'webhook_payloads_unarmed_idx'") shouldBe "1"
      for ((table, column) <- Vector("webhook_payloads" -> "run_armed", "pipeline_auto_run_debounce" -> "armed_by_delivery",
                                     "pipeline_auto_run_debounce" -> "not_before"))
        scalar(c, s"SELECT has_column_privilege('helio_privileged', '$table', '$column', 'UPDATE')") shouldBe "t"
    }

    "accept the webhook kind, hold the owner's rows and keep another user out" in {
      app { c =>
        exec(c, "SET ROLE helio_privileged")
        for (u <- Vector(owner, stranger)) exec(c, s"INSERT INTO users (id, email, created_at) VALUES ('$u'::uuid, '$u@v170.test', now())")
      }
      as(owner) { c =>
        exec(c, s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                    VALUES ('$source', 'h', 'webhook', '{}', '$owner'::uuid, now(), now())""")
        exec(c, s"""INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows)
                    VALUES (gen_random_uuid(), '$source', 1, now(), 1, 9, '[{"a":1}]')""")
        exec(c, s"INSERT INTO webhook_ingest_tokens (data_source_id, token_hash, created_at) VALUES ('$source', 'h1', now())")
      }
      as(stranger) { c =>
        scalar(c, "SELECT count(*) FROM webhook_payloads") shouldBe "0"
        scalar(c, "SELECT count(*) FROM webhook_ingest_tokens") shouldBe "0"
        exec(c, "DELETE FROM webhook_payloads") shouldBe 0
        an[SQLException] should be thrownBy exec(
          c,
          s"""INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows)
              VALUES (gen_random_uuid(), '$source', 2, now(), 0, 2, '[]')"""
        )
      }
      app { c =>
        exec(c, "SET ROLE helio_privileged")
        scalar(c, "SELECT count(*) FROM webhook_payloads") shouldBe "1"
        exec(c, s"DELETE FROM data_sources WHERE id = '$source'") shouldBe 1
        scalar(c, "SELECT count(*) FROM webhook_payloads") shouldBe "0"
        scalar(c, "SELECT count(*) FROM webhook_ingest_tokens") shouldBe "0"
      }
    }
  }
}
