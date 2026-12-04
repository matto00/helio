package com.helio.infrastructure.persistence.pipelines

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.PipelineRunRepository
import com.helio.services.pipelines.PipelineRunService
import com.helio.domain.model.{AuthenticatedUser, PipelineId, PipelineRunId, UserId}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.time.Instant
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt

trait PipelineRunRepositorySupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres      = _
  protected var db: JdbcBackend.Database                = _
  protected var pipelineRunRepo: PipelineRunRepository  = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db             = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    pipelineRunRepo = new PipelineRunRepository(new DbContext(db, db))
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected val systemUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))

  protected def seedPipeline(): PipelineId = seedPipelineFor(UserId("00000000-0000-0000-0000-000000000001"))

  /** HEL-505 tasks.md 3.1/8.1/8.4: parameterized owner variant of `seedPipeline` above, so the
   *  concurrency-cap tests below can seed two pipelines for the SAME owner (cross-pipeline count)
   *  or pipelines for two DIFFERENT owners (independent budgets) -- `seedPipeline()`'s hardcoded
   *  owner (the V32-seeded system user) stays the default for every pre-existing test in this file. */
  protected def seedPipelineFor(ownerId: UserId): PipelineId = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val pid  = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at)
             VALUES (${ownerId.value}::uuid, ${s"${ownerId.value}@test.local"}, now())
             ON CONFLICT DO NOTHING""",
      sqlu"""INSERT INTO data_sources
               (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dsId, 'ds', 'dataset', '{"columns":[],"rows":[]}', ${ownerId.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', ${ownerId.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    PipelineId(pid)
  }

  /** HEL-1541 (design D8): the retention prune never deletes a run with `completed_at IS NULL`. The retention tests below
   *  therefore seed FINISHED runs (a real pruned run is one that ended), on purpose: their subject is the ranking
   *  (newest N / 24 h window / cap), which an in-flight row is exempt from. */
  protected def insertTerminalRun(pid: PipelineId, startedAt: Instant): PipelineRunId = {
    val runId = PipelineRunId(UUID.randomUUID().toString)
    await(pipelineRunRepo.insertRun(runId, pid, startedAt, systemUser))
    await(pipelineRunRepo.updateRunTerminal(runId, "succeeded", startedAt.plusMillis(1), rowCount = Some(1), errorLog = None, systemUser,
      truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson))) shouldBe true
    runId
  }
  val otherUser = AuthenticatedUser(UserId(UUID.randomUUID().toString))
}
