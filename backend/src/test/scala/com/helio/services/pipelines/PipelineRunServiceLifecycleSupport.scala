package com.helio.services.pipelines

import com.helio.testkit.TempDirectorySupport
import com.helio.services.sources.ContentSourceSupport
import com.helio.services.pipelines.PipelineRunService
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.engine.SourceReadLimits
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.engine.InProcessPipelineEngine
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._
import spray.json.DefaultJsonProtocol._
import java.nio.file.Paths
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Lifecycle (EmbeddedPostgres, repositories, the stub REST connector) of [[PipelineRunServiceSpec]] and its sibling classes (HEL-1974: moved out
 *  of the spec's class body, verbatim apart from `private` -> `protected`). */
trait PipelineRunServiceLifecycleSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers with TempDirectorySupport =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  // HEL-758: a minimal, real typed ActorSystem — RestApiConnectorDriver needs one to
  // construct (`implicit system: ActorSystem[_]`) but doesn't need pekko-http's
  // ScalatestRouteTest testkit (which would ambiguous-implicit-collide with the
  // `ec` above); this file's `stubConnector` below never issues a real HTTP
  // request (fetchOverride short-circuits it), so an idle guardian is enough.
  protected implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "pipeline-run-service-spec")

  // HEL-758 (design.md D7 pattern, copied from PipelineApplyProposalSpecBase):
  // a stub RestApiConnectorDriver keyed on `config.url` so the same connector
  // instance exercises both a successful and a failing REST fetch.
  protected val RestSuccessUrl = "https://pipeline-run-service.test/ok"
  protected val RestFailureUrl = "https://pipeline-run-service.test/fail"
  // HEL-861 (task 7.1): a third keyed outcome — 3303 rows, the ticket's own repro shape —
  // exercising the real REST-truncation path end to end through PipelineRunService.
  protected val RestBigUrl        = "https://pipeline-run-service.test/big"
  protected val RestBigTotalRows  = 3303
  // HEL-873 (evaluation-1.md CR2): a source returning EXACTLY `InProcessPipelineEngine
  // .MaxRunRows` rows -- the true at-cap boundary the no-false-positives acceptance criterion
  // names. Derived from the real constant, not a hardcoded `1000`, so this fixture can never
  // silently drift out of sync with the cap it is supposed to sit exactly on.
  protected val RestAtCapUrl = "https://pipeline-run-service.test/at-cap"
  // HEL-891 (task 1.1, fixture (i)): a heterogeneous JSON source exercising every shape the
  // pipeline-output schema-union fix must handle in one run. Row 0 deliberately lacks `rec`
  // (shape a). See design.md D2a: a `static` source can't express sparseness, so this is a
  // `rest_api` URL, keyed like the others.
  protected val RestHeterogeneousUrl = "https://pipeline-run-service.test/heterogeneous"
  protected val heterogeneousRow0 = JsObject(
    "id"          -> JsNumber(1),
    "rec_yd"      -> JsNumber(5),          // (c) integral in row 0, fractional later
    "frac_col"    -> JsNumber(BigDecimal("12.5")), // (b) fractional in row 0 -- the "double" defect
    "mixed_col"   -> JsNumber(10),          // (e) numeric in row 0, non-numeric later
    "date_col"    -> JsString("2024-01-01"), // (f) ISO date on every row
    "null_num"    -> JsNumber(1),           // (g) integral, null lands on a LATER row
    "all_null"    -> JsNull                 // (h) null on every row
  )
  protected val heterogeneousRow1 = JsObject(
    "id"          -> JsNumber(2),
    "rec"         -> JsNumber(166),         // (a) absent from row 0, present here
    "rec_yd"      -> JsNumber(BigDecimal("5.5")),
    "frac_col"    -> JsNumber(BigDecimal("7.5")),
    "mixed_col"   -> JsString("N/A"),
    "date_col"    -> JsString("2024-02-01"),
    "null_num"    -> JsNull,
    "all_null"    -> JsNull
  )
  // HEL-891 (task 1.6): a second keyed URL returning the SAME rows in reverse order, to prove
  // the derived schema is order-independent.
  protected val RestHeterogeneousReversedUrl = "https://pipeline-run-service.test/heterogeneous-reversed"
  protected val stubConnector = new RestApiConnectorDriver(Some { config =>
    if (config.connectorId == RestFailureUrl) Future.successful(Left("connector: endpoint unreachable"))
    else if (config.connectorId == RestBigUrl)
      Future.successful(Right(JsArray(
        (1 to RestBigTotalRows).map(i => JsObject("id" -> JsNumber(i))).toVector
      )))
    else if (config.connectorId == RestAtCapUrl)
      Future.successful(Right(JsArray(
        (1 to SourceReadLimits.DefaultRowCap).map(i => JsObject("id" -> JsNumber(i))).toVector
      )))
    else if (config.connectorId == RestHeterogeneousUrl)
      Future.successful(Right(JsArray(Vector(heterogeneousRow0, heterogeneousRow1))))
    else if (config.connectorId == RestHeterogeneousReversedUrl)
      Future.successful(Right(JsArray(Vector(heterogeneousRow1, heterogeneousRow0))))
    else Future.successful(Right(JsArray(JsObject("name" -> JsString("alice"), "score" -> JsNumber(1)))))
  })

  protected var embeddedPostgres: EmbeddedPostgres     = _
  protected var db: JdbcBackend.Database               = _
  protected var ctx: DbContext                         = _
  protected var pipelineRepo: PipelineRepository       = _
  protected var stepRepo: PipelineStepRepository       = _
  protected var dataSourceRepo: DataSourceRepository   = _
  protected var pipelineRunRepo: PipelineRunRepository = _
  protected var nodeSnapshotRepo: NodeSnapshotRepository = _
  protected var outputRepo: OutputRepository           = _
  protected var service: PipelineRunService            = _

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db              = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx             = new DbContext(db, db)
    dataSourceRepo  = new DataSourceRepository(ctx)
    stepRepo        = new PipelineStepRepository(ctx)
    pipelineRepo    = new PipelineRepository(ctx, dataSourceRepo)
    pipelineRunRepo = new PipelineRunRepository(ctx)
    nodeSnapshotRepo = new NodeSnapshotRepository(ctx)
    outputRepo      = new OutputRepository(ctx)
    val cache       = new PipelineRunCache()
    val fileSystem  = new LocalFileSystem(Paths.get("/"))
    // HEL-758: threads stubConnector so rest_api base-source tests below can
    // exercise a real (stubbed) fetch — no existing test above depends on the
    // connector being null (none of them seed a rest_api source).
    // HEL-904 task 4.1: `dataTypeRepo`/`dataTypeRowRepo` removed outright --
    // `nodeSnapshotRepo` is the sole row-materialization write now.
    service = new PipelineRunService(
      pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
      cache, registry = null, fileSystem, connector = stubConnector,
      // HEL-952 task 8.1b: admits this spec's known-safe "localhost" SQL host past the egress
      // guard (real, unmodified isBlockedAddress for every other host) — repairs the sql
      // base-source run/preview coverage below now that a real pipeline run enforces the guard.
      isBlocked = (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr),
      outputRepo = outputRepo,
      nodeSnapshotRepo = nodeSnapshotRepo
    )
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)
}
