package com.helio.api.routes.pipelines

import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.api.routes.pipelines.{PipelineRoutes, PipelineRunHistoryRoutes, PipelineRunStatusRoutes, PipelineRunStreamRoutes, PipelineRunSubmitRoutes, PipelineStepRoutes}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.concat
import com.helio.api.JsonProtocols
import com.helio.api.protocols.pipelines.PipelineStepResponse
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.pipelines.{PipelineRunService, PipelineService}
import com.helio.spark.PipelineRunCache
import com.helio.testkit.HelioRouteTest
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import java.nio.file.Paths
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

/** HEL-1977: shared lifecycle, fixtures and helpers of [[PipelineAclSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait PipelineAclSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContext                  = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres        = _
  protected var db: JdbcBackend.Database                  = _
  protected var pipelineRepo: PipelineRepository          = _
  protected var stepRepo: PipelineStepRepository          = _
  protected var dataSourceRepo: DataSourceRepository      = _
  protected var pipelineRunRepo: PipelineRunRepository    = _

  // Two distinct authenticated users — `userA` owns the pipelines under test;
  // `userB` is the cross-user probe. Both must already exist in the `users`
  // table so the `owner_id` FK is satisfied.
  protected val userAId = UUID.randomUUID().toString
  protected val userBId = UUID.randomUUID().toString
  protected val userA   = AuthenticatedUser(UserId(userAId))
  protected val userB   = AuthenticatedUser(UserId(userBId))
  protected var outputRepo: OutputRepository = _


  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db              = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx         = new DbContext(db, db)(routeEc)
    outputRepo = new OutputRepository(ctx)
    dataSourceRepo  = new DataSourceRepository(ctx)(routeEc)
    stepRepo        = new PipelineStepRepository(ctx)(routeEc)
    pipelineRepo    = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    pipelineRunRepo = new PipelineRunRepository(ctx)(routeEc)
    seedUsers()
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected val fileSystem = new LocalFileSystem(Paths.get("/"))


  protected def seedUsers(): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at)
               VALUES ($userAId::uuid, ${s"user-a-$userAId@helio.test"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at)
               VALUES ($userBId::uuid, ${s"user-b-$userBId@helio.test"}, now())"""
    )))
  }

  /** Seed a data source + data type + pipeline owned by `ownerId`. Returns
    * the pipeline id. */
  protected def seedOwnedPipeline(ownerId: String): PipelineId = {
    import PostgresProfile.api._
    val dsId  = UUID.randomUUID().toString
    val dtId  = UUID.randomUUID().toString
    val pid   = UUID.randomUUID().toString
    val cfg   = """{"columns":[],"rows":[]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dsId, 'ds', 'dataset', $cfg, $ownerId::uuid, now(), now())""",
      
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', $ownerId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    PipelineId(pid)
  }

  /** Seed a DataSource owned by `ownerId` and return its id — used to
    * exercise the create-time source binding check. */
  protected def seedOwnedDataSource(ownerId: String): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val cfg  = """{"columns":[],"rows":[]}"""
    await(db.run(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dsId, 'ds', 'dataset', $cfg, $ownerId::uuid, now(), now())"""
    ))
    dsId
  }


  /** Compose the full pipeline route surface for a single authenticated
    * user. Each test calls this twice — once as A, once as B — and asserts
    * the appropriate 200/204/Created vs 404. */
  protected def routesFor(user: AuthenticatedUser): Route = {
    implicit val ec: ExecutionContext = routeEc
    val cache         = new PipelineRunCache()
    val pipelineSvc   = new PipelineService(pipelineRepo, stepRepo, dataSourceRepo, outputRepo = outputRepo)
    val runSvc        = new PipelineRunService(
      pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
      cache, null, fileSystem,
      outputRepo = outputRepo
    )
    concat(
      new PipelineRoutes(pipelineSvc, user).routes,
      new PipelineStepRoutes(pipelineSvc, user).routes,
      new PipelineRunSubmitRoutes(runSvc, user).routes,
      new PipelineRunStatusRoutes(runSvc, user).routes,
      new PipelineRunHistoryRoutes(runSvc, user).routes,
      new PipelineRunStreamRoutes(runSvc, user).routes
    )
  }
}
