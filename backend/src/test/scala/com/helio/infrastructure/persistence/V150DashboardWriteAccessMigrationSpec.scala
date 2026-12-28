package com.helio.infrastructure.persistence

import com.helio.testkit.VerifiedEmbeddedPostgres
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.sql.{Connection, DriverManager}

/** HEL-1898 / MISTAKES.md "RLS policies never run in dev or CI": V150 (`helio_dashboard_write_access`) applied the way
 *  production applies it, as a non-superuser, non-BYPASSRLS role that owns the schema (`helio_migration_test`, shaped like
 *  `helio`), then called as that same role under a THIRD user's context. The function exists to read a grant the caller
 *  cannot see, so the spec proves it under REAL RLS: a plain read of `resource_permissions` by the same role shows nothing,
 *  the function still answers `editor`. */
class V150DashboardWriteAccessMigrationSpec extends AnyWordSpec with Matchers {

  private def withDb[A](body: (() => Connection, String) => A): A = {
    val pg = VerifiedEmbeddedPostgres.startEmpty(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    try {
      val superConn = pg.getPostgresDatabase.getConnection
      try {
        val st = superConn.createStatement()
        st.execute("CREATE ROLE helio_migration_test LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD 'test'")
        st.execute("ALTER SCHEMA public OWNER TO helio_migration_test")
        st.execute("GRANT CREATE, USAGE ON SCHEMA public TO helio_migration_test")
        st.execute("CREATE ROLE helio_privileged BYPASSRLS NOLOGIN")
        st.execute("GRANT helio_privileged TO helio_migration_test WITH ADMIN OPTION")
        st.close()
      } finally superConn.close()
      val url = pg.getJdbcUrl("helio_migration_test", "postgres")
      val result = Flyway.configure().dataSource(url, "helio_migration_test", "test").locations("classpath:db/migration").load().migrate()
      result.success shouldBe true
      body(() => pg.getPostgresDatabase.getConnection, url)
    } finally pg.close()
  }

  private def connect(url: String): Connection = DriverManager.getConnection(url, "helio_migration_test", "test")

  private def run(conn: Connection, sql: String): Unit = { val s = conn.createStatement(); try s.execute(sql) finally s.close() }

  private def scalar(conn: Connection, sql: String): String = {
    val s = conn.createStatement()
    try { val rs = s.executeQuery(sql); rs.next(); rs.getString(1) } finally s.close()
  }

  private val Fn = "helio_dashboard_write_access(text,uuid)"

  "V150 applied as a non-superuser role that owns the schema" should {
    "create helio_dashboard_write_access as a SECURITY DEFINER function owned by helio_privileged with row security off, executable by the migrating role only" in withDb { (_, url) =>
      val conn = connect(url)
      try {
        scalar(conn, "SELECT prosecdef::text FROM pg_proc WHERE proname='helio_dashboard_write_access'") shouldBe "true"
        scalar(conn, "SELECT proowner::regrole::text FROM pg_proc WHERE proname='helio_dashboard_write_access'") shouldBe "helio_privileged"
        scalar(conn, s"SELECT has_function_privilege('public','$Fn','EXECUTE')::text") shouldBe "false"
        scalar(conn, s"SELECT has_function_privilege('helio_migration_test','$Fn','EXECUTE')::text") shouldBe "true"
        val config = scalar(conn, "SELECT array_to_string(proconfig, ',') FROM pg_proc WHERE proname='helio_dashboard_write_access'")
        config should include("row_security=off")
        config should include("search_path=pg_catalog, public")
      } finally conn.close()
    }

    "answer a grant the calling role cannot see under RLS, for every state" in withDb { (admin, url) =>
      val u1 = "00000000-0000-0000-0000-0000000000c1"; val u2 = "00000000-0000-0000-0000-0000000000c2"
      val u3 = "00000000-0000-0000-0000-0000000000c3"; val u4 = "00000000-0000-0000-0000-0000000000c4"
      val u5 = "00000000-0000-0000-0000-0000000000c5"
      val seedConn = admin()
      try {
        run(seedConn, s"INSERT INTO users (id,email,created_at,updated_at,tier) VALUES ('$u1','1@x',now(),now(),'owner'),('$u2','2@x',now(),now(),'owner'),('$u3','3@x',now(),now(),'owner'),('$u4','4@x',now(),now(),'owner'),('$u5','5@x',now(),now(),'owner')")
        run(seedConn, s"""INSERT INTO dashboards (id,name,created_by,created_at,last_updated,appearance,layout,owner_id) VALUES
          ('d-priv','n','u',now(),now(),'{}','{"lg":[],"md":[],"sm":[],"xs":[]}','$u1'),
          ('d-pub','n','u',now(),now(),'{}','{"lg":[],"md":[],"sm":[],"xs":[]}','$u1')""")
        run(seedConn, s"""INSERT INTO resource_permissions (resource_type,resource_id,grantee_id,role) VALUES
          ('dashboard','d-priv','$u2','editor'),('dashboard','d-priv','$u3','viewer'),('dashboard','d-pub',NULL,'viewer')""")
      } finally seedConn.close()
      val conn = connect(url)
      try {
        // u5 is a third user: as that user this role sees none of the grants (resource_permissions is row-level secured).
        run(conn, s"SELECT set_config('app.current_user_id','$u5',false)")
        scalar(conn, "SELECT count(*) FROM resource_permissions") shouldBe "0"
        def access(dashboard: String, user: String) = scalar(conn, s"SELECT helio_dashboard_write_access('$dashboard', '$user'::uuid)")
        access("d-priv", u1) shouldBe "owner"
        access("d-priv", u2) shouldBe "editor"
        access("d-priv", u3) shouldBe "viewer"
        access("d-priv", u4) shouldBe "no_access"
        access("d-pub", u4) shouldBe "no_access_public"
        access("d-gone", u1) shouldBe "gone"
      } finally conn.close()
    }
  }
}
