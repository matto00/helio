package com.helio.api.routes.audit

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.{ErrorResponse, JsonProtocols}
import com.helio.api.protocols.audit.AuditEventResponse
import com.helio.api.routes.audit.AuditSortFixtures.Row
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._

import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2047: the `sort`/`direction` parameters of `GET /api/audit-events` (design.md D1-D3). Every fixture value is
 *  accepted, every other value is a `400` naming the parameter, `action`/`actor`/`source` order by what the column
 *  shows (D2), and offset paging under each of the 10 sort/direction pairs is exact over events with ties and nulls (D3). */
class AuditEventSortRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres   = _
  private var db: JdbcBackend.Database             = _
  private var auditEventRepo: AuditEventRepository = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    auditEventRepo = new AuditEventRepository(new DbContext(db, db)(routeEc))(routeEc)
  }

  override def afterAll(): Unit = { db.close(); embeddedPostgres.close(); super.afterAll() }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  private def seedUser(): AuthenticatedUser = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"u-$id@helio.test"}, now())"""))
    AuthenticatedUser(UserId(id))
  }

  private def routesFor(user: AuthenticatedUser): Route = new AuditEventRoutes(auditEventRepo, user).routes

  private def page(user: AuthenticatedUser, query: String): PagedResult[AuditEventResponse] =
    Get(s"/audit-events?$query") ~> routesFor(user) ~> check {
      status shouldBe StatusCodes.OK
      responseAs[PagedResult[AuditEventResponse]]
    }

  private def allSorted(user: AuthenticatedUser, sort: String, dir: String): Vector[AuditEventResponse] =
    page(user, s"sort=$sort&direction=$dir&limit=100").items.toVector

  "GET /api/audit-events sort parameters" should {
    "accept every sort and direction in the shared fixture" in {
      val user = seedUser()
      AuditSortFixtures.insert(db, Row(Some(user.id.value)))
      for (s <- AuditSortFixtures.Sorts; d <- AuditSortFixtures.Directions)
        page(user, s"sort=$s&direction=$d").total shouldBe 1
    }

    "keep today's newest-first order when neither parameter is sent" in {
      val user = seedUser()
      val t0   = Instant.parse("2026-02-01T00:00:00Z")
      val ids  = (0 until 3).map(i => AuditSortFixtures.insert(db, Row(Some(user.id.value), createdAt = t0.plusSeconds(i.toLong))))
      page(user, "").items.map(_.id) shouldBe ids.reverse
    }

    val badSorts = Seq("sort=metadata", "sort=", "sort=Action", "sort=action&sort=source")
    badSorts.foreach { q =>
      s"reject `$q` with a 400 naming sort and the allowed values" in {
        val user = seedUser()
        Get(s"/audit-events?$q") ~> routesFor(user) ~> check {
          status shouldBe StatusCodes.BadRequest
          val msg = responseAs[ErrorResponse].message
          msg should include("sort")
          AuditSortFixtures.Sorts.foreach(s => msg should include(s))
        }
      }
    }

    val badDirections = Seq("direction=descending", "direction=", "direction=ASC", "direction=asc&direction=desc")
    badDirections.foreach { q =>
      s"reject `$q` with a 400 naming direction and the allowed values" in {
        val user = seedUser()
        Get(s"/audit-events?$q") ~> routesFor(user) ~> check {
          status shouldBe StatusCodes.BadRequest
          val msg = responseAs[ErrorResponse].message
          msg should include("direction")
          AuditSortFixtures.Directions.foreach(d => msg should include(d))
        }
      }
    }

    "reject a negative limit with a 400, alone and with a valid sort and direction" in {
      val user = seedUser()
      Seq("limit=-1", "limit=-1&sort=action&direction=asc").foreach { q =>
        Get(s"/audit-events?$q") ~> routesFor(user) ~> check {
          status shouldBe StatusCodes.BadRequest
          responseAs[ErrorResponse].message should include("limit")
        }
      }
    }

    "answer limit=0 with an empty page and the true total (not an error)" in {
      val user = seedUser()
      AuditSortFixtures.insert(db, Row(Some(user.id.value)))
      val body = page(user, "limit=0&sort=action&direction=asc")
      body.items shouldBe empty
      body.total shouldBe 1
    }

    "order action by the label the user reads across all pages, not by code or newest page" in {
      val user = seedUser()
      val t0   = Instant.parse("2026-02-01T00:00:00Z")
      // two OLD dashboard.create rows, ten NEWER auth.login rows: as codes auth.login < dashboard.create, as labels
      // "Created dashboard" < "Signed in".
      val created = (0 until 2).map(i => AuditSortFixtures.insert(db, Row(Some(user.id.value), action = "dashboard.create", createdAt = t0.plusSeconds(i.toLong))))
      (0 until 10).foreach(i => AuditSortFixtures.insert(db, Row(Some(user.id.value), action = "auth.login", createdAt = t0.plusSeconds(100L + i))))
      page(user, "sort=action&direction=asc&limit=2").items.map(_.id).toSet shouldBe created.toSet
    }

    "order actor with system first and source with pat before system (D2)" in {
      val user = seedUser()
      AuditSortFixtures.insert(db, Row(Some(user.id.value), source = "system"))
      AuditSortFixtures.insert(db, Row(Some(user.id.value), source = "pat"))
      page(user, "sort=actor&direction=asc").items.map(_.source) shouldBe Seq("system", "pat")
      page(user, "sort=source&direction=asc").items.map(_.source) shouldBe Seq("pat", "system")
    }

    "order every pair exactly as the independent oracle says" in {
      val user = seedUser()
      AuditSortFixtures.tieRows(user.id.value).foreach(r => AuditSortFixtures.insert(db, r))
      for (s <- AuditSortFixtures.Sorts; d <- AuditSortFixtures.Directions) withClue(s"$s $d: ") {
        val actual = allSorted(user, s, d)
        actual.map(_.id) shouldBe AuditSortOracle.expected(actual, s, d).map(_.id)
      }
    }

    "page every sort/direction pair without a repeat or a gap (limit=3 pages == one limit=100 request)" in {
      val user = seedUser()
      AuditSortFixtures.tieRows(user.id.value).foreach(r => AuditSortFixtures.insert(db, r))
      for (s <- AuditSortFixtures.Sorts; d <- AuditSortFixtures.Directions) withClue(s"$s $d: ") {
        val whole = allSorted(user, s, d)
        whole.size should be >= 25
        val paged = Iterator
          .iterate(0)(_ + 3)
          .takeWhile(_ < whole.size)
          .flatMap(o => page(user, s"sort=$s&direction=$d&offset=$o&limit=3").items)
          .toVector
        paged.map(_.id) shouldBe whole.map(_.id)
        paged.map(_.id).distinct.size shouldBe paged.size
        paged.size shouldBe page(user, s"sort=$s&direction=$d&limit=3").total
      }
    }
  }
}
