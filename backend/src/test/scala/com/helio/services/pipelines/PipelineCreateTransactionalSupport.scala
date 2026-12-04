package com.helio.services.pipelines

import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and DB lifecycle of [[PipelineCreateTransactionalSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait PipelineCreateTransactionalSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres       = _
  protected var db: JdbcBackend.Database                 = _
  protected var dataSourceRepo: DataSourceRepository     = _
  protected var pipelineRepo: PipelineRepository         = _
  protected var pipelineStepRepo: PipelineStepRepository = _
  protected var outputRepo: OutputRepository             = _
  protected var service: PipelineService                 = _

  protected val ownerId = UUID.randomUUID().toString
  protected val owner   = AuthenticatedUser(UserId(ownerId))

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx = new DbContext(db, db)

    dataSourceRepo   = new DataSourceRepository(ctx)
    pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)
    pipelineStepRepo = new PipelineStepRepository(ctx)
    outputRepo       = new OutputRepository(ctx)
    service          = new PipelineService(pipelineRepo, pipelineStepRepo, dataSourceRepo, outputRepo = outputRepo)

    seedUser()
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def seedUser(): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"owner-$ownerId@helio.test"}, now())"""))
  }

  protected def newSource(): DataSourceId = {
    val now = Instant.now()
    val source = DatasetSource(
      DataSourceId(UUID.randomUUID().toString), "src", owner.id, now, now,
      inferredSchema = Vector(SchemaField("amount", "float"), SchemaField("label", "string"))
    )
    await(dataSourceRepo.insert(source, owner)).id
  }

  // HEL-907 evaluator-final-2 non-blocking note 2: `PipelineCreateTransaction.validateStepCrossOwnerRefs`
  // is create_pipeline's own version of the sibling addStep
  // path's cross-owner join/union/lookup ACL check (the six POST/PATCH tests in
  // PipelineStepRoutesJoinUnionLookupSpec.scala and PipelineStepRoutesReorderSpec.scala) -- until now it had ZERO direct test coverage of its own, despite
  // being the exact same security-relevant class of check (an unauthorized secondary
  // data-source reference smuggled into a join/union/lookup step's config).
  protected val otherOwnerId = UUID.randomUUID().toString
  protected val otherOwner   = AuthenticatedUser(UserId(otherOwnerId))

  protected def newForeignSource(): DataSourceId = {
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($otherOwnerId::uuid, ${s"other-$otherOwnerId@helio.test"}, now())"""))
    val now = Instant.now()
    val source = DatasetSource(
      DataSourceId(UUID.randomUUID().toString), "foreign-src", otherOwner.id, now, now,
      inferredSchema = Vector(SchemaField("amount", "float"))
    )
    await(dataSourceRepo.insert(source, otherOwner)).id
  }
}
