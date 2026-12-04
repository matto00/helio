package com.helio.api.routes.pipelines

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.api.routes.pipelines.{PipelineRunHistoryRoutes, PipelineRunLatestRoutes, PipelineRunRegistry, PipelineRunStatusRoutes, PipelineRunStreamRoutes, PipelineRunSubmitRoutes}
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.Materializer
import org.apache.pekko.stream.scaladsl.Sink
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.concat
import com.helio.api.JsonProtocols
import com.helio.domain._
import com.helio.domain.model._
import com.helio.infrastructure.persistence.alerts.{AlertEventRepository, AlertRuleRepository}
import com.helio.infrastructure.persistence.pipelines.{BinaryRefRepository, NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.alerts.AlertEvaluationService
import com.helio.services.pipelines.PipelineRunService
import com.helio.services.sources.ContentSourceSupport
import com.helio.spark.PipelineRunCache
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json.{JsArray, JsNumber, JsObject, JsString, enrichString}
import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.DurationInt
import com.helio.domain.steps.SecondaryInput

/** HEL-1977: shared lifecycle, fixtures and helpers of [[PipelineRunRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait PipelineRunRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContext                   = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres        = _
  protected var db: JdbcBackend.Database                  = _
  protected var ctx: DbContext                            = _
  protected var pipelineRepo: PipelineRepository          = _
  protected var stepRepo: PipelineStepRepository          = _
  protected var dataSourceRepo: DataSourceRepository      = _
  protected var pipelineRunRepo: PipelineRunRepository    = _
  protected var binaryRefRepo: BinaryRefRepository        = _
  protected var alertRuleRepo: AlertRuleRepository        = _
  protected var alertEventRepo: AlertEventRepository      = _
  protected var outputRepo: OutputRepository              = _
  protected var nodeSnapshotRepo: NodeSnapshotRepository  = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db               = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx              = new DbContext(db, db)(routeEc)
    dataSourceRepo   = new DataSourceRepository(ctx)(routeEc)
    stepRepo         = new PipelineStepRepository(ctx)(routeEc)
    pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    pipelineRunRepo  = new PipelineRunRepository(ctx)(routeEc)
    binaryRefRepo    = new BinaryRefRepository(ctx)(routeEc)
    alertRuleRepo    = new AlertRuleRepository(ctx)(routeEc)
    alertEventRepo   = new AlertEventRepository(ctx)(routeEc)
    outputRepo       = new OutputRepository(ctx)(routeEc)
    nodeSnapshotRepo = new NodeSnapshotRepository(ctx)(routeEc)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)


  protected def seedDsWithData(): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val dsConfig = """{"columns":[{"name":"name","type":"string"},{"name":"score","type":"double"}],"rows":[["alice",42.0],["bob",37.0]]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources
        (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, 'ds-with-data', 'dataset', '{}',
          '00000000-0000-0000-0000-000000000001', now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
    )))
    dsId
  }

  protected def seedDs(sourceType: String): String = {
    val dsConfig = if (sourceType == "dataset") """{"columns":[],"rows":[]}"""
                   else if (sourceType == "csv") """{"filePath":"/tmp/test.csv"}"""
                   else "{}"
    seedDsWithConfig(sourceType, dsConfig)
  }

  /** HEL-758 (design.md D7): `seedDs`'s body, parameterized on `config`
   *  instead of hardcoding it — lets a test seed a `rest_api` source with
   *  `{"url": "$RestSuccessUrl"}`/`{"url": "$RestFailureUrl"}`, or a `sql`
   *  source targeting either this file's own `embeddedPostgres` (reachable)
   *  or an unreachable `host=localhost, port=1`. */
  protected def seedDsWithConfig(sourceType: String, config: String): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, 'ds', $sourceType, $config,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  protected def seedPipeline(dsId: String): PipelineId = seedPipelineWithDtId(dsId)._1

  protected def seedPipelineWithDtId(dsId: String): (PipelineId, String) = {
    import PostgresProfile.api._
    val pid  = UUID.randomUUID().toString
    val dtId = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      
      sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at) VALUES ($pid, 'pipe', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    (PipelineId(pid), dtId)
  }

  // HEL-904 task 4.5: `seedDsWithMixedTypes` removed outright -- its sole
  // caller (the HEL-891 schema-union test) is deleted above.

  /** HEL-216: seed an `ImageSource` data source backed by a real on-disk PNG
   *  (via `ImageIO`, JDK-standard) so `InProcessPipelineEngine.loadRows`'s
   *  `ImageSource` case can actually decode it end-to-end. */
  protected def seedDsImage(): String = {
    import PostgresProfile.api._
    val tmp = newTempFile("helio-pipeline-image-", ".png").toFile
    val image = new java.awt.image.BufferedImage(3, 2, java.awt.image.BufferedImage.TYPE_INT_RGB)
    javax.imageio.ImageIO.write(image, "png", tmp)

    val dsId     = UUID.randomUUID().toString
    val dsConfig = s"""{"path":"${tmp.getAbsolutePath}"}"""
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, 'ds-image', 'image', $dsConfig,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  /** HEL-904 (task 3.1): `AlertRule` now targets an Output on the
   *  pipeline, not the pipeline's output DataType directly — seeds a
   *  root-node (`node_step_id = None`) Output attached to `pid` so
   *  `PipelineRunService`'s `outputRepo.listByPipelineInternal` hook
   *  (task 3.1) can find it. */
  protected def seedOutputForPipeline(pid: PipelineId): OutputId =
    await(outputRepo.insertInternal(pid, None, dummyUser.id, "out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id))).id

  /** HEL-466: seed an enabled `AlertRule` targeting the pipeline's Output,
   *  for the onRunSuccess -> AlertEvaluationService hook tests below. */
  protected def seedAlertRule(pid: PipelineId, metric: String, comparator: String, threshold: Double): AlertRuleId = {
    val now = Instant.now()
    val outputId = seedOutputForPipeline(pid)
    val rule = AlertRule(
      id             = AlertRuleId(UUID.randomUUID().toString),
      ownerId        = dummyUser.id,
      targetOutputId = outputId,
      metric         = metric,
      condition      = JsObject("comparator" -> JsString(comparator), "threshold" -> JsNumber(threshold)),
      name           = "HEL-466 test rule",
      enabled        = true,
      severity       = Severity.Warning,
      createdAt      = now,
      updatedAt      = now
    )
    await(alertRuleRepo.insert(rule, dummyUser)).id
  }


  protected val fileSystem = new LocalFileSystem(Paths.get("/"))

  protected val dummyUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))

  // HEL-758 (design.md D7, copied verbatim from
  // PipelineApplyProposalSpecBase.scala:63-69): a stub RestApiConnectorDriver keyed
  // on `config.url` so the same connector instance exercises both a
  // successful and a failing REST fetch.
  protected val RestSuccessUrl = "https://pipeline-run-routes.test/ok"
  protected val RestFailureUrl = "https://pipeline-run-routes.test/fail"
  protected val stubConnector = new RestApiConnectorDriver(Some { config =>
    if (config.connectorId == RestFailureUrl) Future.successful(Left("connector: endpoint unreachable"))
    else Future.successful(Right(JsArray(JsObject("name" -> JsString("alice"), "score" -> JsNumber(1)))))
  })

  /** Compose the 4 CS2c-3a run route files into a single route for testing. */
  protected def makeRoutes(
      cache: PipelineRunCache,
      runRepo: PipelineRunRepository = null,
      registry: PipelineRunRegistry = null,
      user: AuthenticatedUser = dummyUser,
      binRefRepo: BinaryRefRepository = null,
      alertEvalSvc: AlertEvaluationService = null,
      connector: RestApiConnectorDriver = stubConnector,
      // HEL-904 (task 3.1): alert evaluation now resolves Outputs via
      // `outputRepo` — defaults to this spec's real `outputRepo` (not
      // nullable-default `null` like the other repos above) so every
      // existing `makeRoutes(...)` call site that never mentions Outputs
      // still exercises the real per-Output evaluation hook unchanged.
      outRepo: OutputRepository = outputRepo,
      // HEL-904 task 4.1: replaces the retired `dtRepo`/`rowRepo` params —
      // defaults to this spec's real `nodeSnapshotRepo` (same non-nullable-
      // default convention as `outRepo` above) so every existing
      // `makeRoutes(...)` call site keeps exercising the real
      // node_snapshots write unchanged.
      nodeSnapRepo: NodeSnapshotRepository = nodeSnapshotRepo
  ): Route = {
    implicit val ec: ExecutionContext = routeEc
    val service = new PipelineRunService(
      pipelineRepo, stepRepo, dataSourceRepo, runRepo, cache, registry, fileSystem, binRefRepo, alertEvalSvc, connector,
      // HEL-952 task 8.1b: admits this spec's known-safe "localhost" SQL host past the egress
      // guard (real, unmodified isBlockedAddress for every other host) — repairs the SqlSource
      // run tests below now that InProcessPipelineEngine's SqlSource branch enforces the guard.
      isBlocked = (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr),
      outputRepo = outRepo, nodeSnapshotRepo = nodeSnapRepo
    )
    concat(
      new PipelineRunSubmitRoutes(service, user).routes,
      // HEL-1174: mounted BEFORE PipelineRunStatusRoutes -- exercises the SAME mount-order
      // precedence this spec's "runs/latest is not shadowed by runs/:runId" test relies on (see
      // PipelineRunLatestRoutes.scala's own doc comment / ApiRoutes.scala's mount-order comment).
      new PipelineRunLatestRoutes(service, user).routes,
      new PipelineRunStatusRoutes(service, user).routes,
      new PipelineRunHistoryRoutes(service, user).routes,
      new PipelineRunStreamRoutes(service, user).routes
    )
  }
}
