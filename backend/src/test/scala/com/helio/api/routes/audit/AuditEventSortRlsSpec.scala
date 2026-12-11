package com.helio.api.routes.audit

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.JsonProtocols
import com.helio.api.protocols.audit.AuditEventResponse
import com.helio.api.routes.audit.AuditSortFixtures.Row
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.RlsTestRoleGrants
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

/** HEL-2047 design.md D4: tenancy under every sort, on the non-BYPASSRLS harness (`helio_app_test` app pool, privileged
 *  pool for inserts), so the RLS assertions are genuine. Two users plus NULL-actor system rows: under every sort/direction
 *  pair the caller sees exactly their own rows and the default-sort `total`. */
class AuditEventSortRlsSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres = _
  private var privilegedDb: JdbcBackend.Database = _
  private var appDb: JdbcBackend.Database        = _
  private var ctx: DbContext                     = _
  private var repo: AuditEventRepository         = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val superDs = embeddedPostgres.getPostgresDatabase
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    val superConn = superDs.getConnection
    try {
      val stmt = superConn.createStatement()
      stmt.execute(
        """DO $$ BEGIN
          |  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'helio_app_test') THEN
          |    CREATE ROLE helio_app_test NOSUPERUSER NOCREATEDB NOCREATEROLE NOLOGIN;
          |  END IF;
          |END $$""".stripMargin
      )
      stmt.execute("GRANT helio_app_test TO postgres")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_app_test")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_app_test")
      RlsTestRoleGrants.grantAndProve(stmt.getConnection, "helio_app_test")
      stmt.execute("GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO helio_app_test")
      stmt.execute("GRANT EXECUTE ON FUNCTION helio_can_access_dashboard(TEXT) TO helio_privileged")
      stmt.close()
    } finally superConn.close()

    val privCfg = new HikariConfig()
    privCfg.setDataSource(superDs)
    privCfg.setMaximumPoolSize(5)
    privCfg.setConnectionInitSql("SET ROLE helio_privileged")
    privilegedDb = JdbcBackend.Database.forDataSource(new HikariDataSource(privCfg), Some(5))

    val appCfg = new HikariConfig()
    appCfg.setDataSource(superDs)
    appCfg.setMaximumPoolSize(5)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(5))

    ctx  = new DbContext(appDb, privilegedDb)
    repo = new AuditEventRepository(ctx)
  }

  override def afterAll(): Unit = {
    appDb.close(); privilegedDb.close(); embeddedPostgres.close(); super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  private def freshUser(): AuthenticatedUser = {
    val id = UUID.randomUUID().toString
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id@test.local"}, now()) ON CONFLICT DO NOTHING"""
    ))
    AuthenticatedUser(UserId(id))
  }

  private def routesFor(user: AuthenticatedUser): Route = new AuditEventRoutes(repo, user).routes

  private def page(user: AuthenticatedUser, query: String): PagedResult[AuditEventResponse] =
    Get(s"/audit-events?$query") ~> routesFor(user) ~> check {
      status shouldBe StatusCodes.OK
      responseAs[PagedResult[AuditEventResponse]]
    }

  "GET /api/audit-events under every sort" should {
    "return only the caller's rows, with the default-sort total, for every sort/direction pair" in {
      val a = freshUser()
      val b = freshUser()
      val aIds = AuditSortFixtures.tieRows(a.id.value).map(r => AuditSortFixtures.insert(privilegedDb, r)).toSet
      AuditSortFixtures.tieRows(b.id.value).foreach(r => AuditSortFixtures.insert(privilegedDb, r))
      (0 until 5).foreach(_ => AuditSortFixtures.insert(privilegedDb, Row(None, source = "system", action = "ratelimit.trip")))

      val defaultTotal = page(a, "limit=100").total
      defaultTotal shouldBe aIds.size
      for (s <- AuditSortFixtures.Sorts; d <- AuditSortFixtures.Directions) withClue(s"$s $d: ") {
        val body = page(a, s"sort=$s&direction=$d&limit=100")
        body.total shouldBe defaultTotal
        body.items.map(_.id).toSet shouldBe aIds
        body.items.foreach(_.actorUserId shouldBe Some(a.id.value))
      }
    }

    "still fail closed at the database when the explicit actor predicate is absent (RLS backstop)" in {
      val a = freshUser()
      val b = freshUser()
      val aIds = AuditSortFixtures.tieRows(a.id.value).map(r => AuditSortFixtures.insert(privilegedDb, r)).toSet
      AuditSortFixtures.tieRows(b.id.value).foreach(r => AuditSortFixtures.insert(privilegedDb, r))
      AuditSortFixtures.insert(privilegedDb, Row(None, source = "system"))

      // The same ORDER BY shapes the repository emits, with NO `actor_user_id = ?` predicate: RLS alone must scope them.
      val orders = Seq(
        """created_at DESC, id DESC""",
        """action COLLATE "C" ASC, created_at DESC, id DESC""",
        """source COLLATE "C" DESC, created_at DESC, id DESC"""
      )
      orders.foreach { order =>
        val ids = await(ctx.withUserContext(a.id.value)(
          sql"""SELECT id::text FROM audit_events ORDER BY #$order""".as[String]
        )).toSet
        ids shouldBe aIds
      }
    }
  }
}
