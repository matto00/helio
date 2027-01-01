package com.helio.infrastructure.persistence

import com.helio.infrastructure.persistence.alerts.AlertInboxRepository
import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.GetResult

import java.sql.{Connection, DriverManager, SQLException, Types}
import java.util.UUID

/** HEL-517 D1: V181 applied by a role shaped like production's `DB_USER` (no superuser, no BYPASSRLS), with the default
 *  privileges toward `helio_privileged` removed first. Stored events get no inbox entry, the owner policy holds against
 *  that role, and the unread count is served by its partial index. */
class V181AlertInboxNonSuperuserSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private var pg: EmbeddedPostgres = _
  private var url: String          = _

  private val owner    = UUID.randomUUID().toString
  private val stranger = UUID.randomUUID().toString
  private val event    = "v181-event"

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
    flyway.target("180").load().migrate()
    app { c => exec(c, "ALTER DEFAULT PRIVILEGES IN SCHEMA public REVOKE ALL ON TABLES FROM helio_privileged"); () }
    // A firing event stored before the inbox exists. Replica mode skips the FKs to the pipeline chain it does not need.
    seed { c =>
      for (u <- Vector(owner, stranger)) exec(c, s"INSERT INTO users (id, email, created_at) VALUES ('$u'::uuid, '$u@v181.test', now())")
      exec(c, s"""INSERT INTO alert_rules (id, owner_id, metric, condition, name, enabled, severity, created_at, updated_at, target_output_id)
                  VALUES ('v181-rule', '$owner'::uuid, 'm', '{}', 'r', true, 'info', now(), now(), 'v181-output')""")
      insertEvent(c, event, owner)
      ()
    }
    flyway.target("latest").load().migrate()
  }

  override def afterAll(): Unit = if (pg != null) pg.close()

  private def withConn[T](c: Connection)(body: Connection => T): T = try body(c) finally c.close()
  private def app[T](body: Connection => T): T                     = withConn(DriverManager.getConnection(url, "helio_migration_test", "test"))(body)

  /** Superuser, FKs and triggers off. */
  private def seed[T](body: Connection => T): T = withConn(pg.getPostgresDatabase.getConnection) { c =>
    exec(c, "SET session_replication_role = replica")
    try body(c) finally { exec(c, "SET session_replication_role = origin"); () }
  }

  private def insertEvent(c: Connection, id: String, ownerId: String): Int =
    exec(c, s"""INSERT INTO alert_events (id, alert_rule_id, owner_id, value, severity, state, first_fired_at, last_evaluated_at, target_output_id)
                VALUES ('$id', 'v181-rule', '$ownerId'::uuid, '1', 'info', 'firing', now(), now(), 'v181-output')""")

  private def exec(c: Connection, sql: String): Int = {
    val s = c.createStatement()
    try { if (s.execute(sql)) 0 else s.getUpdateCount } finally s.close()
  }

  private def scalar(c: Connection, sql: String): String = {
    val s = c.createStatement()
    try { val rs = s.executeQuery(sql); if (rs.next()) rs.getString(1) else null } finally s.close()
  }

  private def as[T](user: String)(body: Connection => T): T = app { c =>
    scalar(c, s"SELECT set_config('app.current_user_id', '$user', false)")
    body(c)
  }

  private def refusal(body: => Any): String = intercept[SQLException](body).getSQLState

  "V181, applied by a non-superuser" should {

    "create no entry for events stored before it" in seed { c =>
      scalar(c, "SELECT count(*) FROM alert_events") shouldBe "1"
      scalar(c, "SELECT count(*) FROM alert_inbox_entries") shouldBe "0"
    }

    "force row-level security and grant helio_privileged by its own GRANT" in app { c =>
      scalar(c, "SELECT relforcerowsecurity FROM pg_class WHERE relname = 'alert_inbox_entries'") shouldBe "t"
      for (privilege <- Vector("SELECT", "INSERT", "UPDATE", "DELETE"))
        scalar(c, s"SELECT has_table_privilege('helio_privileged', 'alert_inbox_entries', '$privilege')") shouldBe "t"
    }

    "keep another user from reading, changing, deleting or inserting the owner's entry" in {
      // The role the policy is tested with has neither attribute that would skip it.
      app(c => scalar(c, "SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname = current_user")) shouldBe "f"
      as(owner)(c => exec(c,
        s"INSERT INTO alert_inbox_entries (alert_event_id, owner_id, delivered_at) VALUES ('$event', '$owner'::uuid, now())")) shouldBe 1

      as(stranger) { c =>
        scalar(c, "SELECT count(*) FROM alert_inbox_entries") shouldBe "0"
        exec(c, "UPDATE alert_inbox_entries SET read_at = now()") shouldBe 0
        exec(c, "DELETE FROM alert_inbox_entries") shouldBe 0
      }
      seed(c => { insertEvent(c, "v181-event-2", owner); () })
      as(stranger)(c => refusal(exec(c,
        s"INSERT INTO alert_inbox_entries (alert_event_id, owner_id, delivered_at) VALUES ('v181-event-2', '$owner'::uuid, now())"))) shouldBe "42501"
      as(owner)(c => scalar(c, "SELECT count(*) FROM alert_inbox_entries WHERE read_at IS NULL")) shouldBe "1"
    }

    "serve the unread count from its partial index on a filled table" in {
      seed { c =>
        exec(c, s"""INSERT INTO alert_inbox_entries (alert_event_id, owner_id, delivered_at, read_at)
                    SELECT 'bulk-' || n, CASE WHEN n % 10 = 0 THEN '$owner'::uuid ELSE gen_random_uuid() END,
                           now() - n * interval '1 minute', CASE WHEN n % 100 = 0 THEN NULL ELSE now() END
                    FROM generate_series(1, 20000) n""")
        exec(c, "ANALYZE alert_inbox_entries")
        ()
      }
      val sql = AlertInboxRepository.statusQuery(owner, None).as[String](GetResult.GetString).statements.head
      val plan = as(owner) { c =>
        val statement = c.prepareStatement(s"EXPLAIN $sql")
        try {
          statement.setNull(1, Types.VARCHAR)
          statement.setString(2, owner)
          val rs = statement.executeQuery()
          Iterator.continually(rs).takeWhile(_.next()).map(_.getString(1)).mkString("\n")
        } finally statement.close()
      }
      withClue(plan)(plan should include("idx_alert_inbox_entries_unread"))
    }
  }
}
