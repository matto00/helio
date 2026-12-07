package com.helio.infrastructure.persistence

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, ResultSet}

/** HEL-1864 D7 / owner ruling 1: the grandfathering migration writes `"tlsMode":"insecure"` onto every existing SQL source and touches nothing
 *  else. Run as the prod shape (a table-owning NOSUPERUSER NOBYPASSRLS role that never sets `app.current_user_id`) because `data_sources` is
 *  FORCE ROW LEVEL SECURITY: a superuser would pass without the NO FORCE / FORCE bracket, and an unbracketed UPDATE as this role updates ZERO rows
 *  without an error. Every count is read over the superuser connection, which RLS cannot hide anything from. */
class SqlSourcesTlsModeGrandfatherMigrationSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private val Role  = "helio_migration_test"
  private val Db    = "tls_grandfather"
  private val Owner = "00000000-0000-0000-0000-0000000000a1"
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

  private def insert(c: Connection, id: String, tpe: String, config: String): Unit =
    exec(c, s"""INSERT INTO data_sources (id, name, source_type, config, created_at, updated_at, owner_id)
               |VALUES ('$id', '$id', '$tpe', '$config'::jsonb, now(), now(), '$Owner')""".stripMargin)

  private def config(c: Connection, id: String): String = rows(c, s"SELECT config::text FROM data_sources WHERE id = '$id'")(_.getString(1)).head

  "the grandfather migration, run as a non-superuser role under FORCE ROW LEVEL SECURITY" should {

    "set tlsMode insecure on every SQL source lacking it, keep an already-set one, and touch no other source type" in {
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
        flyway(Some("154")).migrate()
        exec(c, s"INSERT INTO users (id, email) VALUES ('$Owner', 'u@example.test')")
        insert(c, "sql-old-1", "sql", """{"dialect":"postgresql","host":"h","port":5432,"database":"d","user":"u","password":"p","query":"SELECT 1"}""")
        insert(c, "sql-old-2", "sql", """{"dialect":"mysql","host":"h","port":3306,"database":"d","user":"u","password":"p","query":"SELECT 1","rowCap":5}""")
        insert(c, "sql-set", "sql", """{"dialect":"postgresql","host":"h","port":5432,"database":"d","user":"u","password":"p","query":"SELECT 1","tlsMode":"verify"}""")
        insert(c, "csv-1", "csv", """{"path":"x.csv"}""")

        // The role is the prod shape: not a superuser, no BYPASSRLS, and the table is FORCE RLS before the migration.
        rows(c, s"SELECT rolsuper, rolbypassrls FROM pg_roles WHERE rolname = '$Role'")(r => (r.getBoolean(1), r.getBoolean(2))) shouldBe Vector((false, false))
        rows(c, "SELECT relforcerowsecurity FROM pg_class WHERE relname = 'data_sources' AND relkind = 'r'")(_.getBoolean(1)) shouldBe Vector(true)

        flyway(None).migrate()

        withClue("sql-old-1: ") { config(c, "sql-old-1") should include(""""tlsMode": "insecure"""") }
        withClue("sql-old-2: ") { config(c, "sql-old-2") should include(""""tlsMode": "insecure"""") }
        config(c, "sql-old-2") should include(""""rowCap": 5""")
        withClue("an already-set value is untouched: ") { config(c, "sql-set") should include(""""tlsMode": "verify"""") }
        withClue("a non-SQL source is untouched: ") { config(c, "csv-1") should not include "tlsMode" }
        withClue("FORCE ROW LEVEL SECURITY is restored: ") {
          rows(c, "SELECT relforcerowsecurity FROM pg_class WHERE relname = 'data_sources' AND relkind = 'r'")(_.getBoolean(1)) shouldBe Vector(true)
        }
      } finally c.close()
    }
  }

  override def afterAll(): Unit = {
    try pg.close()
    finally super.afterAll()
  }
}
