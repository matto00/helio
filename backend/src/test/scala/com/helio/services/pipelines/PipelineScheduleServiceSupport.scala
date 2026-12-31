package com.helio.services.pipelines

import com.helio.services.pipelines.PipelineScheduleService
import com.helio.testsupport.LiveScheduleServices
import com.helio.api.protocols.pipelines.PutPipelineScheduleRequest
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineScheduleRepository}
import com.helio.infrastructure.persistence.DbContext
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and DB lifecycle of [[PipelineScheduleServiceSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait PipelineScheduleServiceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres     = _
  protected var db: JdbcBackend.Database               = _
  protected var service: PipelineScheduleService       = _
  // HEL-415: exposed (not local to beforeAll) so cycle-6.3 tests can seed a
  // scheduler-computed next_run_at directly — `put` itself never computes
  // one (that's the scheduler's tick()).
  protected var scheduleRepo: PipelineScheduleRepository = _

  protected val owner1Id = UUID.randomUUID().toString
  protected val owner2Id = UUID.randomUUID().toString
  protected val owner1   = UserId(owner1Id)
  protected val owner2   = UserId(owner2Id)
  protected val user1    = AuthenticatedUser(owner1)
  protected val user2    = AuthenticatedUser(owner2)
  // HEL-1837: grantee seeded by `seedUsers`.
  protected val granteeId = UUID.randomUUID().toString
  protected val grantee   = AuthenticatedUser(UserId(granteeId))

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx           = new DbContext(db, db)
    val dataSourceRepo = new DataSourceRepository(ctx)
    val pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)
    scheduleRepo = new PipelineScheduleRepository(ctx)
    service = LiveScheduleServices(ctx, scheduleRepo, pipelineRepo)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def cleanDb(): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"DELETE FROM resource_permissions WHERE resource_type = 'pipeline'"))
    await(db.run(sqlu"DELETE FROM pipeline_schedules"))
    await(db.run(sqlu"DELETE FROM pipelines"))
    await(db.run(sqlu"DELETE FROM data_sources"))
    await(db.run(sqlu"DELETE FROM users"))
  }

  protected def seedUsers(): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($owner1Id::uuid, ${s"a-$owner1Id@helio.test"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($owner2Id::uuid, ${s"b-$owner2Id@helio.test"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($granteeId::uuid, ${s"g-$granteeId@helio.test"}, now())"""
    )))
  }

  protected def seedPipeline(ownerId: String): PipelineId = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val dtId = UUID.randomUUID().toString
    val pid  = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources
               (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($dsId, 'ds', 'dataset', '{"columns":[],"rows":[]}', $ownerId::uuid, now(), now())""",
      
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', $ownerId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    PipelineId(pid)
  }

  protected def putReq(
      kind: String = "cron",
      expression: String = "*/5 * * * *",
      enabled: Option[Boolean] = Some(true),
      timezone: String = "UTC"
  ): PutPipelineScheduleRequest =
    PutPipelineScheduleRequest(kind = kind, expression = expression, enabled = enabled, timezone = timezone)
}
