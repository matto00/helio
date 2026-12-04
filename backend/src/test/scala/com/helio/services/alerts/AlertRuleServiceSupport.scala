package com.helio.services.alerts

import com.helio.services.alerts.AlertRuleService
import com.helio.api.protocols.alerts.CreateAlertRuleRequest
import com.helio.domain.model._
import com.helio.infrastructure.persistence.alerts.AlertRuleRepository
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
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

/** Shared fixtures and DB lifecycle of [[AlertRuleServiceSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait AlertRuleServiceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var alertRuleRepo: AlertRuleRepository = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var pipelineRepo: PipelineRepository   = _
  protected var outputRepo: OutputRepository       = _
  protected var service: AlertRuleService          = _

  protected val owner1Id = UUID.randomUUID().toString
  protected val owner2Id = UUID.randomUUID().toString
  protected val owner1   = UserId(owner1Id)
  protected val owner2   = UserId(owner2Id)
  protected val user1    = AuthenticatedUser(owner1)
  protected val user2    = AuthenticatedUser(owner2)

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db             = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx        = new DbContext(db, db)
    alertRuleRepo  = new AlertRuleRepository(ctx)
    dataSourceRepo = new DataSourceRepository(ctx)
    pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)
    outputRepo     = new OutputRepository(ctx)
    service        = new AlertRuleService(alertRuleRepo, outputRepo)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def cleanDb(): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"DELETE FROM alert_rules"))
    await(db.run(sqlu"DELETE FROM outputs"))
    await(db.run(sqlu"DELETE FROM pipelines"))
    await(db.run(sqlu"DELETE FROM data_sources"))
    await(db.run(sqlu"DELETE FROM users"))
  }

  protected def seedUsers(): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($owner1Id::uuid, ${s"a-$owner1Id@helio.test"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($owner2Id::uuid, ${s"b-$owner2Id@helio.test"}, now())"""
    )))
  }

  /** HEL-904 (task 3.1): `AlertRuleService.create` now resolves a
   *  `targetOutputId` — builds the minimal real source -> pipeline -> Output
   *  chain its FK requires. Renamed call sites keep `.id`/`.id.value`
   *  unchanged (`Output.id: OutputId`, the retired `DataType.id: DataTypeId`'s
   *  direct successor -- cycle 29 deleted `DataType`/`DataTypeId` outright). */
  protected def insertDataType(ownerId: UserId): Output = {
    val now    = Instant.now()
    val user   = AuthenticatedUser(ownerId)
    val source = DatasetSource(DataSourceId(UUID.randomUUID().toString), "src", ownerId, now, now)
    val createdSource = await(dataSourceRepo.insert(source, user))
    val pipeline = await(pipelineRepo.create("pipe", Vector(createdSource.id), user)).getOrElse(
      throw new IllegalStateException("insertDataType fixture: pipeline create failed")
    )
    await(outputRepo.insertInternal(PipelineId(pipeline.id), None, ownerId, "out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(ownerId)))
  }

  protected val validCondition: JsValue =
    JsObject("comparator" -> JsString("gt"), "threshold" -> JsNumber(5))

  protected def createReq(
      targetDataTypeId: String,
      condition: JsValue = validCondition,
      enabled: Option[Boolean] = Some(true),
      severity: String = "warning",
      name: String = "My Rule",
      metric: String = "count"
  ): CreateAlertRuleRequest =
    CreateAlertRuleRequest(
      targetOutputId   = targetDataTypeId,
      metric           = metric,
      condition        = condition,
      severity         = severity,
      enabled          = enabled,
      name             = name
    )
}
