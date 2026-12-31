package com.helio.api.routes.pipelines

import com.helio.api.{JsonProtocols, PutPipelineScheduleRequest}
import com.helio.domain.model.{AuthenticatedUser, PipelineId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineScheduleRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import com.helio.testsupport.{LiveScheduleSeeds, LiveScheduleServices}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{StatusCode, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2258 D7: `/api/pipelines/:id/schedule` for a live schedule (an interval under 60 s), and `live-limits`. */
class PipelineScheduleLiveRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres       = _
  private var db: JdbcBackend.Database                 = _
  private var ctx: DbContext                           = _
  private var pipelineRepo: PipelineRepository         = _
  private var scheduleRepo: PipelineScheduleRepository = _
  private var seeds: LiveScheduleSeeds                 = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db           = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx          = new DbContext(db, db)(routeEc)
    pipelineRepo = new PipelineRepository(ctx, new DataSourceRepository(ctx)(routeEc))(routeEc)
    scheduleRepo = new PipelineScheduleRepository(ctx)(routeEc)
    seeds        = new LiveScheduleSeeds(db)(routeEc)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  private def seedPipeline(owner: AuthenticatedUser): String = seeds.pipeline(owner, seeds.dataset(owner, 1)).value

  private def service = LiveScheduleServices(ctx, scheduleRepo, pipelineRepo)(routeEc)

  private def routesFor(user: AuthenticatedUser): Route = new PipelineScheduleRoutes(service, user)(routeEc).routes

  private def every(expression: String, enabled: Boolean = true): JsObject =
    JsObject("kind" -> JsString("interval"), "expression" -> JsString(expression), "timezone" -> JsString("UTC"), "enabled" -> JsBoolean(enabled))

  private def putSchedule(user: AuthenticatedUser, pid: String, body: JsObject): StatusCode =
    Put(s"/pipelines/$pid/schedule", body) ~> routesFor(user) ~> check(status)

  private def refusal(user: AuthenticatedUser, pid: String, body: JsObject): (StatusCode, String, String) =
    Put(s"/pipelines/$pid/schedule", body) ~> routesFor(user) ~> check {
      val fields = responseAs[JsObject].fields
      (status, fields.get("code").fold("")(_.convertTo[String]), fields("message").convertTo[String])
    }

  private def stored(pid: String): Option[String] =
    await(scheduleRepo.findByPipelineIdInternal(PipelineId(pid))).map(_.expression)

  private def limits(user: AuthenticatedUser): JsObject =
    Get("/pipeline-schedules/live-limits") ~> routesFor(user) ~> check(responseAs[JsObject])

  "A live schedule" should {

    "be refused to a free account, with what it may have, and nothing stored" in {
      val owner = seeds.owner("free")
      val pid   = seedPipeline(owner)

      val (code, error, message) = refusal(owner, pid, every("5s"))

      (code, error) shouldBe ((StatusCodes.Conflict, "LIVE_SCHEDULE_NOT_ALLOWED"))
      message should include("not included")
      message should include("1 minute")
      stored(pid) shouldBe None
      limits(owner) shouldBe JsObject("minIntervalSeconds" -> JsNumber(5), "maxLive" -> JsNumber(0), "usedLive" -> JsNumber(0))
      putSchedule(owner, pid, every("60s")) shouldBe StatusCodes.OK
    }

    "be refused with 400 when faster than 5 seconds" in {
      val owner = seeds.owner("owner")
      val pid   = seedPipeline(owner)

      val (code, _, message) = refusal(owner, pid, every("4s"))

      code shouldBe StatusCodes.BadRequest
      message should include("5 seconds")
      stored(pid) shouldBe None
      putSchedule(owner, pid, every("5s")) shouldBe StatusCodes.OK
    }

    "count only enabled live schedules against the tier, and check the rules again when one is enabled" in {
      val owner = seeds.owner("beta")
      val pids  = Vector.fill(4)(seedPipeline(owner))
      putSchedule(owner, pids(3), every("5s", enabled = false)) shouldBe StatusCodes.OK
      pids.take(3).foreach(putSchedule(owner, _, every("10s")) shouldBe StatusCodes.OK)

      val (code, error, message) = refusal(owner, pids(3), every("5s"))
      (code, error) shouldBe ((StatusCodes.Conflict, "LIVE_SCHEDULE_NOT_ALLOWED"))
      message should include("allows 3 live schedules and 3 are in use")
      // One that already holds a place may be saved again, and a paused one frees its place.
      putSchedule(owner, pids(0), every("30s")) shouldBe StatusCodes.OK
      putSchedule(owner, pids(0), every("30s", enabled = false)) shouldBe StatusCodes.OK
      putSchedule(owner, pids(3), every("5s")) shouldBe StatusCodes.OK
      limits(owner).fields("usedLive") shouldBe JsNumber(3)
    }

    "give the last place to one of two parallel requests" in {
      val owner = seeds.owner("beta")
      val pids  = Vector.fill(4)(seedPipeline(owner))
      pids.take(2).foreach(putSchedule(owner, _, every("10s")) shouldBe StatusCodes.OK)
      implicit val ec: ExecutionContext = routeEc
      val schedules = service
      val request   = PutPipelineScheduleRequest("interval", "10s", None, "UTC")

      val results = await(Future.sequence(pids.drop(2).map(pid => schedules.put(PipelineId(pid), request, owner))))

      results.count(_.isRight) shouldBe 1
      limits(owner).fields("usedLive") shouldBe JsNumber(3)
    }

    "be refused for a pipeline with an AI step, naming it" in {
      import PostgresProfile.api._
      val owner = seeds.owner("owner")
      val pid   = seedPipeline(owner)
      await(db.run(sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, root_id, created_at, updated_at)
                          SELECT ${UUID.randomUUID().toString}, $pid, 0, 'generatetext', '{}', id, now(), now()
                          FROM pipeline_roots WHERE pipeline_id = $pid"""))

      val (code, error, message) = refusal(owner, pid, every("10s"))

      (code, error) shouldBe ((StatusCodes.Conflict, "LIVE_SCHEDULE_NOT_ALLOWED"))
      message should include("generatetext")
      stored(pid) shouldBe None
      putSchedule(owner, pid, every("5m")) shouldBe StatusCodes.OK
    }

    "not have its claimed next time undone by a write that keeps the cadence" in {
      val owner = seeds.owner("owner")
      val pid   = seedPipeline(owner)
      putSchedule(owner, pid, every("30m")) shouldBe StatusCodes.OK
      val id  = await(scheduleRepo.findByPipelineIdInternal(PipelineId(pid))).get.id
      val due = Instant.parse("2026-03-01T00:00:00Z")
      await(scheduleRepo.setNextRunIfUnsetInternal(id, due))
      await(scheduleRepo.claimDue(id, due, due, Some(due.plusSeconds(1800)))) shouldBe defined

      putSchedule(owner, pid, every("30m", enabled = false)) shouldBe StatusCodes.OK

      await(scheduleRepo.findByPipelineIdInternal(PipelineId(pid))).flatMap(_.nextRunAt) shouldBe Some(due.plusSeconds(1800))
    }

    "carry slowedFrom and slowedReason only while the system has slowed it" in {
      val owner = seeds.owner("owner")
      val pid   = seedPipeline(owner)
      def fields: Map[String, JsValue] = Get(s"/pipelines/$pid/schedule") ~> routesFor(owner) ~> check(responseAs[JsObject].fields)
      putSchedule(owner, pid, every("5s")) shouldBe StatusCodes.OK
      fields.keySet should (not contain "slowedFrom" and not contain "slowedReason")

      val id = await(scheduleRepo.findByPipelineIdInternal(PipelineId(pid))).get.id
      await(scheduleRepo.slowToMinuteInternal(id, "5s", "because", Instant.now(), Instant.now())) shouldBe Some("5s")
      fields("expression") shouldBe JsString("1m")
      fields("slowedFrom") shouldBe JsString("5s")
      fields("slowedReason") shouldBe JsString("because")

      putSchedule(owner, pid, every("1m")) shouldBe StatusCodes.OK
      fields.keySet should (not contain "slowedFrom" and not contain "slowedReason")
    }
  }
}
