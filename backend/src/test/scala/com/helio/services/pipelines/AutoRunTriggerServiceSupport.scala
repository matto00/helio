package com.helio.services.pipelines

import com.helio.domain.model._
import com.helio.domain.steps.{AnalyzeWithAiConfig, AnalyzeWithAiOutputField, ComputeConfig}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRootRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testsupport.DatasetRowsTestSupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and DB lifecycle of [[AutoRunTriggerServiceSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait AutoRunTriggerServiceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var ctx: DbContext                     = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var pipelineRepo: PipelineRepository       = _
  protected var pipelineStepRepo: PipelineStepRepository = _
  protected var pipelineRootRepo: PipelineRootRepository = _
  protected var debounceRepo: PipelineAutoRunDebounceRepository = _
  protected var service: AutoRunTriggerService = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db   = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx  = new DbContext(db, db)
    dataSourceRepo   = new DataSourceRepository(ctx)
    pipelineStepRepo = new PipelineStepRepository(ctx)
    pipelineRepo      = new PipelineRepository(ctx, dataSourceRepo)
    pipelineRootRepo  = new PipelineRootRepository(ctx)
    debounceRepo      = new PipelineAutoRunDebounceRepository(ctx)
    service = new AutoRunTriggerService(pipelineRootRepo, pipelineRepo, pipelineStepRepo, dataSourceRepo, debounceRepo)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 15.seconds)

  protected def cleanDb(): Unit = {
    // HEL-913 (V99): deleting `pipeline_roots` directly while a pipeline row still exists trips
    // the zero-root guard trigger -- delete `pipelines` FIRST, which CASCADEs to
    // `pipeline_roots`/`pipeline_steps`/`pipeline_auto_run_debounce` (V110) on its own.
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"DELETE FROM pipelines",
      sqlu"DELETE FROM dataset_rows",
      sqlu"DELETE FROM data_sources",
      sqlu"DELETE FROM users"
    )))
  }

  protected def seedUser(id: String = UUID.randomUUID().toString): UserId = {
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id@test.local"}, now())
                          ON CONFLICT DO NOTHING"""))
    UserId(id)
  }

  /** A cheap `dataset`-kind source with `rowCount` rows, owned by `owner`. */
  protected def seedDataset(owner: UserId, rowCount: Int = 1): DataSourceId = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val payload = s"""{"columns":[{"name":"name","type":"string"}],"rows":${(1 to rowCount).map(i => s"""["r-$i"]""").mkString("[", ",", "]")}}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($dsId, 'ds', 'dataset', '{}', ${owner.value}::uuid, now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, payload)
    )))
    DataSourceId(dsId)
  }

  /** A pipeline owned by `owner`, with one root per `rootDsIds` entry (position-ordered). */
  protected def seedPipeline(owner: UserId, rootDsIds: Vector[DataSourceId]): PipelineId = {
    import PostgresProfile.api._
    val pid = UUID.randomUUID().toString
    val rootInserts = rootDsIds.zipWithIndex.map { case (dsId, idx) =>
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position)
             VALUES (${UUID.randomUUID().toString}, $pid, ${dsId.value}, $idx)"""
    }
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', ${owner.value}::uuid, now(), now())""",
      DBIO.seq(rootInserts: _*)
    )))
    PipelineId(pid)
  }

  protected def seedAnalyzeWithAiStep(pipelineId: PipelineId): Unit = {
    val cfg = AnalyzeWithAiConfig("name", "go", Vector(AnalyzeWithAiOutputField("sentiment", "string")))
    await(pipelineStepRepo.insertInternal(pipelineId, "analyzewithai", cfg, enabled = true, parentStepId = None, explicitRootId = None))
  }

  /** HEL-1279: a `compute` step (a cheap op) persisted with an EMPTY required `column` -- certain
   *  to fail at run time with `STEP_CONFIG_INVALID` (HEL-814 D2: persistable, rejected at run). */
  protected def seedMisconfiguredComputeStep(pipelineId: PipelineId, enabled: Boolean = true): PipelineStep =
    await(pipelineStepRepo.insertInternal(pipelineId, "compute", ComputeConfig("", "1 + 1", None), enabled = enabled, parentStepId = None, explicitRootId = None))

  protected def seedGrant(pipelineId: PipelineId, granteeId: UserId, role: String): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                          VALUES ('pipeline', ${pipelineId.value}, ${granteeId.value}::uuid, $role, now())"""))
  }

  protected def deniedEntry(results: Vector[EvaluatedPipeline], pipelineId: PipelineId): Option[EvaluatedPipeline.Denied] =
    results.collectFirst { case d: EvaluatedPipeline.Denied if d.pipelineId == pipelineId => d }

  protected def debounceRowExists(pipelineId: PipelineId): Boolean = {
    import PostgresProfile.api._
    await(db.run(sql"""SELECT 1 FROM pipeline_auto_run_debounce WHERE pipeline_id = ${pipelineId.value}""".as[Int])).nonEmpty
  }
}
