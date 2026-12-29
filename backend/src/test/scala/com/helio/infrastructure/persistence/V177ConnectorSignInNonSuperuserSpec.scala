package com.helio.infrastructure.persistence

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, DriverManager, SQLException}
import java.util.UUID

/** HEL-2275 D3: V177 applied by a role shaped like production's `DB_USER` (no BYPASSRLS), with the default privileges toward
 *  `helio_privileged` removed first, so only V177's own GRANT gives that role its rights. */
class V177ConnectorSignInNonSuperuserSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var pg: EmbeddedPostgres = _
  private var url: String          = _

  private val owner     = UUID.randomUUID().toString
  private val stranger  = UUID.randomUUID().toString
  private val connector = UUID.randomUUID().toString

  private val Tables = Vector("connector_oauth_states", "connector_oauth_grants")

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
    app { c => exec(c, "ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE ALL ON TABLES FROM helio_privileged"); () }
    flyway.target("latest").load().migrate()
    app { c =>
      exec(c, "SET ROLE helio_privileged")
      for (u <- Vector(owner, stranger)) exec(c, s"INSERT INTO users (id, email, created_at) VALUES ('$u'::uuid, '$u@v177.test', now())")
      exec(c, s"""INSERT INTO connectors (id, owner_id, name, kind, base_url, config, created_at, updated_at)
                  VALUES ('$connector'::uuid, '$owner'::uuid, 'c', 'rest_api', 'https://a.test', '{}', now(), now())""")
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
    try { val rs = s.executeQuery(sql); if (rs.next()) rs.getString(1) else null } finally s.close()
  }

  private def as[T](user: String)(body: Connection => T): T = app { c =>
    scalar(c, s"SELECT set_config('app.current_user_id', '$user', false)")
    body(c)
  }

  "V177, applied by a non-superuser" should {
    "force row-level security on both tables" in app { c =>
      for (table <- Tables) scalar(c, s"SELECT relforcerowsecurity FROM pg_class WHERE relname = '$table'") shouldBe "t"
    }

    "grant helio_privileged the four row privileges on both tables by its own GRANT" in app { c =>
      for (table <- Tables; privilege <- Vector("SELECT", "INSERT", "UPDATE", "DELETE"))
        withClue(s"$table $privilege: ") {
          scalar(c, s"SELECT has_table_privilege('helio_privileged', '$table', '$privilege')") shouldBe "t"
        }
    }

    "let the owner write and read, keep another user out, and drop both rows with the Connector" in {
      as(owner) { c =>
        exec(c, s"""INSERT INTO connector_oauth_states (state, user_id, connector_id, bound_to, code_verifier, expires_at)
                    VALUES ('s1', '$owner'::uuid, '$connector'::uuid, 'b', 'v', now() + interval '5 minutes')""")
        exec(c, s"""INSERT INTO connector_oauth_grants (connector_id, user_id, bound_to, generation)
                    VALUES ('$connector'::uuid, '$owner'::uuid, 'b', gen_random_uuid())""")
      }
      as(stranger) { c =>
        for (table <- Tables) scalar(c, s"SELECT count(*) FROM $table") shouldBe "0"
        an[SQLException] should be thrownBy exec(c,
          s"""INSERT INTO connector_oauth_states (state, user_id, connector_id, bound_to, code_verifier, expires_at)
              VALUES ('s2', '$owner'::uuid, '$connector'::uuid, 'b', 'v', now())""")
      }
      as(owner) { c =>
        exec(c, s"DELETE FROM connectors WHERE id = '$connector'::uuid")
        for (table <- Tables) scalar(c, s"SELECT count(*) FROM $table") shouldBe "0"
      }
    }
  }
}
