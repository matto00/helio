package com.helio.infrastructure.persistence

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, DriverManager, SQLException}
import java.util.UUID

/** HEL-2257 task 2.1: V171 applied by a role shaped like production's `DB_USER`, with the default privileges toward `helio_privileged` removed
 *  first, so only V171's own GRANT can give the background validation claim its rights. */
class V171TwitchGrantNonSuperuserSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var pg: EmbeddedPostgres = _
  private var url: String          = _

  private val owner    = UUID.randomUUID().toString
  private val stranger = UUID.randomUUID().toString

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
    flyway.target("169").load().migrate()
    app { c => exec(c, "ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE ALL ON TABLES FROM helio_privileged"); () }
    flyway.target("latest").load().migrate()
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
    try { val rs = s.executeQuery(sql); if (rs.next()) rs.getString(1) else null } finally s.close()
  }

  private def as[T](user: String)(body: Connection => T): T = app { c =>
    scalar(c, s"SELECT set_config('app.current_user_id', '$user', false)")
    body(c)
  }

  "V171, applied by a non-superuser" should {
    "apply after V170 and keep every kind V170 allows, plus twitch" in app { c =>
      scalar(c, "SELECT string_agg(version, ',' ORDER BY installed_rank) FROM flyway_schema_history WHERE version IN ('169', '170', '171')") shouldBe
        "169,170,171"
      val check = scalar(c, "SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'data_sources_source_type_check'")
      // The database is at the latest version, so later migrations' kinds follow V171's (HEL-542: V175 adds `snowflake`, also as a non-superuser).
      "'([a-z0-9_]+)'".r.findAllMatchIn(check).map(_.group(1)).toVector shouldBe
        Vector("rest_api", "csv", "dataset", "sql", "text", "pdf", "image", "bigquery", "gcs", "s3", "webhook", "twitch", "snowflake")
    }

    "force row-level security on both tables" in app { c =>
      for (table <- Vector("twitch_grants", "twitch_grant_states"))
        scalar(c, s"SELECT relforcerowsecurity FROM pg_class WHERE relname = '$table'") shouldBe "t"
    }

    "grant helio_privileged exactly SELECT and UPDATE on twitch_grants and nothing on the states" in app { c =>
      def has(table: String, privilege: String) = scalar(c, s"SELECT has_table_privilege('helio_privileged', '$table', '$privilege')")
      has("twitch_grants", "SELECT") shouldBe "t"
      has("twitch_grants", "UPDATE") shouldBe "t"
      has("twitch_grants", "INSERT") shouldBe "f"
      has("twitch_grants", "DELETE") shouldBe "f"
      has("twitch_grant_states", "SELECT") shouldBe "f"
    }

    "let the owner write, keep another user out, and let helio_privileged claim a due grant" in {
      app { c =>
        exec(c, "SET ROLE helio_privileged")
        for (u <- Vector(owner, stranger)) exec(c, s"INSERT INTO users (id, email, created_at, tier) VALUES ('$u'::uuid, '$u@v171.test', now(), 'owner')")
      }
      as(owner) { c =>
        exec(c, s"""INSERT INTO twitch_grants (user_id, twitch_user_id, login, scopes, access_expires_at)
                    VALUES ('$owner'::uuid, '1', 'l', 's', now() + interval '1 hour')""")
        exec(c, s"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
                    VALUES ('${UUID.randomUUID()}', 't', 'twitch', '{}', '$owner'::uuid, now(), now())""")
      }
      as(stranger) { c =>
        scalar(c, "SELECT count(*) FROM twitch_grants") shouldBe "0"
        an[SQLException] should be thrownBy exec(c, s"INSERT INTO twitch_grants (user_id, twitch_user_id, login, scopes) VALUES ('$owner'::uuid, '1', 'l', 's')")
      }
      app { c =>
        exec(c, "SET ROLE helio_privileged")
        scalar(c, s"""UPDATE twitch_grants g SET validation_claim_id = gen_random_uuid() WHERE g.user_id = (
                        SELECT tg.user_id FROM twitch_grants tg JOIN users u ON u.id = tg.user_id WHERE u.tier IN ('owner')
                        FOR UPDATE OF tg SKIP LOCKED LIMIT 1) RETURNING g.user_id::text""") shouldBe owner
      }
    }
  }
}
