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

/** HEL-2043: V162 RLS on `assistant_proposal_outcomes`, run as NOSUPERUSER NOBYPASSRLS roles (the superuser test DB the
 *  route specs use bypasses every policy, MISTAKES.md), for a non-owner role and for the TABLE OWNER (the only way FORCE
 *  ROW LEVEL SECURITY is exercised). */
class AssistantProposalOutcomeRlsSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {
  private implicit val ec: ExecutionContext = ExecutionContext.global
  private var pg: EmbeddedPostgres = _
  private var superDb, privDb, appDb, ownerRoleDb: JdbcBackend.Database = _
  private var ctx, ownerCtx: DbContext = _
  private var userA, userB: String = _
  private var convA, convB: String = _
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
      s.execute("ALTER TABLE assistant_proposal_outcomes OWNER TO rls_owner")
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
    convA = UUID.randomUUID().toString; convB = UUID.randomUUID().toString
    await(superDb.run(DBIO.seq(
      sqlu"INSERT INTO users (id, email, created_at) VALUES ($userA::uuid, ${s"$userA@example.test"}, now())",
      sqlu"INSERT INTO users (id, email, created_at) VALUES ($userB::uuid, ${s"$userB@example.test"}, now())",
      sqlu"INSERT INTO assistant_conversations (id, owner_id, title, gcs_body_ref) VALUES ($convA, $userA::uuid, 'a', 'x')",
      sqlu"INSERT INTO assistant_conversations (id, owner_id, title, gcs_body_ref) VALUES ($convB, $userB::uuid, 'b', 'y')")))
  }
  override def afterAll(): Unit = { appDb.close(); ownerRoleDb.close(); privDb.close(); superDb.close(); pg.close() }

  for ((label, dbf, ctxf) <- Seq(("rls_app (non-owner)", () => appDb, () => ctx), ("rls_owner (TABLE OWNER, FORCE matters)", () => ownerRoleDb, () => ownerCtx))) {
    s"V162 assistant_proposal_outcomes under $label" should {
      "run as NOSUPERUSER NOBYPASSRLS" in {
        val (_, su, by) = await(dbf().run(sql"SELECT current_user, rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user".as[(String, Boolean, Boolean)].head))
        su shouldBe false; by shouldBe false
      }
      "have RLS enabled and forced with one owner policy that has a WITH CHECK" in {
        val t = "assistant_proposal_outcomes"
        await(dbf().run(sql"SELECT relrowsecurity, relforcerowsecurity FROM pg_class WHERE relname = $t".as[(Boolean, Boolean)].head)) shouldBe ((true, true))
        val pol = await(dbf().run(sql"SELECT policyname, with_check FROM pg_policies WHERE tablename = $t".as[(String, Option[String])]))
        pol.map(_._1) shouldBe Vector(s"${t}_owner")
        pol.head._2 should not be empty
      }
      "hide another user's outcomes, refuse cross-user insert/update/delete and refuse no-context access" in {
        val tu = s"tu-${UUID.randomUUID()}"
        await(ctxf().withUserContext(userA)(
          sqlu"INSERT INTO assistant_proposal_outcomes (conversation_id, owner_id, tool_use_id, kind, status) VALUES ($convA, $userA::uuid, $tu, 'dashboard', 'applying')")) shouldBe 1
        await(ctxf().withUserContext(userB)(sql"SELECT count(*) FROM assistant_proposal_outcomes WHERE tool_use_id = $tu".as[Int].head)) shouldBe 0
        (the[Exception] thrownBy await(ctxf().withUserContext(userB)(
          sqlu"INSERT INTO assistant_proposal_outcomes (conversation_id, owner_id, tool_use_id, kind, status) VALUES ($convA, $userA::uuid, ${tu + "x"}, 'dashboard', 'applying')"))).getMessage should include("row-level security")
        await(ctxf().withUserContext(userB)(sqlu"UPDATE assistant_proposal_outcomes SET status = 'rejected' WHERE tool_use_id = $tu")) shouldBe 0
        await(ctxf().withUserContext(userB)(sqlu"DELETE FROM assistant_proposal_outcomes WHERE tool_use_id = $tu")) shouldBe 0
        (the[Exception] thrownBy await(ctxf().withUserContext(userA)(
          sqlu"UPDATE assistant_proposal_outcomes SET owner_id = $userB::uuid WHERE tool_use_id = $tu"))).getMessage should include("row-level security")
        the[Exception] thrownBy await(dbf().run(sql"SELECT count(*) FROM assistant_proposal_outcomes".as[Int].head))
        await(superDb.run(sql"SELECT status FROM assistant_proposal_outcomes WHERE tool_use_id = $tu".as[String].head)) shouldBe "applying"
      }
      "make a second claim of the same (conversation, tool use) a conflict, whoever asks" in {
        val tu = s"tu-${UUID.randomUUID()}"
        val ins = sqlu"INSERT INTO assistant_proposal_outcomes (conversation_id, owner_id, tool_use_id, kind, status) VALUES ($convA, $userA::uuid, $tu, 'patch', 'applying') ON CONFLICT DO NOTHING"
        await(ctxf().withUserContext(userA)(ins)) shouldBe 1
        await(ctxf().withUserContext(userA)(ins)) shouldBe 0
      }
    }
  }
}
