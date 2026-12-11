package com.helio.infrastructure.persistence

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2035: V158 RLS on `resource_folders` and `resource_folder_assignments`, run as NOSUPERUSER NOBYPASSRLS roles --
 *  the superuser test DB used by route specs bypasses every policy (MISTAKES.md), so only this spec proves them. Run for
 *  a non-owner role and for the TABLE OWNER (the only way FORCE ROW LEVEL SECURITY is exercised). */
class ResourceFolderRlsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {
  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres = _
  private var superDb, privDb, appDb, ownerRoleDb: JdbcBackend.Database = _
  private var ctx, ownerCtx: DbContext = _
  private var userA, userB: String = _
  private var pipeA, pipeB: String = _
  private def await[T](f: Future[T]): T = Await.result(f, 30.seconds)

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val ds = pg.getPostgresDatabase
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    val c = ds.getConnection
    try {
      val s = c.createStatement()
      s.execute("CREATE ROLE rls_app NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOLOGIN")
      s.execute("CREATE ROLE rls_owner NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOLOGIN")
      s.execute("GRANT rls_app TO postgres"); s.execute("GRANT rls_owner TO postgres")
      s.execute("GRANT USAGE ON SCHEMA public TO rls_app, rls_owner")
      s.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO rls_app, rls_owner")
      RlsTestRoleGrants.grantAndProve(s.getConnection, "rls_app")
      RlsTestRoleGrants.grantAndProve(s.getConnection, "rls_owner")
      s.execute("ALTER TABLE resource_folders OWNER TO rls_owner")
      s.execute("ALTER TABLE resource_folder_assignments OWNER TO rls_owner")
      s.close()
    } finally c.close()
    def pool(role: Option[String]) = {
      val cfg = new HikariConfig(); cfg.setDataSource(ds); cfg.setMaximumPoolSize(6)
      role.foreach(r => cfg.setConnectionInitSql(s"SET ROLE $r"))
      JdbcBackend.Database.forDataSource(new HikariDataSource(cfg), Some(6))
    }
    superDb = pool(None); privDb = pool(Some("helio_privileged")); appDb = pool(Some("rls_app")); ownerRoleDb = pool(Some("rls_owner"))
    ctx = new DbContext(appDb, privDb); ownerCtx = new DbContext(ownerRoleDb, privDb)
    userA = UUID.randomUUID().toString; userB = UUID.randomUUID().toString
    pipeA = UUID.randomUUID().toString; pipeB = UUID.randomUUID().toString
    await(superDb.run(DBIO.seq(
      sqlu"INSERT INTO users (id, email, created_at) VALUES ($userA::uuid, ${s"$userA@example.test"}, now())",
      sqlu"INSERT INTO users (id, email, created_at) VALUES ($userB::uuid, ${s"$userB@example.test"}, now())",
      sqlu"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipeA, 'a', $userA::uuid, now(), now())",
      sqlu"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipeB, 'b', $userB::uuid, now(), now())")))
  }
  override def afterAll(): Unit = { appDb.close(); ownerRoleDb.close(); privDb.close(); superDb.close(); pg.close() }

  private def roleFlags(db: JdbcBackend.Database) =
    await(db.run(sql"SELECT current_user, rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user".as[(String, Boolean, Boolean)].head))

  for ((label, dbf, ctxf) <- Seq(("rls_app (non-owner)", () => appDb, () => ctx), ("rls_owner (TABLE OWNER, FORCE matters)", () => ownerRoleDb, () => ownerCtx))) {
    s"V158 resource folder tables under $label" should {
      "run as NOSUPERUSER NOBYPASSRLS" in {
        val (_, su, by) = roleFlags(dbf()); su shouldBe false; by shouldBe false
      }
      "have RLS enabled and forced with one owner policy each, with a WITH CHECK" in {
        for (t <- Seq("resource_folders", "resource_folder_assignments")) {
          val flags = await(dbf().run(sql"SELECT relrowsecurity, relforcerowsecurity FROM pg_class WHERE relname = $t".as[(Boolean, Boolean)].head))
          flags shouldBe ((true, true))
          val pol = await(dbf().run(sql"SELECT policyname, with_check FROM pg_policies WHERE tablename = $t".as[(String, Option[String])]))
          pol.map(_._1) shouldBe Vector(s"${t}_owner")
          pol.head._2 should not be empty
        }
      }
      "hide another user's folders and filings, refuse cross-user insert/update, and refuse no-context access" in {
        val fa = UUID.randomUUID().toString; val fb = UUID.randomUUID().toString
        await(superDb.run(sqlu"DELETE FROM resource_folder_assignments")) // the two loop passes share fixtures
        await(ctxf().withUserContext(userA)(sqlu"INSERT INTO resource_folders (id, owner_id, kind, name) VALUES ($fa::uuid, $userA::uuid, 'pipeline', ${s"A-$fa"})")) shouldBe 1
        await(ctxf().withUserContext(userB)(sqlu"INSERT INTO resource_folders (id, owner_id, kind, name) VALUES ($fb::uuid, $userB::uuid, 'pipeline', ${s"B-$fb"})")) shouldBe 1
        await(ctxf().withUserContext(userA)(sqlu"INSERT INTO resource_folder_assignments (owner_id, kind, folder_id, pipeline_id) VALUES ($userA::uuid, 'pipeline', $fa::uuid, $pipeA)")) shouldBe 1

        val seenB = await(ctxf().withUserContext(userB)(sql"SELECT id::text FROM resource_folders".as[String]))
        seenB should contain(fb); seenB should not contain fa
        await(ctxf().withUserContext(userB)(sql"SELECT count(*) FROM resource_folder_assignments".as[Int].head)) shouldBe 0

        (the[Exception] thrownBy await(ctxf().withUserContext(userB)(
          sqlu"INSERT INTO resource_folders (id, owner_id, kind, name) VALUES (${UUID.randomUUID().toString}::uuid, $userA::uuid, 'pipeline', 'x')"))).getMessage should include("row-level security")
        (the[Exception] thrownBy await(ctxf().withUserContext(userB)(
          sqlu"INSERT INTO resource_folder_assignments (owner_id, kind, folder_id, pipeline_id) VALUES ($userA::uuid, 'pipeline', $fa::uuid, $pipeB)"))).getMessage should include("row-level security")

        await(ctxf().withUserContext(userB)(sqlu"UPDATE resource_folders SET name = 'hijack' WHERE id = $fa::uuid")) shouldBe 0
        await(ctxf().withUserContext(userB)(sqlu"DELETE FROM resource_folders WHERE id = $fa::uuid")) shouldBe 0
        (the[Exception] thrownBy await(ctxf().withUserContext(userA)(
          sqlu"UPDATE resource_folders SET owner_id = $userB::uuid WHERE id = $fa::uuid"))).getMessage should include("row-level security")

        the[Exception] thrownBy await(dbf().run(sql"SELECT count(*) FROM resource_folders".as[Int].head))

        await(superDb.run(sql"SELECT name FROM resource_folders WHERE id = $fa::uuid".as[String].head)) shouldBe s"A-$fa"
      }
      "make filing into another user's folder or another kind's folder impossible at the schema level (composite FK)" in {
        val fa = UUID.randomUUID().toString
        await(superDb.run(sqlu"INSERT INTO resource_folders (id, owner_id, kind, name) VALUES ($fa::uuid, $userA::uuid, 'pipeline', ${s"FK-$fa"})"))
        val otherUser = the[Exception] thrownBy await(superDb.run(
          sqlu"INSERT INTO resource_folder_assignments (owner_id, kind, folder_id, pipeline_id) VALUES ($userB::uuid, 'pipeline', $fa::uuid, $pipeB)"))
        otherUser.getMessage should include("foreign key")
        // The folder is a pipeline folder: a source filing into it is refused although the owner matches.
        val ds = UUID.randomUUID().toString
        await(superDb.run(sqlu"INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at) VALUES ($ds, 's', 'csv', '{}', $userA::uuid, now(), now())"))
        val otherKind = the[Exception] thrownBy await(superDb.run(
          sqlu"INSERT INTO resource_folder_assignments (owner_id, kind, folder_id, data_source_id) VALUES ($userA::uuid, 'source', $fa::uuid, $ds)"))
        otherKind.getMessage should include("foreign key")
      }
      "refuse a filing whose item column does not match its kind" in {
        val fa = UUID.randomUUID().toString
        await(superDb.run(sqlu"INSERT INTO resource_folders (id, owner_id, kind, name) VALUES ($fa::uuid, $userA::uuid, 'pipeline', ${s"CK-$fa"})"))
        val ex = the[Exception] thrownBy await(superDb.run(
          sqlu"INSERT INTO resource_folder_assignments (owner_id, kind, folder_id, data_source_id) VALUES ($userA::uuid, 'pipeline', $fa::uuid, 'nope')"))
        ex.getMessage should (include("check constraint") or include("foreign key"))
      }
    }
  }
}
