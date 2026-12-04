package com.helio.services.pipelines

import com.helio.api.protocols.pipelines._
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRootRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and DB lifecycle of [[PipelineCycleDetectionServiceSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait PipelineCycleDetectionServiceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres           = _
  protected var db: JdbcBackend.Database                     = _
  protected var ctx: DbContext                                = _
  protected var dataSourceRepo: DataSourceRepository         = _
  protected var pipelineRepo: PipelineRepository             = _
  protected var pipelineStepRepo: PipelineStepRepository     = _
  protected var pipelineRootRepo: PipelineRootRepository     = _
  protected var outputRepo: OutputRepository                 = _
  protected var service: PipelineService                     = _
  protected var pipelineRunService: PipelineRunService       = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db  = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx = new DbContext(db, db)

    dataSourceRepo   = new DataSourceRepository(ctx)
    pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)
    pipelineStepRepo = new PipelineStepRepository(ctx)
    pipelineRootRepo = new PipelineRootRepository(ctx)
    outputRepo       = new OutputRepository(ctx)
    service          = new PipelineService(
      pipelineRepo, pipelineStepRepo, dataSourceRepo,
      outputRepo = outputRepo, pipelineRootRepo = pipelineRootRepo
    )
    // Only needed so `PipelineProposalService.apply`'s own post-create `finishPipeline` call
    // (unconditional -- see PipelineProposalService.scala:511) has a real, non-null collaborator
    // to run against; this spec exercises the cycle-check gate, not run behavior itself.
    pipelineRunService = new PipelineRunService(
      pipelineRepo, pipelineStepRepo, dataSourceRepo,
      new PipelineRunRepository(ctx), new PipelineRunCache, registry = null,
      new LocalFileSystem(java.nio.file.Paths.get("/")),
      outputRepo = outputRepo, nodeSnapshotRepo = new NodeSnapshotRepository(ctx)
    )
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def newUser(): AuthenticatedUser = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"u-$id@helio.test"}, now())"""))
    AuthenticatedUser(UserId(id))
  }

  protected def newSource(owner: AuthenticatedUser, name: String = "src"): DataSourceId = {
    val now = Instant.now()
    val source = DatasetSource(
      DataSourceId(UUID.randomUUID().toString), name, owner.id, now, now,
      inferredSchema = Vector(SchemaField("amount", "float"))
    )
    await(dataSourceRepo.insert(source, owner)).id
  }

  /** Seeds an already-persisted, `upsertsource`-write-edge pipeline via the test-seam
   *  (`upsertsource` is unregistered -- no live API path can create one). Reads `readFrom`,
   *  writes `writeTo`. */
  protected def seedWriterPipeline(owner: AuthenticatedUser, readFrom: DataSourceId, writeTo: DataSourceId, name: String): PipelineId = {
    val req = CreatePipelineRequest(name = name, roots = Vector(CreatePipelineRootRequest(sourceId = Some(readFrom.value))))
    val pid = PipelineId(await(service.create(req, owner)).getOrElse(fail("expected Right")).id)

    import PostgresProfile.api._
    val stepId = UUID.randomUUID().toString
    val rootId = await(db.run(sql"select id from pipeline_roots where pipeline_id = ${pid.value} order by position limit 1".as[String].head))
    val configJson = s"""{"target":{"kind":"existingSource","dataSourceId":"${writeTo.value}"},"mode":"append"}"""
    await(db.run(sqlu"""INSERT INTO pipeline_steps
             (id, pipeline_id, position, op, config, created_at, updated_at, root_id)
             VALUES ($stepId, ${pid.value}, 0, 'upsertsource', $configJson::text, now(), now(), $rootId)"""))
    pid
  }

  protected def grantEditor(pipelineId: PipelineId, grantee: AuthenticatedUser): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
             VALUES ('pipeline', ${pipelineId.value}, ${grantee.id.value}::uuid, 'editor', now())"""))
  }
}
