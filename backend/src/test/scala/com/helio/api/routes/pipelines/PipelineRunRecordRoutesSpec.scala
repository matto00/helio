package com.helio.api.routes.pipelines

import com.helio.api.JsonProtocols
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.pipelines.PipelineRunService
import com.helio.spark.PipelineRunCache
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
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

import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1939: `GET /pipelines/:id/run-history/:runId` -- one persisted run record, with run-history's access rule and
 *  record shape, and one identical 404 for every not-readable case (no existence oracle). */
class PipelineRunRecordRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var service: PipelineRunService        = _
  private var runRepo: PipelineRunRepository     = _

  private val ownerId    = UUID.randomUUID().toString
  private val editorId   = UUID.randomUUID().toString
  private val viewerId   = UUID.randomUUID().toString
  private val strangerId = UUID.randomUUID().toString
  private def userOf(id: String) = AuthenticatedUser(UserId(id))

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx            = new DbContext(db, db)(routeEc)
    val dataSourceRepo = new DataSourceRepository(ctx)(routeEc)
    runRepo = new PipelineRunRepository(ctx)(routeEc)
    service = new PipelineRunService(
      new PipelineRepository(ctx, dataSourceRepo)(routeEc), new PipelineStepRepository(ctx)(routeEc), dataSourceRepo, runRepo,
      new PipelineRunCache(), null, new LocalFileSystem(Paths.get("/")), null, null, new RestApiConnectorDriver(None),
      outputRepo = new OutputRepository(ctx)(routeEc), nodeSnapshotRepo = new NodeSnapshotRepository(ctx)(routeEc)
    )(routeEc)
    import PostgresProfile.api._
    await(db.run(DBIO.seq(Seq(ownerId, editorId, viewerId, strangerId).map(id =>
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"u-$id@helio.test"}, now())"""): _*)))
  }

  override def afterAll(): Unit = { db.close(); embeddedPostgres.close(); super.afterAll() }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  private def routesFor(id: String): Route = new PipelineRunHistoryRoutes(service, userOf(id)).routes

  private def seedPipeline(): PipelineId = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val pid  = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($dsId, 'ds', 'dataset', '{"columns":[],"rows":[]}', $ownerId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', $ownerId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    PipelineId(pid)
  }

  private def grant(pid: PipelineId, userId: String, role: String): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                        VALUES ('pipeline', ${pid.value}, $userId::uuid, $role, now())"""))
  }

  private val stop =
    """{"dataSourceName":"paged","reason":"page_size_clamped","rowsRead":2,"requestedPageSize":4,"returnedPageSize":2}"""
  private val withStops  = s"""{"primaryAvailableRowCount":null,"reads":[],"pagingStops":[$stop]}"""
  private val emptyStops = """{"primaryAvailableRowCount":null,"reads":[],"pagingStops":[]}"""

  /** A finished run; `truncation = None` leaves the column NULL (no truncation recorded). */
  private def seedRun(pid: PipelineId, offset: Int, truncation: Option[String]): String = {
    val id      = UUID.randomUUID().toString
    val started = Instant.parse("2026-01-01T00:00:00Z").plusSeconds(offset.toLong * 60)
    await(runRepo.insertRunInternal(PipelineRunId(id), pid, started))
    await(runRepo.updateRunTerminalInternal(PipelineRunId(id), "succeeded", started.plusSeconds(5), Some(2), None, truncation))
    id
  }

  private def get(user: String, path: String): (StatusCode, String) = {
    var out: (StatusCode, String) = null
    Get(path) ~> routesFor(user) ~> check { out = (status, responseAs[String]) }
    out
  }

  private def historyEntry(user: String, pid: PipelineId, runId: String): JsValue = {
    val (st, body) = get(user, s"/pipelines/${pid.value}/run-history")
    st shouldBe StatusCodes.OK
    body.parseJson.convertTo[Vector[JsObject]].find(_.fields("id") == JsString(runId)).get
  }

  "GET /pipelines/:id/run-history/:runId" should {

    "give the owner exactly the run-history entry for that run, whole-value equal" in {
      val pid = seedPipeline()
      val r1  = seedRun(pid, 1, None)
      val r2  = seedRun(pid, 2, Some(withStops))
      val r3  = seedRun(pid, 3, Some(emptyStops))
      for (r <- Seq(r1, r2, r3)) {
        val (st, body) = get(ownerId, s"/pipelines/${pid.value}/run-history/$r")
        st shouldBe StatusCodes.OK
        body.parseJson shouldBe historyEntry(ownerId, pid, r)
      }
    }

    "keep the truncation absent-vs-[] rule" in {
      val pid = seedPipeline()
      val none  = seedRun(pid, 1, None)
      val stops = seedRun(pid, 2, Some(withStops))
      val empty = seedRun(pid, 3, Some(emptyStops))
      get(ownerId, s"/pipelines/${pid.value}/run-history/$none")._2.parseJson.asJsObject.fields should not contain key("truncation")
      val s = get(ownerId, s"/pipelines/${pid.value}/run-history/$stops")._2.parseJson.asJsObject
      s.fields("truncation").asJsObject.fields("pagingStops").asInstanceOf[JsArray].elements should have size 1
      get(ownerId, s"/pipelines/${pid.value}/run-history/$empty")._2.parseJson.asJsObject
        .fields("truncation").asJsObject.fields("pagingStops") shouldBe JsArray()
    }

    "admit editor and viewer grantees with the owner's body" in {
      val pid = seedPipeline()
      val r   = seedRun(pid, 1, Some(withStops))
      grant(pid, editorId, "editor")
      grant(pid, viewerId, "viewer")
      val expected = get(ownerId, s"/pipelines/${pid.value}/run-history/$r")
      expected._1 shouldBe StatusCodes.OK
      for (u <- Seq(editorId, viewerId)) get(u, s"/pipelines/${pid.value}/run-history/$r") shouldBe expected
    }

    "answer one byte-identical 404 for stranger, unknown pipeline, unknown run, other-pipeline run and malformed ids" in {
      val pid   = seedPipeline()
      val other = seedPipeline()
      val real  = seedRun(pid, 1, Some(withStops))
      val onOther = seedRun(other, 1, None)
      val unknownPipeline = UUID.randomUUID().toString
      val cases = Seq(
        "stranger"          -> (strangerId -> s"/pipelines/${pid.value}/run-history/$real"),
        "unknown pipeline"  -> (ownerId    -> s"/pipelines/$unknownPipeline/run-history/$real"),
        "unknown run"       -> (ownerId    -> s"/pipelines/${pid.value}/run-history/${UUID.randomUUID()}"),
        "other-pipeline run" -> (ownerId   -> s"/pipelines/${pid.value}/run-history/$onOther"),
        "malformed run id"  -> (ownerId    -> s"/pipelines/${pid.value}/run-history/not%20a%20uuid%00"),
        "stranger, unknown run" -> (strangerId -> s"/pipelines/${pid.value}/run-history/${UUID.randomUUID()}")
      )
      val results = cases.map { case (name, (u, p)) => name -> get(u, p) }
      results.foreach { case (name, (st, _)) => withClue(s"$name: ")(st shouldBe StatusCodes.NotFound) }
      results.map(_._2._2).distinct should have size 1
    }

    "refuse the run of a pipeline the caller only reaches through another readable pipeline" in {
      val a = seedPipeline()
      val b = seedPipeline()
      val onB = seedRun(b, 1, None)
      grant(a, viewerId, "viewer")
      get(viewerId, s"/pipelines/${a.value}/run-history/$onB")._1 shouldBe StatusCodes.NotFound
    }
  }
}
