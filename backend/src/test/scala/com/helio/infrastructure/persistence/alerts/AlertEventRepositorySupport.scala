package com.helio.infrastructure.persistence.alerts

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertRuleRepository, FiringOutcome}
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.domain.model._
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
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

trait AlertEventRepositorySupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var aeRepo: AlertEventRepository       = _
  protected var arRepo: AlertRuleRepository        = _
  protected var dsRepo: DataSourceRepository       = _
  protected var pipeRepo: PipelineRepository       = _
  protected var outRepo: OutputRepository          = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx = new DbContext(db, db)
    aeRepo = new AlertEventRepository(ctx)
    arRepo = new AlertRuleRepository(ctx)
    dsRepo = new DataSourceRepository(ctx)
    pipeRepo = new PipelineRepository(ctx, dsRepo)
    outRepo = new OutputRepository(ctx)
  }

  override def afterAll(): Unit = {
    db.close()
    embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def awaitEvent(f: Future[FiringOutcome]): AlertEvent = await(f).event

  protected def cleanDb(): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"DELETE FROM alert_events"))
    await(db.run(sqlu"DELETE FROM alert_rules"))
    await(db.run(sqlu"DELETE FROM outputs"))
    await(db.run(sqlu"DELETE FROM pipelines"))
    await(db.run(sqlu"DELETE FROM data_sources"))
    await(db.run(sqlu"DELETE FROM users"))
  }

  protected val owner1Id = UUID.randomUUID().toString
  protected val owner2Id = UUID.randomUUID().toString
  protected val owner1   = UserId(owner1Id)
  protected val owner2   = UserId(owner2Id)
  protected val user1    = AuthenticatedUser(owner1)
  protected val user2    = AuthenticatedUser(owner2)

  protected def seedUsers(): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($owner1Id::uuid, ${s"a-$owner1Id@helio.test"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($owner2Id::uuid, ${s"b-$owner2Id@helio.test"}, now())"""
    )))
  }

  // HEL-904 cycle 29: dead `newDataType` fixture helper (zero call sites) deleted outright --
  // its retired `DataType`/`DataTypeId` return type no longer exists anywhere in model.scala.

  protected val defaultCondition: JsValue =
    JsObject("comparator" -> JsString("gt"), "threshold" -> JsNumber(5))

  protected def newRule(ownerId: UserId, targetOutputId: OutputId): AlertRule = {
    val now = Instant.now()
    AlertRule(
      id             = AlertRuleId(UUID.randomUUID().toString),
      ownerId        = ownerId,
      targetOutputId = targetOutputId,
      metric         = "count",
      condition      = defaultCondition,
      name           = "My Rule",
      enabled        = true,
      severity       = Severity.Warning,
      createdAt      = now,
      updatedAt      = now
    )
  }

  /** HEL-904 (task 3.1): builds the minimal real source -> pipeline ->
   *  Output chain a rule's `targetOutputId` FK requires. */
  protected def newOutput(ownerId: UserId, user: AuthenticatedUser): OutputId = {
    val now    = Instant.now()
    val source = DatasetSource(DataSourceId(UUID.randomUUID().toString), "src", ownerId, now, now)
    val createdSource = await(dsRepo.insert(source, user))
    val pipeline = await(pipeRepo.create("pipe", Vector(createdSource.id), user)).getOrElse(
      throw new IllegalStateException("newOutput fixture: pipeline create failed")
    )
    await(outRepo.insertInternal(PipelineId(pipeline.id), None, ownerId, "out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(ownerId))).id
  }

  /** Seeds a user + Output + AlertRule owned by `ownerId`, returning the rule. */
  protected def seedRule(ownerId: UserId): AlertRule = {
    val user   = AuthenticatedUser(ownerId)
    val output = newOutput(ownerId, user)
    await(arRepo.insert(newRule(ownerId, output), user))
  }

}
