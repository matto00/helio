package com.helio.infrastructure.persistence

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, DriverManager, SQLException}
import java.util.UUID

/** HEL-609 task 2.1: the whole migration chain, V176 included, applied by a role shaped like production's `DB_USER` (non-superuser,
 *  NOBYPASSRLS, owner of the schema), then exercised as that role, which FORCE ROW LEVEL SECURITY binds although it owns the tables. */
class V176WebhookRowKeysNonSuperuserSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var pg: EmbeddedPostgres = _
  private var url: String          = _
  private var before               = ""

  private val owner    = UUID.randomUUID().toString
  private val stranger = UUID.randomUUID().toString
  private val earlier  = UUID.randomUUID().toString
  private val source   = UUID.randomUUID().toString

  private val Added = "'row_keys' - 'left_out_rows' - 'replaced_rows' - 'rows_without_key' - 'repeated_deliveries' - " +
    "'deliveries_without_id' - 'repeats_known_since' - 'last_unchanged_at'"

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
    flyway.target("175").load().migrate()
    app { c =>
      exec(c, "SET ROLE helio_privileged")
      exec(c, s"INSERT INTO users (id, email, created_at) VALUES ('$owner'::uuid, 'o@v176.test', now()), ('$stranger'::uuid, 's@v176.test', now())")
      exec(c, s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                  VALUES ('$earlier', 'h', 'webhook', '{}', '$owner'::uuid, now(), now())""")
      exec(c, s"""INSERT INTO webhook_payloads (id, data_source_id, seq, received_at, row_count, byte_count, rows)
                  VALUES (gen_random_uuid(), '$earlier', 1, now(), 1, 9, '[{"a":1}]')""")
      exec(c, s"""INSERT INTO source_row_state (data_source_id, shape, dropped_rows) VALUES ('$earlier', '{}'::jsonb, 4)""")
    }
    before = snapshot()
    // To V176 itself: a later migration adds columns of its own to these tables.
    flyway.target("176").load().migrate()
  }

  override def afterAll(): Unit = if (pg != null) pg.close()

  private def snapshot(): String = app { c =>
    exec(c, "SET ROLE helio_privileged")
    scalar(c, s"SELECT (to_jsonb(p) - $Added)::text FROM webhook_payloads p WHERE data_source_id = '$earlier'") +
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

  private def insertId(sourceId: String, n: Int) =
    s"INSERT INTO source_delivery_ids (data_source_id, id_hash, n) VALUES ('$sourceId', int8send($n::bigint), $n)"

  "V176, applied by a non-superuser" should {
    "leave the existing rows as they were, with no hashes and counts of zero" in {
      snapshot() shouldBe before
      app { c =>
        exec(c, "SET ROLE helio_privileged")
        scalar(c, s"SELECT coalesce(row_keys::text, 'null') FROM webhook_payloads WHERE data_source_id = '$earlier'") shouldBe "null"
        scalar(c, s"""SELECT (left_out_rows + replaced_rows + rows_without_key + repeated_deliveries + deliveries_without_id)::text ||
                        coalesce(repeats_known_since::text, ' none') || coalesce(last_unchanged_at::text, ' none')
                      FROM source_row_state WHERE data_source_id = '$earlier'""") shouldBe "0 none none"
      }
    }

    "force row-level security on the id table and grant helio_privileged what it uses" in app { c =>
      scalar(c, "SELECT relforcerowsecurity FROM pg_class WHERE relname = 'source_delivery_ids'") shouldBe "t"
      for (privilege <- Vector("SELECT", "INSERT", "UPDATE", "DELETE"))
        scalar(c, s"SELECT has_table_privilege('helio_privileged', 'source_delivery_ids', '$privilege')") shouldBe "t"
    }

    "hold the owner's ids, keep another user out and drop them with the source" in {
      as(owner) { c =>
        exec(c, s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                    VALUES ('$source', 'h', 'webhook', '{}', '$owner'::uuid, now(), now())""")
        exec(c, insertId(source, 1))
        scalar(c, "SELECT count(*) FROM source_delivery_ids") shouldBe "1"
      }
      as(stranger) { c =>
        scalar(c, "SELECT count(*) FROM source_delivery_ids") shouldBe "0"
        exec(c, "DELETE FROM source_delivery_ids") shouldBe 0
        an[SQLException] should be thrownBy exec(c, insertId(source, 2))
        exec(c, s"UPDATE source_row_state SET left_out_rows = 9 WHERE data_source_id = '$earlier'") shouldBe 0
      }
      app { c =>
        exec(c, "SET ROLE helio_privileged")
        exec(c, s"DELETE FROM data_sources WHERE id = '$source'") shouldBe 1
        scalar(c, "SELECT count(*) FROM source_delivery_ids") shouldBe "0"
      }
    }
  }
}
