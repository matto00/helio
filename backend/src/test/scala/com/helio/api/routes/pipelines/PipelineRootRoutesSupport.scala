package com.helio.api.routes.pipelines

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository, PipelineRootRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.api._
import com.helio.api.protocols.pipelines.CreatePipelineRootRequest
import com.helio.services.pipelines.PipelineService
import com.helio.services.sources.{DataSourceService, SourceService}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile
import spray.json._
import java.nio.file.Files
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

/** HEL-1977: shared lifecycle, fixtures and helpers of [[PipelineRootRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait PipelineRootRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContext                  = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres    = _
  protected var db: JdbcBackend.Database              = _
  protected var stepRepo: PipelineStepRepository      = _
  protected var pipelineRepo: PipelineRepository      = _
  protected var dataSourceRepo: DataSourceRepository  = _
  protected var rootRepo: PipelineRootRepository      = _
  protected var outputRepo: OutputRepository          = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db             = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx        = new DbContext(db, db)(routeEc)
    dataSourceRepo = new DataSourceRepository(ctx)(routeEc)
    stepRepo       = new PipelineStepRepository(ctx)(routeEc)
    pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    rootRepo       = new PipelineRootRepository(ctx)(routeEc)
    outputRepo     = new OutputRepository(ctx)(routeEc)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected val ownerId = UUID.randomUUID().toString
  protected val owner   = AuthenticatedUser(UserId(ownerId))

  protected def seedUser(id: String): Unit = {
    import PostgresProfile.api._
    await(db.run(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"u-$id@helio.test"}, now())
             ON CONFLICT DO NOTHING"""
    ))
  }

  /** Seed a pipeline with one root, owned by `ownerId`. Returns (pipelineId, rootId). */
  protected def seedPipelineWithOneRoot(): (String, String) = {
    import PostgresProfile.api._
    seedUser(ownerId)
    val dsId = UUID.randomUUID().toString
    val pid  = UUID.randomUUID().toString
    val rid  = UUID.randomUUID().toString
    val cfg  = """{"columns":[],"rows":[]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dsId, 'ds', 'dataset', $cfg, $ownerId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'p', $ownerId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($rid, $pid, $dsId, 0)"""
    )))
    (pid, rid)
  }

  /** Owns and returns a fresh DataSource id, so a test can `add_root` against a real,
   *  caller-owned source (R8). */
  protected def seedOwnedDataSource(): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val cfg  = """{"columns":[],"rows":[]}"""
    await(db.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dsId, 'ds2', 'dataset', $cfg, $ownerId::uuid, now(), now())"""
    ))
    dsId
  }

  protected def routes: Route = {
    implicit val ec: ExecutionContext = routeEc
    val fs                = new LocalFileSystem(newTempDir("pipeline-root-routes-spec"))
    val dataSourceService = new DataSourceService(dataSourceRepo, fs)
    // Task 7.1a's inline "static" branch only ever touches `dataSourceService`; `connector` is
    // never dereferenced by that branch, so `null` is safe here (mirrors this file's other
    // nullable-optional wiring for collaborators a given test doesn't exercise).
    val sourceService = new SourceService(dataSourceRepo, connector = null)
    val service = new PipelineService(
      pipelineRepo, stepRepo, dataSourceRepo, outputRepo = outputRepo, pipelineRootRepo = rootRepo,
      sourceService = sourceService, dataSourceService = dataSourceService
    )
    new PipelineRoutes(service, owner).routes
  }

  protected def countRows(sql: String): Int = {
    import PostgresProfile.api._
    await(db.run(sql"#$sql".as[Int])).head
  }

  /** Fires `POST /pipelines/:id/roots` for side effect (setup fixtures that need a second root
   *  added through the real HTTP path, not a raw SQL insert) and asserts it succeeded. */
  protected def addRootViaApi(pid: String, sourceId: String): Unit =
    Post(s"/pipelines/$pid/roots", CreatePipelineRootRequest(sourceId = Some(sourceId))) ~> routes ~> check {
      status shouldEqual StatusCodes.Created
    }
}
