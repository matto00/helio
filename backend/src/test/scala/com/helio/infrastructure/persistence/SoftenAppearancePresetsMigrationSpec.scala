package com.helio.infrastructure.persistence

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, ResultSet}

/** V156 softens the dashboard appearance presets by rewriting `dashboards.appearance` only where the stored PAIR equals an old preset's pair.
 *  Run as the prod shape (a table-owning NOSUPERUSER NOBYPASSRLS role with no `app.current_user_id`), because `dashboards` is FORCE ROW LEVEL
 *  SECURITY and an unbracketed UPDATE as that role updates ZERO rows without an error. Counts are read over the superuser connection. */
class SoftenAppearancePresetsMigrationSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val Role  = "helio_migration_test"
  private val Db    = "soften_presets"
  private val Owner = "00000000-0000-0000-0000-0000000000b1"
  private lazy val pg: EmbeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

  private def superConn(db: String): Connection = pg.getDatabase("postgres", db).getConnection
  private def exec(c: Connection, sql: String): Unit = { val st = c.createStatement(); try st.execute(sql) finally st.close() }
  private def rows[T](c: Connection, sql: String)(f: ResultSet => T): Vector[T] = {
    val st = c.createStatement()
    try {
      val rs = st.executeQuery(sql)
      try Iterator.continually(rs).takeWhile(_.next()).map(f).toVector
      finally rs.close()
    } finally st.close()
  }
  private def flyway(target: Option[String]): Flyway = {
    val b = Flyway.configure().dataSource(pg.getJdbcUrl(Role, Db), Role, "test").locations("classpath:db/migration")
    target.foreach(t => b.target(MigrationVersion.fromVersion(t)))
    b.load()
  }

  /** old pair -> new pair, the whole table (the frontend presets are pinned to the new values by the migrationSync Jest test). */
  private val Table = Vector(
    ("#1a2035", "#1c2e4a", "#20232f", "#263040"),
    ("#0d2115", "#132a1e", "#121c16", "#18251e"),
    ("#1e1035", "#261540", "#20182d", "#281f36"),
    ("#2a1005", "#331508", "#22130d", "#291912"),
    ("#141824", "#1a2030", "#181a20", "#1f222b"),
    ("#061e20", "#0a2a2e", "#0c191a", "#122426"),
    ("#250e15", "#301220", "#201317", "#291920"),
    ("#1e1804", "#2a2208", "#18150a", "#221e10"),
    ("#ece4d3", "#f6efe1", "#e7e2d8", "#f2eee5"),
    ("#e0e6ef", "#eef2f8", "#e3e7ec", "#f0f2f6"),
    ("#e2eadd", "#eef3ea", "#e3e7e0", "#eef1ec"),
    ("#f0e2e5", "#f9edef", "#ede5e7", "#f7eff1")
  )

  private def insert(c: Connection, id: String, appearance: String): Unit =
    exec(c, s"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               |VALUES ('$id', '$id', 'u', '2020-01-01T00:00:00Z', '2020-01-02T00:00:00Z', '$appearance', '{}', '$Owner')""".stripMargin)

  private def appearance(c: Connection, id: String): String =
    rows(c, s"SELECT appearance::jsonb::text FROM dashboards WHERE id = '$id'")(_.getString(1)).head
  private def lastUpdated(c: Connection, id: String): String =
    rows(c, s"SELECT last_updated::text FROM dashboards WHERE id = '$id'")(_.getString(1)).head

  "V156, run as a non-superuser role under FORCE ROW LEVEL SECURITY" should {

    "rewrite an exact preset pair and leave custom, mixed, transparent and absent colours alone" in {
      val su = superConn("postgres")
      try {
        exec(su, s"CREATE ROLE $Role LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'test'")
        exec(su, "CREATE ROLE helio_privileged BYPASSRLS NOLOGIN")
        exec(su, s"GRANT helio_privileged TO $Role WITH ADMIN OPTION")
        exec(su, s"CREATE DATABASE $Db")
      } finally su.close()
      val c = superConn(Db)
      try {
        exec(c, s"ALTER SCHEMA public OWNER TO $Role")
        exec(c, s"GRANT CREATE, USAGE ON SCHEMA public TO $Role")
        flyway(Some("155")).migrate()
        exec(c, s"INSERT INTO users (id, email) VALUES ('$Owner', 'u@example.test')")

        Table.zipWithIndex.foreach { case ((ob, og, _, _), i) =>
          // Upper-case hex and an extra key: the match is case-insensitive and other keys survive.
          insert(c, s"preset-$i", s"""{"background":"${ob.toUpperCase}","gridBackground":"$og","extra":"keep"}""")
        }
        insert(c, "custom", """{"background":"#123456","gridBackground":"#654321"}""")
        insert(c, "mixed-bg", """{"background":"#1a2035","gridBackground":"#654321"}""")
        insert(c, "mixed-grid", """{"background":"#123456","gridBackground":"#1c2e4a"}""")
        insert(c, "cross-pair", """{"background":"#1a2035","gridBackground":"#132a1e"}""")
        insert(c, "transparent", """{"background":"transparent","gridBackground":"transparent"}""")
        insert(c, "half-transparent", """{"background":"#1a2035","gridBackground":"transparent"}""")
        insert(c, "no-keys", """{}""")
        insert(c, "json-null", """null""")
        insert(c, "already-new", """{"background":"#20232f","gridBackground":"#263040"}""")
        val before = lastUpdated(c, "preset-0")

        rows(c, s"SELECT rolsuper, rolbypassrls FROM pg_roles WHERE rolname = '$Role'")(r => (r.getBoolean(1), r.getBoolean(2))) shouldBe Vector((false, false))
        rows(c, "SELECT relforcerowsecurity FROM pg_class WHERE relname = 'dashboards' AND relkind = 'r'")(_.getBoolean(1)) shouldBe Vector(true)
        val untouched = Vector("custom", "mixed-bg", "mixed-grid", "cross-pair", "transparent", "half-transparent", "no-keys", "json-null", "already-new")
        val untouchedBefore = untouched.map(id => id -> appearance(c, id)).toMap

        flyway(None).migrate()

        Table.zipWithIndex.foreach { case ((_, _, nb, ng), i) =>
          withClue(s"preset-$i: ") {
            val a = appearance(c, s"preset-$i")
            a should include(s""""background": "$nb"""")
            a should include(s""""gridBackground": "$ng"""")
            a should include(""""extra": "keep"""")
          }
        }
        untouched.foreach(id => withClue(s"$id: ")(appearance(c, id) shouldBe untouchedBefore(id)))
        withClue("last_updated is not touched: ") { lastUpdated(c, "preset-0") shouldBe before }
        withClue("FORCE ROW LEVEL SECURITY is restored: ") {
          rows(c, "SELECT relforcerowsecurity FROM pg_class WHERE relname = 'dashboards' AND relkind = 'r'")(_.getBoolean(1)) shouldBe Vector(true)
        }
      } finally c.close()
    }
  }

  override def afterAll(): Unit = {
    try pg.close()
    finally super.afterAll()
  }
}
