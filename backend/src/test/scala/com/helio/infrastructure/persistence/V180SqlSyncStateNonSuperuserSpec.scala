package com.helio.infrastructure.persistence

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, DriverManager}
import java.util.UUID

/** HEL-2279 task 2.1: the whole migration chain, V180 included, applied by a role shaped like production's `DB_USER` (non-superuser,
 *  NOBYPASSRLS, owner of the schema), then exercised as that role, which FORCE ROW LEVEL SECURITY binds although it owns the tables. */
class V180SqlSyncStateNonSuperuserSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var pg: EmbeddedPostgres = _
  private var url: String          = _
  private var before               = ""

  private val owner    = UUID.randomUUID().toString
  private val stranger = UUID.randomUUID().toString
  private val earlier  = UUID.randomUUID().toString

  private val Added = "'cursor_class' - 'cursor_value' - 'cursor_rows' - 'cursor_digest' - 'sync_version' - 'last_synced_at' - " +
    "'more_rows_waiting' - 'older_rows_unread'"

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
    val flyway = Flyway.configure().dataSource(url, "helio_migration_test", "test").locations("classpath:db/migration")
    flyway.target("179").load().migrate()
    app { c =>
      exec(c, "SET ROLE helio_privileged")
      exec(c, s"INSERT INTO users (id, email, created_at) VALUES ('$owner'::uuid, 'o@v180.test', now()), ('$stranger'::uuid, 's@v180.test', now())")
      exec(c, s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                  VALUES ('$earlier', 'h', 'webhook', '{}', '$owner'::uuid, now(), now())""")
      exec(c, s"""INSERT INTO source_row_state (data_source_id, shape, dropped_rows) VALUES ('$earlier', '{}'::jsonb, 4)""")
    }
    before = snapshot()
    flyway.target("latest").load().migrate()
  }

  override def afterAll(): Unit = if (pg != null) pg.close()

  private def snapshot(): String = app { c =>
    exec(c, "SET ROLE helio_privileged")
    scalar(c, s"SELECT (to_jsonb(s) - $Added)::text FROM source_row_state s WHERE data_source_id = '$earlier'")
  }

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

  "V180, applied by a non-superuser" should {
    "leave an existing state row as it was, never synced and at number 0" in {
      snapshot() shouldBe before
      app { c =>
        exec(c, "SET ROLE helio_privileged")
        scalar(c, s"""SELECT concat_ws(' ', coalesce(cursor_class, 'none'), coalesce(cursor_value, 'none'), cursor_rows,
                        coalesce(cursor_digest::text, 'none'), sync_version, coalesce(last_synced_at::text, 'never'),
                        more_rows_waiting, older_rows_unread) FROM source_row_state WHERE data_source_id = '$earlier'""") shouldBe
          "none none 0 none 0 never f f"
      }
    }

    "keep the state row under forced row-level security, the new columns with it" in {
      app { c => scalar(c, "SELECT relforcerowsecurity FROM pg_class WHERE relname = 'source_row_state'") shouldBe "t" }
      as(owner) { c =>
        exec(c, s"""UPDATE source_row_state SET cursor_class = 'number', cursor_value = '7', cursor_rows = 1, cursor_digest = '\\x00',
                      sync_version = sync_version + 1, last_synced_at = now() WHERE data_source_id = '$earlier'""") shouldBe 1
      }
      as(stranger) { c =>
        scalar(c, "SELECT count(*) FROM source_row_state") shouldBe "0"
        exec(c, "UPDATE source_row_state SET cursor_value = '0'") shouldBe 0
        exec(c, "DELETE FROM source_row_state") shouldBe 0
      }
    }
  }
}
