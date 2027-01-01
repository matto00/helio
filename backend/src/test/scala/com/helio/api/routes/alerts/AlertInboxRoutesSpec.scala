package com.helio.api.routes.alerts

import com.helio.api.JsonProtocols
import com.helio.api.protocols.alerts._
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertInboxRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.alerts.AlertInboxService
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.RlsTestRoleGrants
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.URLEncoder
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.io.Source

/** HEL-517 D5/D6: `/api/alert-inbox` through the routes, with the app pool on a role that row-level security applies to. */
class AlertInboxRoutesSpec
    extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll with BeforeAndAfterEach {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private var pg: EmbeddedPostgres               = _
  private var superDb: JdbcBackend.Database      = _
  private var appDb: JdbcBackend.Database        = _
  private var privDb: JdbcBackend.Database       = _
  private var events: AlertEventRepository       = _
  private var rules: AlertRuleRepository         = _
  private var sources: DataSourceRepository      = _
  private var pipelines: PipelineRepository      = _
  private var outputs: OutputRepository          = _
  private var service: AlertInboxService         = _

  private val userA = AuthenticatedUser(UserId(UUID.randomUUID().toString))
  private val userB = AuthenticatedUser(UserId(UUID.randomUUID().toString))

  override def beforeAll(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration").load().migrate()
    val superDs = pg.getPostgresDatabase
    val conn    = superDs.getConnection
    try {
      val st = conn.createStatement()
      st.execute("CREATE ROLE helio_app_test NOSUPERUSER NOCREATEDB NOCREATEROLE NOLOGIN NOBYPASSRLS")
      st.execute("GRANT helio_app_test TO postgres")
      st.execute("GRANT USAGE ON SCHEMA public TO helio_app_test")
      st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_app_test")
      RlsTestRoleGrants.grantAndProve(conn, "helio_app_test")
      st.execute("GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO helio_app_test")
      st.execute("GRANT USAGE ON SCHEMA public TO helio_privileged")
      st.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_privileged")
      st.execute("GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO helio_privileged")
      st.close()
    } finally conn.close()
    def pool(role: String): JdbcBackend.Database = {
      val cfg = new HikariConfig()
      cfg.setDataSource(superDs); cfg.setMaximumPoolSize(5); cfg.setConnectionInitSql(s"SET ROLE $role")
      JdbcBackend.Database.forDataSource(new HikariDataSource(cfg), Some(5))
    }
    superDb = JdbcBackend.Database.forDataSource(superDs, Some(4))
    appDb = pool("helio_app_test"); privDb = pool("helio_privileged")
    val ctx = new DbContext(appDb, privDb)
    events = new AlertEventRepository(ctx)
    rules = new AlertRuleRepository(ctx)
    sources = new DataSourceRepository(ctx)
    pipelines = new PipelineRepository(ctx, sources)
    outputs = new OutputRepository(ctx)
    service = new AlertInboxService(new AlertInboxRepository(ctx))
    for (user <- Vector(userA, userB)) sql(sqlu"""INSERT INTO users (id, email, created_at)
      VALUES (${user.id.value}::uuid, ${s"${user.id.value}@helio.test"}, now())""")
  }

  override def beforeEach(): Unit = {
    sql(sqlu"DELETE FROM alert_rules")
    ()
  }

  override def afterAll(): Unit = {
    appDb.close(); privDb.close(); pg.close(); super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)
  private def sql[T](action: DBIO[T]): T = await(superDb.run(action))

  private def routes(user: AuthenticatedUser): Route =
    new AlertRouteGroup(None, None, service).routes(user)

  private def newOutput(user: AuthenticatedUser): OutputId = {
    val now    = Instant.now()
    val source = await(sources.insert(DatasetSource(DataSourceId(UUID.randomUUID().toString), "src", user.id, now, now), user))
    val pipeline = await(pipelines.create("pipe", Vector(source.id), user)).getOrElse(fail("pipeline create failed"))
    await(outputs.insertInternal(PipelineId(pipeline.id), None, user.id, "Orders", OutputKind.Table, explicitRootId = None, actor = user)).id
  }

  /** A newly fired alert of `user`, stored the way the engine stores it. */
  private def fire(user: AuthenticatedUser, name: String, severity: Severity = Severity.Warning): AlertEvent = {
    val output = newOutput(user)
    val now    = Instant.now()
    val rule = await(rules.insert(AlertRule(AlertRuleId(UUID.randomUUID().toString), user.id, "total",
      JsObject("comparator" -> JsString("gt"), "threshold" -> JsNumber(5)), name, true, severity, now, now, output), user))
    await(events.upsertFiringInternal(rule.id, user.id, output, JsNumber(42), Some("run-1"), severity)).event
  }

  private def status(user: AuthenticatedUser, since: Option[String] = None): AlertInboxStatusResponse =
    Get("/alert-inbox/status" + since.fold("")(s => s"?since=$s")) ~> routes(user) ~> check(responseAs[AlertInboxStatusResponse])

  private def page(user: AuthenticatedUser, query: String = ""): AlertInboxListResponse =
    Get(s"/alert-inbox$query") ~> routes(user) ~> check(responseAs[AlertInboxListResponse])

  private def json(body: String): HttpEntity.Strict = HttpEntity(ContentTypes.`application/json`, body)

  private def announce(user: AuthenticatedUser, since: String): AlertInboxAnnounceResponse =
    Post("/alert-inbox/announce", json(s"""{"since":"$since"}""")) ~> routes(user) ~> check(responseAs[AlertInboxAnnounceResponse])

  private val longAgo = "2000-01-01T00:00:00Z"

  "GET /alert-inbox" should {

    "list the owner's entries newest first and count them, changing nothing on the events" in {
      val first  = fire(userA, "first")
      val second = fire(userA, "second", Severity.Critical)
      status(userA).unread shouldBe 2
      status(userA).unannounced shouldBe 0
      status(userA, Some(longAgo)).unannounced shouldBe 2

      val items = page(userA).items
      items.map(_.eventId) shouldBe Vector(second.id.value, first.id.value)
      val head = items.head
      (head.ruleName, head.severity, head.state, head.value, head.read) shouldBe (("second", "critical", "firing", JsNumber(42), false))
      head.output.map(_.name) shouldBe Some("Orders")
      head.output.map(_.id) shouldBe Some(second.targetOutputId.value)

      val before = sql(sql"SELECT state, last_evaluated_at::text FROM alert_events WHERE id = ${first.id.value}".as[(String, String)].head)
      Post(s"/alert-inbox/${first.id.value}/read") ~> routes(userA) ~> check {
        responseAs[AlertInboxStatusResponse].unread shouldBe 1
      }
      Post(s"/alert-inbox/${first.id.value}/read") ~> routes(userA) ~> check(status_ shouldBe StatusCodes.OK)
      page(userA).items.map(i => i.eventId -> i.read) shouldBe Vector(second.id.value -> false, first.id.value -> true)

      Post(s"/alert-inbox/${second.id.value}/dismiss") ~> routes(userA) ~> check {
        responseAs[AlertInboxStatusResponse].unread shouldBe 0
      }
      Post(s"/alert-inbox/${second.id.value}/dismiss") ~> routes(userA) ~> check(status_ shouldBe StatusCodes.OK)
      page(userA).items.map(_.eventId) shouldBe Vector(first.id.value)
      sql(sql"SELECT state, last_evaluated_at::text FROM alert_events WHERE id = ${first.id.value}".as[(String, String)].head) shouldBe before
      sql(sql"SELECT state FROM alert_events WHERE id = ${second.id.value}".as[String].head) shouldBe "firing"
    }

    "leave out the Output the owner can no longer read" in {
      val event = fire(userA, "hidden output")
      val other = newOutput(userB)
      sql(sqlu"UPDATE alert_events SET target_output_id = ${other.value} WHERE id = ${event.id.value}")
      page(userA).items.map(i => i.ruleName -> i.output) shouldBe Vector("hidden output" -> None)
    }

    "page by 50 with a cursor" in {
      val events50 = (1 to 52).map(n => fire(userA, s"rule $n").id.value).reverse
      val first = page(userA)
      first.items.map(_.eventId) shouldBe events50.take(50)
      val cursor = first.nextCursor.getOrElse(fail("no cursor"))
      val second = page(userA, s"?before=${URLEncoder.encode(cursor, "UTF-8")}")
      second.items.map(_.eventId) shouldBe events50.drop(50)
      second.nextCursor shouldBe None
    }

    "answer 400 for bad input" in {
      val bad = Vector(
        Get("/alert-inbox?before=nonsense"), Get("/alert-inbox?before=2027-01-01T00:00:00Z"),
        Get("/alert-inbox/status?since=yesterday"), Get("/alert-inbox/status?since=%2B1000000000-01-01T00:00:00Z"),
        Post("/alert-inbox/announce", json("""{"since":"x"}""")), Post("/alert-inbox/read-all", json("""{"upTo":"x"}"""))
      )
      bad.foreach(request => request ~> routes(userA) ~> check(status_ shouldBe StatusCodes.BadRequest))
    }
  }

  "POST /alert-inbox/read-all" should {
    "mark only what was delivered up to the instant the caller names" in {
      fire(userA, "seen")
      val newest = page(userA).items.head.deliveredAt
      fire(userA, "arrived meanwhile")
      Post("/alert-inbox/read-all", json(s"""{"upTo":"$newest"}""")) ~> routes(userA) ~> check {
        responseAs[AlertInboxStatusResponse].unread shouldBe 1
      }
      page(userA).items.map(i => i.ruleName -> i.read) shouldBe Vector("arrived meanwhile" -> false, "seen" -> true)
    }
  }

  "POST /alert-inbox/announce" should {

    "hand each alert to one caller only, as one claim" in {
      fire(userA, "only one", Severity.Critical)
      announce(userA, longAgo) shouldBe AlertInboxAnnounceResponse(1, Some("critical"), Some("only one"))
      announce(userA, longAgo) shouldBe AlertInboxAnnounceResponse(0, None, None)

      fire(userA, "a", Severity.Info); fire(userA, "b", Severity.Critical); fire(userA, "c")
      announce(userA, longAgo) shouldBe AlertInboxAnnounceResponse(3, Some("critical"), None)
      status(userA, Some(longAgo)).unannounced shouldBe 0
      status(userA).unread shouldBe 4
    }

    "give nothing delivered before `since`" in {
      fire(userA, "old")
      val asOf = Instant.now().plusSeconds(1).toString
      announce(userA, asOf).count shouldBe 0
      status(userA, Some(asOf)).unannounced shouldBe 0
    }

    "give one of two callers racing for the same alert, the other nothing" in {
      fire(userA, "raced")
      // Holds the row so that both claims are waiting on it before either can take it.
      val holder = pg.getPostgresDatabase.getConnection
      val claims =
        try {
          holder.setAutoCommit(false)
          holder.createStatement().execute("SELECT 1 FROM alert_inbox_entries FOR UPDATE")
          val racing = Vector.fill(2)(service.announce(userA, longAgo))
          Thread.sleep(700)
          racing.foreach(_.isCompleted shouldBe false)
          holder.commit()
          racing.map(f => await(f).getOrElse(fail("refused")).count)
        } finally holder.close()
      claims.sorted shouldBe Vector(0, 1)
    }
  }

  "Another user" should {
    "see no count, no entry and no message, and get 404 for the owner's id" in {
      val event = fire(userA, "private")
      status(userB, Some(longAgo)).unread shouldBe 0
      status(userB, Some(longAgo)).unannounced shouldBe 0
      page(userB).items shouldBe empty
      announce(userB, longAgo).count shouldBe 0
      Post("/alert-inbox/read-all", json(s"""{"upTo":"${Instant.now()}"}""")) ~> routes(userB) ~> check(status_ shouldBe StatusCodes.OK)
      for (id <- Vector(event.id.value, UUID.randomUUID().toString); action <- Vector("read", "dismiss"))
        Post(s"/alert-inbox/$id/$action") ~> routes(userB) ~> check(status_ shouldBe StatusCodes.NotFound)
      sql(sql"""SELECT count(*) FROM alert_inbox_entries
                WHERE read_at IS NULL AND dismissed_at IS NULL AND announced_at IS NULL""".as[Int].head) shouldBe 1
    }
  }

  "The wire shapes" should {
    // The frontend's alertsService test reads the same fixtures.
    def fixture(name: String): JsValue = {
      val source = Source.fromFile(s"../shared-test-fixtures/alert-inbox/$name.json", "UTF-8")
      try source.mkString.parseJson finally source.close()
    }

    "match the shared fixtures exactly" in {
      fixture("status").convertTo[AlertInboxStatusResponse].toJson shouldBe fixture("status")
      fixture("list").convertTo[AlertInboxListResponse].toJson shouldBe fixture("list")
      fixture("announce").convertTo[AlertInboxAnnounceResponse].toJson shouldBe fixture("announce")
    }

    "be the fields the routes answer with" in {
      fire(userA, "shape")
      def keys(value: JsValue): Set[String] = value.asJsObject.fields.keySet
      Get("/alert-inbox") ~> routes(userA) ~> check {
        val item = responseAs[JsObject].fields("items").asInstanceOf[JsArray].elements.head
        val sample = fixture("list").asJsObject.fields("items").asInstanceOf[JsArray].elements.head
        keys(item) shouldBe keys(sample)
        keys(item.asJsObject.fields("output")) shouldBe keys(sample.asJsObject.fields("output"))
      }
      Get("/alert-inbox/status") ~> routes(userA) ~> check(keys(responseAs[JsObject]) shouldBe keys(fixture("status")))
    }
  }

  private def status_ = response.status
}
