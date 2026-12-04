package com.helio.services.alerts

import com.helio.services.alerts.AlertEvaluationService
import com.helio.domain.model._
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.pipelines.{OutputHistoryRepository, OutputRepository, PipelineRepository}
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

/** Shared fixtures and DB lifecycle of [[AlertEvaluationServiceSpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait AlertEvaluationServiceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers =>

  implicit val ec: ExecutionContext = ExecutionContext.global

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var arRepo: AlertRuleRepository        = _
  protected var aeRepo: AlertEventRepository       = _
  protected var dsRepo: DataSourceRepository       = _
  protected var pipeRepo: PipelineRepository       = _
  protected var outRepo: OutputRepository          = _
  protected var svc: AlertEvaluationService        = _
  protected var histRepo: OutputHistoryRepository   = _
  protected var baseSvc: AlertEvaluationService     = _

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
    arRepo = new AlertRuleRepository(ctx)
    aeRepo = new AlertEventRepository(ctx)
    dsRepo = new DataSourceRepository(ctx)
    pipeRepo = new PipelineRepository(ctx, dsRepo)
    outRepo = new OutputRepository(ctx)
    svc    = new AlertEvaluationService(arRepo, aeRepo)
    histRepo = new OutputHistoryRepository(ctx)
    baseSvc  = new AlertEvaluationService(arRepo, aeRepo, histRepo)
  }

  override def afterAll(): Unit = {
    db.close()
    embeddedPostgres.close()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def cleanDb(): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"DELETE FROM output_snapshot_history"))
    await(db.run(sqlu"DELETE FROM alert_events"))
    await(db.run(sqlu"DELETE FROM alert_rules"))
    await(db.run(sqlu"DELETE FROM outputs"))
    await(db.run(sqlu"DELETE FROM pipelines"))
    await(db.run(sqlu"DELETE FROM data_sources"))
    await(db.run(sqlu"DELETE FROM users"))
  }

  protected val ownerId = UUID.randomUUID().toString
  protected val owner    = UserId(ownerId)
  protected val user     = AuthenticatedUser(owner)

  protected def seedUser(): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"a-$ownerId@helio.test"}, now())"""))
  }

  // HEL-904 cycle 29: dead `newDataType` fixture helper (zero call sites) deleted outright --
  // its retired `DataType`/`DataTypeId` return type no longer exists anywhere in model.scala.

  /** HEL-904 (task 3.1): `AlertRule` now targets an Output — builds the
   *  minimal real source -> pipeline -> Output chain its FK requires. */
  protected def seedOutput(): OutputId = {
    val now    = Instant.now()
    val source = DatasetSource(DataSourceId(UUID.randomUUID().toString), "src", owner, now, now)
    val createdSource = await(dsRepo.insert(source, user))
    val pipeline = await(pipeRepo.create("pipe", Vector(createdSource.id), user)).getOrElse(
      throw new IllegalStateException("seedOutput fixture: pipeline create failed")
    )
    await(outRepo.insertInternal(PipelineId(pipeline.id), None, owner, "out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner))).id
  }

  protected def condition(comparator: String, threshold: Double): JsValue =
    JsObject("comparator" -> JsString(comparator), "threshold" -> JsNumber(threshold))

  protected def seedRule(
      outputId: OutputId,
      metric: String,
      cond: JsValue,
      enabled: Boolean = true,
      severity: Severity = Severity.Warning
  ): AlertRule = {
    val now = Instant.now()
    val rule = AlertRule(
      id             = AlertRuleId(UUID.randomUUID().toString),
      ownerId        = owner,
      targetOutputId = outputId,
      metric         = metric,
      condition      = cond,
      name           = "Rule " + UUID.randomUUID().toString.take(8),
      enabled        = enabled,
      severity       = severity,
      createdAt      = now,
      updatedAt      = now
    )
    await(arRepo.insert(rule, user))
  }
}
