package com.helio.infrastructure.persistence

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, DriverManager, SQLException}
import java.util.UUID

/** HEL-606 task 1.2: the whole migration chain, V172 included, applied by a role shaped like production's `DB_USER` (non-superuser,
 *  NOBYPASSRLS, owner of the schema), then exercised as that role, which FORCE ROW LEVEL SECURITY binds although it owns the tables. */
class V172IncrementalSyncNonSuperuserSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var pg: EmbeddedPostgres = _
  private var url: String          = _
  private var before               = ""

  private val owner    = UUID.randomUUID().toString
  private val stranger = UUID.randomUUID().toString
  private val earlier  = UUID.randomUUID().toString
  private val source   = UUID.randomUUID().toString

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
    flyway.target("170").load().migrate()
    app { c =>
      exec(c, "SET ROLE helio_privileged")
      exec(c, s"INSERT INTO users (id, email, created_at) VALUES ('$owner'::uuid, 'o@v172.test', now()), ('$stranger'::uuid, 's@v172.test', now())")
      exec(c, s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                  VALUES ('$earlier', 'h', 'webhook', '{}', '$owner'::uuid, now(), now())""")
      exec(c, s"""INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows)
                  VALUES (gen_random_uuid(), '$earlier', 1, now(), 1, 9, '[{"a":1}]')""")
    }
    before = snapshot()
    flyway.target("latest").load().migrate()
  }

  override def afterAll(): Unit = if (pg != null) pg.close()

  private def snapshot(): String = app { c =>
    exec(c, "SET ROLE helio_privileged")
    scalar(c, s"SELECT (to_jsonb(p) - 'skipped_rows' - 'heap_bytes' - 'row_keys')::text FROM webhook_payloads p WHERE data_source_id = '$earlier'")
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

  "V172, applied by a non-superuser" should {
    "leave the existing delivery as it was, with nothing skipped and no price" in {
      snapshot() shouldBe before
      app { c =>
        exec(c, "SET ROLE helio_privileged")
        scalar(c, s"SELECT skipped_rows::text || ' ' || coalesce(heap_bytes::text, 'null') FROM webhook_payloads WHERE data_source_id = '$earlier'") shouldBe "0 null"
      }
    }

    "force row-level security on the state table and grant helio_privileged what it uses" in app { c =>
      scalar(c, "SELECT relforcerowsecurity FROM pg_class WHERE relname = 'source_row_state'") shouldBe "t"
      for (privilege <- Vector("SELECT", "INSERT", "UPDATE", "DELETE"))
        scalar(c, s"SELECT has_table_privilege('helio_privileged', 'source_row_state', '$privilege')") shouldBe "t"
    }

    "hold the owner's state, keep another user out and drop it with the source" in {
      as(owner) { c =>
        exec(c, s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                    VALUES ('$source', 'h', 'webhook', '{}', '$owner'::uuid, now(), now())""")
        exec(c, s"""INSERT INTO source_row_state (data_source_id, shape) VALUES ('$source', '{}'::jsonb)""")
        scalar(c, s"SELECT dropped_rows::text || ' ' || coalesce(last_dropped_at::text, 'null') FROM source_row_state WHERE data_source_id = '$source'") shouldBe "0 null"
      }
      as(stranger) { c =>
        scalar(c, "SELECT count(*) FROM source_row_state") shouldBe "0"
        exec(c, "DELETE FROM source_row_state") shouldBe 0
        an[SQLException] should be thrownBy exec(c, s"INSERT INTO source_row_state (data_source_id, shape) VALUES ('$earlier', '{}'::jsonb)")
      }
      app { c =>
        exec(c, "SET ROLE helio_privileged")
        exec(c, s"DELETE FROM data_sources WHERE id = '$source'") shouldBe 1
        scalar(c, "SELECT count(*) FROM source_row_state") shouldBe "0"
      }
    }
  }
}
