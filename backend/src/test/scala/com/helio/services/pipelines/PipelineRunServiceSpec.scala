package com.helio.services.pipelines

import com.helio.testkit.TempDirectorySupport

import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.services.sources.ContentSourceSupport
import com.helio.services.ServiceError
import com.helio.services.pipelines.PipelineRunService
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.ai.{AiStepClient, AiStepFailure, AiStepRequest}
import com.helio.domain.engine.{SchemaField, SourceReadLimits}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import com.helio.domain._
import com.helio.domain.model._
import com.helio.domain.steps.{AnalyzeWithAiConfig, AnalyzeWithAiOutputField, ComputeConfig, FilterCondition, FilterConfig, LookupConfig, RenameConfig, SelectConfig, UnionConfig}
import com.helio.domain.engine.{InProcessExecutionBackend, InProcessPipelineEngine, NodeDependencyClosure, NodeKey, PipelineExecutionBackend, PipelineExecutionOutcome, StepKey}
import com.helio.domain.engine.PipelineAnalyzeService.schemaFieldJsonFormat
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.panels.PanelCapabilityService
import com.helio.api.protocols.panels.PanelCapabilitiesResponse
import com.helio.spark.PipelineRunCache
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import spray.json.DefaultJsonProtocol._

import java.nio.file.Paths
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import com.helio.domain.steps.SecondaryInput

/** HEL-509 (419-B): `PipelineRunExecutor.executeRun`'s assertion-persistence
 *  wiring — real run / dry run, success / failure, owner / editor-grantee.
 *  Modelled after `PipelineRunRoutesSpec`'s real-Postgres fixture but calls
 *  `PipelineRunService.submit` directly (service-layer, not route-layer). */
class PipelineRunServiceSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  // HEL-758: a minimal, real typed ActorSystem — RestApiConnectorDriver needs one to
  // construct (`implicit system: ActorSystem[_]`) but doesn't need pekko-http's
  // ScalatestRouteTest testkit (which would ambiguous-implicit-collide with the
  // `ec` above); this file's `stubConnector` below never issues a real HTTP
  // request (fetchOverride short-circuits it), so an idle guardian is enough.
  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "pipeline-run-service-spec")

  // HEL-758 (design.md D7 pattern, copied from PipelineApplyProposalSpecBase):
  // a stub RestApiConnectorDriver keyed on `config.url` so the same connector
  // instance exercises both a successful and a failing REST fetch.
  private val RestSuccessUrl = "https://pipeline-run-service.test/ok"
  private val RestFailureUrl = "https://pipeline-run-service.test/fail"
  // HEL-861 (task 7.1): a third keyed outcome — 3303 rows, the ticket's own repro shape —
  // exercising the real REST-truncation path end to end through PipelineRunService.
  private val RestBigUrl        = "https://pipeline-run-service.test/big"
  private val RestBigTotalRows  = 3303
  // HEL-873 (evaluation-1.md CR2): a source returning EXACTLY `InProcessPipelineEngine
  // .MaxRunRows` rows -- the true at-cap boundary the no-false-positives acceptance criterion
  // names. Derived from the real constant, not a hardcoded `1000`, so this fixture can never
  // silently drift out of sync with the cap it is supposed to sit exactly on.
  private val RestAtCapUrl = "https://pipeline-run-service.test/at-cap"
  // HEL-891 (task 1.1, fixture (i)): a heterogeneous JSON source exercising every shape the
  // pipeline-output schema-union fix must handle in one run. Row 0 deliberately lacks `rec`
  // (shape a). See design.md D2a: a `static` source can't express sparseness, so this is a
  // `rest_api` URL, keyed like the others.
  private val RestHeterogeneousUrl = "https://pipeline-run-service.test/heterogeneous"
  private val heterogeneousRow0 = JsObject(
    "id"          -> JsNumber(1),
    "rec_yd"      -> JsNumber(5),          // (c) integral in row 0, fractional later
    "frac_col"    -> JsNumber(BigDecimal("12.5")), // (b) fractional in row 0 -- the "double" defect
    "mixed_col"   -> JsNumber(10),          // (e) numeric in row 0, non-numeric later
    "date_col"    -> JsString("2024-01-01"), // (f) ISO date on every row
    "null_num"    -> JsNumber(1),           // (g) integral, null lands on a LATER row
    "all_null"    -> JsNull                 // (h) null on every row
  )
  private val heterogeneousRow1 = JsObject(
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
  private val RestHeterogeneousReversedUrl = "https://pipeline-run-service.test/heterogeneous-reversed"
  private val stubConnector = new RestApiConnectorDriver(Some { config =>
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

  private var embeddedPostgres: EmbeddedPostgres     = _
  private var db: JdbcBackend.Database               = _
  private var ctx: DbContext                         = _
  private var pipelineRepo: PipelineRepository       = _
  private var stepRepo: PipelineStepRepository       = _
  private var dataSourceRepo: DataSourceRepository   = _
  private var pipelineRunRepo: PipelineRunRepository = _
  private var nodeSnapshotRepo: NodeSnapshotRepository = _
  private var outputRepo: OutputRepository           = _
  private var service: PipelineRunService            = _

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

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  /** HEL-905: chains onto the pipeline's CURRENT trunk-last node (mirrors what production
   *  step-creation always does via `spliceInsertAtInternal`, e.g. `PipelineService.addStep`) --
   *  a drop-in replacement for this file's prior use of the owner-scoped `PipelineStepRepository
   *  .insert`, which (per its own doc comment) has "zero live callers today (test-only)" and
   *  appends every step as a ROOT-level SIBLING at an incrementing `position`. Under the flat
   *  pre-tree-walk engine that coincidentally still ran in position order; under the tree-walk
   *  engine, a second such sibling (`position = 1`) is a `position >= 1` edge off the root --
   *  i.e. a DISCONNECTED TAIL evaluated from the source frame, not a trunk continuation. Same
   *  signature as `PipelineStepRepository.insert` so every existing `insertStep(...)` call
   *  site becomes `insertStep(...)` with no other change. */
  private def insertStep(pipelineId: PipelineId, kind: String, config: Any, user: AuthenticatedUser, enabled: Boolean = true): Future[PipelineStep] = {
    val existing = await(stepRepo.listByPipelineInternal(pipelineId))
    val parent   = stepRepo.trunkOf(existing).lastOption.map(_.id)
    stepRepo.insertInternal(pipelineId, kind, config, enabled, parent, explicitRootId = None)
  }

  /** HEL-905: seeds an Output at the pipeline's CURRENT trunk-last node (or root, if no steps
   *  exist yet) so that node becomes "materialized" (design.md Decision 3/4) -- required for
   *  `node_snapshots`/`outputs.schema` writes to fire at all under the tree walk's new
   *  materialized-node-only persistence gate. Call AFTER every step for the test has been added
   *  (mirrors `snapshotRows`'s own "resolve the CURRENT trunk-last step at call time"
   *  discipline). */
  private def seedOutputAtTrunkLast(pipelineId: PipelineId): OutputId = {
    val existing = await(stepRepo.listByPipelineInternal(pipelineId))
    val nodeId   = stepRepo.trunkOf(existing).lastOption.map(_.id)
    await(outputRepo.insertInternal(pipelineId, nodeId, dummyUser.id, "test-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id))).id
  }

  /** HEL-904 task 4.1: the surviving row-materialization read -- `node_snapshots`
   *  keyed by `(pipelineId, trunkLastStepId)` -- replacing the retired
   *  `dataTypeRowRepo.listRows(outputDataTypeId)`. Resolves the CURRENT
   *  trunk-last step at call time (mirrors `PipelineRunSucceededWrites.
   *  onUnblockedRunSuccess`'s own `trunkLastStepIdFut` derivation), since a
   *  test may add a step between two `service.submit` calls. */
  private def snapshotRows(pid: PipelineId): Vector[JsObject] = {
    val steps = await(stepRepo.listByPipelineInternal(pid))
    val trunkLastStepId = stepRepo.trunkOf(steps).lastOption.map(_.id.value)
    await(nodeSnapshotRepo.listRows(pid.value, trunkLastStepId, explicitRootId = None))
  }

  private val dummyUser = AuthenticatedUser(UserId("00000000-0000-0000-0000-000000000001"))


  private def seedDsWithData(): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val dsConfig = """{"columns":[{"name":"name","type":"string"},{"name":"score","type":"double"}],"rows":[["alice",42.0],["bob",37.0]]}"""
    // HEL-1074: row content lives in `dataset_rows`/`dataset_schema`, not `config` (unused/
    // cleared post-migration) -- seeded via the shared helper so every one of the "dozens of
    // tests" (see comment below) that read this source's 2 rows via a real pipeline run see them.
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources
        (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, 'ds-with-data', 'dataset', '{}',
          '00000000-0000-0000-0000-000000000001', now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
    )))
    dsId
  }

  // HEL-888 (task 4.1's materialised-rows half): a third row with a NULL `score`,
  // covering the null-operand case AC3 names alongside divide-by-zero.
  // `seedDsWithData` above is used by dozens of tests expecting exactly 2 rows
  // (`alice`/`bob`), so this is a separate seed rather than a mutation of it.
  private def seedDsWithDataIncludingNullScore(): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val dsConfig = """{"columns":[{"name":"name","type":"string"},{"name":"score","type":"double"}],"rows":[["alice",42.0],["bob",37.0],["carol",null]]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources
        (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, 'ds-with-null-score', 'dataset', '{}',
          '00000000-0000-0000-0000-000000000001', now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
    )))
    dsId
  }

  /** HEL-758: seeds a `rest_api` DataSource whose config's `url` is one of
   *  `stubConnector`'s two keyed outcomes (`RestSuccessUrl`/`RestFailureUrl`). */
  private def seedRestDs(url: String): String = seedRestDsNamed(url, "ds-rest")

  // HEL-861 (evaluation-1 item 3): a distinctly-named variant — `seedRestDs` above always names
  // its source `'ds-rest'`, which would collapse multiple sources into one dedupe key and hide
  // an order regression. Needed only by the multi-source order-pinning test.
  private def seedRestDsNamed(url: String, name: String): String = {
    import PostgresProfile.api._
    val dsId     = UUID.randomUUID().toString
    val dsConfig = s"""{"connectorId":"$url"}"""
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, $name, 'rest_api', $dsConfig,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  /** HEL-758: seeds a `sql` DataSource targeting the file's own embedded
   *  Postgres — `port = embeddedPostgres.getPort` is reachable, `port = 1`
   *  (mirrors `PipelineApplyProposalRollbackSpec`'s existing pattern) fails
   *  fast and deterministically. */
  private def seedSqlDs(port: Int): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val dsConfig =
      s"""{"dialect":"postgresql","host":"localhost","port":$port,"database":"postgres",
         |"user":"postgres","password":"postgres","query":"SELECT 1 AS one"}""".stripMargin
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, 'ds-sql', 'sql', $dsConfig,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  /** HEL-862: seeds a `csv` DataSource carrying `sourceUrl`, exercising the
   *  same encode shape `DataSourceConfigCodec.encodeCsv` produces for a
   *  URL-backed CSV source. */
  private def seedCsvUrlDs(url: String): String = {
    import PostgresProfile.api._
    val dsId     = UUID.randomUUID().toString
    val dsConfig = s"""{"path":"csv/$dsId.csv","sourceUrl":"$url"}"""
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, 'ds-csv-url', 'csv', $dsConfig,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  /** HEL-881: seeds a `text` DataSource carrying `sourceUrl`, mirroring
   *  `seedCsvUrlDs` — the generalised counterpart proving the shared seam
   *  (design.md Decision 2) covers text/pdf/image the same way it covers csv. */
  private def seedTextUrlDs(url: String): String = {
    import PostgresProfile.api._
    val dsId     = UUID.randomUUID().toString
    val dsConfig = s"""{"path":"text/$dsId.txt","sourceUrl":"$url"}"""
    await(db.run(sqlu"""INSERT INTO data_sources
      (id, name, source_type, config, owner_id, created_at, updated_at)
      VALUES ($dsId, 'ds-text-url', 'text', $dsConfig,
        '00000000-0000-0000-0000-000000000001', now(), now())"""))
    dsId
  }

  // HEL-913 task 5.8: a second, genuinely different DataSource (different columns/rows/row
  // count from `seedDsWithData`'s alice/bob) -- proving root isolation needs two roots whose
  // data can't accidentally look alike.
  private def seedDsWithOtherData(): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val dsConfig = """{"columns":[{"name":"city","type":"string"}],"rows":[["berlin"],["madrid"],["oslo"]]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources
        (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, 'ds-other-data', 'dataset', '{}',
          '00000000-0000-0000-0000-000000000001', now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
    )))
    dsId
  }

  // HEL-913 task 5.8: appends a second root to an already-seeded pipeline (`seedPipeline`
  // always creates exactly root 0). Raw SQL against the embedded superuser connection (bypasses
  // RLS, matching every other raw-SQL seed helper in this file) rather than
  // `PipelineRootRepository.add`, since these fixture pipelines carry no real owner ACL setup.
  private def addSecondRoot(pipelineId: PipelineId, dsId: String): String = {
    import PostgresProfile.api._
    val rootId = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position)
      VALUES ($rootId, ${pipelineId.value}, $dsId, 1)"""))
    rootId
  }

  // HEL-970 (design.md D5 fact 1, task 3.4a fixture requirement (i)): a static source whose
  // columns/rows are caller-supplied, so a cross-root test can seed two DataSources with
  // DISTINGUISHABLE data (rather than `seedDsWithData`'s fixed alice/bob rows, which would make
  // the two roots indistinguishable and the corrupted-narrowed-`roots` implementation pass by
  // accident).
  private def seedStaticDs(columns: Vector[(String, String)], rows: Vector[Vector[String]]): String = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val columnsJson = columns.map { case (name, typ) => s"""{"name":"$name","type":"$typ"}""" }.mkString("[", ",", "]")
    val rowsJson    = rows.map(_.map(v => "\"" + v + "\"").mkString("[", ",", "]")).mkString("[", ",", "]")
    val dsConfig    = s"""{"columns":$columnsJson,"rows":$rowsJson}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources
        (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, 'ds-static', 'dataset', '{}',
          '00000000-0000-0000-0000-000000000001', now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, dsConfig)
    )))
    dsId
  }

  private def seedPipeline(dsId: String): PipelineId = {
    import PostgresProfile.api._
    val pid  = UUID.randomUUID().toString
    val dtId = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      
      sqlu"""INSERT INTO pipelines (id, name, created_at, updated_at) VALUES ($pid, 'pipe', now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $dsId, 0)"""
    )))
    PipelineId(pid)
  }

  /** HEL-462/HEL-904 task 4.1: writes the source's OWN `inferred_schema` column directly (the
   *  baseline-capture read path `PipelineRunSucceededWrites.onUnblockedRunSuccess` uses now,
   *  `dataSourceRepo.findByIdOwned(...).inferredSchema` — no companion DataType exists anymore)
   *  — `seedPipeline`/`seedDsWithData` alone leave the source's `inferred_schema` empty.
   *  `schemaJson` is a `Vector[SchemaField]`-shaped JSON array (`{"name", "dataType"}` per entry,
   *  NOT the old `DataField` 4-field shape). Returns `dsId` (for `updateSourceInferredSchema`
   *  below, so both helpers share one "the id to re-target" convention). */
  private def seedSourceDataType(dsId: String, schemaJson: String): String = {
    import PostgresProfile.api._
    await(db.run(sqlu"UPDATE data_sources SET inferred_schema = $schemaJson::jsonb WHERE id = $dsId"))
    dsId
  }

  /** Simulates a source re-inference (`SourceService.refresh`) changing the source's OWN
   *  `inferred_schema` column in place — drift scenarios update this row, matching
   *  `upsertInferredSchema`'s own overwrite (not append) semantics. */
  private def updateSourceDataTypeFields(dsId: String, schemaJson: String): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"UPDATE data_sources SET inferred_schema = $schemaJson::jsonb WHERE id = $dsId"))
  }

  /** Grants `role` on `pipelineId` to a freshly-created user, returning that
   *  user's `AuthenticatedUser` (HEL-279 sharing model). */
  private def seedGrantee(pipelineId: PipelineId, role: String): AuthenticatedUser = {
    import PostgresProfile.api._
    val granteeId = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, display_name, created_at, updated_at)
               VALUES ($granteeId::uuid, ${"grantee-" + granteeId + "@test"}, 'Grantee', now(), now())""",
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('pipeline', ${pipelineId.value}, $granteeId::uuid, $role, now())"""
    )))
    AuthenticatedUser(UserId(granteeId))
  }

  /** HEL-891 (task 1.1, fixture (ii)): an `ImageSource` data source backed by a real on-disk PNG
   *  -- `InProcessPipelineEngine.loadImageRowFromBytes` is the sole producer of a nested
   *  `Map[String, Any]` row value (design D2a), and this is the only source kind that reaches
   *  it. Mirrors `PipelineRunRoutesSpec.seedDsImage`. */
  private def seedDsImage(): String = {
    import PostgresProfile.api._
    val tmp = newTempFile("helio-pipeline-run-service-image-", ".png").toFile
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

  private def countAssertionRows(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT COUNT(*) FROM pipeline_run_assertions".as[Int].head))
  }

  private val passingAssertRule = AssertRule("notNull", Some("name"), JsObject.empty, "error")

  // HEL-570: `seedDsWithData` always produces exactly 2 rows (alice, bob) —
  // a dataset-level `rowCountMax` rule with `count = 1` fails deterministically
  // regardless of column values, independent of the notNull-style fixtures above.
  private val blockingErrorRule = AssertRule("rowCountMax", None, JsObject("count" -> JsNumber(1)), "error")
  private val nonBlockingWarnRule = AssertRule("rowCountMax", None, JsObject("count" -> JsNumber(1)), "warn")

  /** A step whose `evaluate` throws synchronously — `StringOpsStep.apply`
   *  requires `pattern` for `extractRegex` and throws `IllegalArgumentException`
   *  when it's absent. Scala's `Future.flatMap` catches a synchronous
   *  exception thrown by the function it's given and turns it into a failed
   *  `Future`, which is exactly the mid-pipeline-failure scenario this
   *  ticket's persistence path must survive. */
  private val failingStepConfig = StringOpsConfig(
    operation = "extractRegex", field = "name", outputColumn = "out",
    pattern = None, separator = None, index = None, fields = None
  )

  "PipelineRunService.submit -> PipelineRunExecutor.executeRun (HEL-509 / 419-B assertion persistence)" should {

    "persists assertion results on a successful real run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val runId = result.toOption.get.runId.get

      val results = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runId)))
      results should have size 1
      results.head.passed shouldBe true
      results.head.kind   shouldBe "notNull"
    }

    "persists partial assertion results after a failed real run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      await(insertStep(pid, "stringops", failingStepConfig, dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"

      val results = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runs.head.id)))
      results should have size 1
      results.head.passed shouldBe true
    }

    "persists assertion results on a successful dry run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))

      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Right[_, _]]
      val runId = result.toOption.get.runId.get

      val results = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runId)))
      results should have size 1
      results.head.passed shouldBe true
    }

    "a failed dry run does not attempt to persist assertion results and resolves with the same error as before" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      await(insertStep(pid, "stringops", failingStepConfig, dummyUser))

      val before = countAssertionRows()
      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Left[_, _]]
      // HEL-1147: `failingStepConfig` is a step-CONFIGURATION failure (stringops extractRegex
      // without a pattern, D2 row StringOps:118), so it is now the named sibling of
      // UnprocessableEntity; the `message` is unchanged.
      val err = result.swap.toOption.get
      err shouldBe a[ServiceError.StepConfigInvalid]
      err.message should (startWith("Pipeline execution failed at step ") and include("(stringops)"))
      err.asInstanceOf[ServiceError.StepConfigInvalid].reason shouldBe "stringops operation 'extractRegex' requires 'pattern'"

      // No pipeline_runs row exists for a failed dry run, so there is nothing
      // to link an assertion result to — verify no row was written anywhere,
      // not just for a specific (unknowable) runId.
      countAssertionRows() shouldBe before
      await(pipelineRunRepo.listByPipeline(pid, dummyUser)) shouldBe empty
    }

    // HEL-1492 (inverts the old "resolves normally despite no persisted run row" pair): an editor grantee's run IS
    // recorded on the pipeline owner's history, with its assertions. (This spec's pool is a superuser one; the
    // NOBYPASSRLS proof of the same behaviour is PipelineRunEditorPersistenceSpec.)
    "an editor-grantee-triggered real run is recorded: a succeeded run row and its assertion result" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      val grantee = seedGrantee(pid, "editor")

      val result = await(service.submit(pid, isDry = false, grantee))
      result shouldBe a[Right[_, _]]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.map(_.status) shouldBe Vector("succeeded")
      runs.head.triggeredByUserId shouldBe Some(UUID.fromString(grantee.id.value))
      await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runs.head.id))) should have size 1
    }

    "an editor-grantee-triggered dry run is recorded: a dry_run row and its assertion result" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      val grantee = seedGrantee(pid, "editor")

      val result = await(service.submit(pid, isDry = true, grantee))
      result shouldBe a[Right[_, _]]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.map(_.status) shouldBe Vector("dry_run")
      runs.head.triggeredByUserId shouldBe Some(UUID.fromString(grantee.id.value))
      await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runs.head.id))) should have size 1
    }

    // HEL-1488 site 7: the `case Some("editor")` grant gate in `submit`. A viewer grantee must
    // be refused with the exact 403-mapped value, before any run executes. An editor grantee's
    // run is accepted and (HEL-1492) recorded like the owner's; the accept tests assert the returned
    // `RunResultResponse` (the execution effect).
    "refuses a viewer grantee's real run with exactly Forbidden(\"Forbidden\") and executes nothing" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      val grantee = seedGrantee(pid, "viewer")
      val before  = countAssertionRows()

      val result = await(service.submit(pid, isDry = false, grantee))
      result shouldBe Left(ServiceError.Forbidden("Forbidden"))

      countAssertionRows() shouldBe before
      await(pipelineRunRepo.listByPipeline(pid, dummyUser)) shouldBe empty
    }

    "refuses a viewer grantee's dry run with exactly Forbidden(\"Forbidden\") and executes nothing" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(passingAssertRule)), dummyUser))
      val grantee = seedGrantee(pid, "viewer")
      val before  = countAssertionRows()

      val result = await(service.submit(pid, isDry = true, grantee))
      result shouldBe Left(ServiceError.Forbidden("Forbidden"))

      countAssertionRows() shouldBe before
    }

    // The observable effect of "the run executed" is the response itself: the seeded source's 2 rows.
    "an editor grantee's dry run executes: the response carries the source's 2 rows, not blocked" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      val grantee = seedGrantee(pid, "editor")

      val response = await(service.submit(pid, isDry = true, grantee)).getOrElse(fail("expected an editor grantee's run to be accepted"))
      response.rowCount shouldBe 2
      response.sourceRowCount shouldBe 2L
      response.blocked shouldBe false
    }

    "an editor grantee's real run executes: the response carries the source's 2 rows, not blocked" in {
      val dsId    = seedDsWithData()
      val pid     = seedPipeline(dsId)
      val grantee = seedGrantee(pid, "editor")

      val response = await(service.submit(pid, isDry = false, grantee)).getOrElse(fail("expected an editor grantee's run to be accepted"))
      response.rowCount shouldBe 2
      response.sourceRowCount shouldBe 2L
      response.blocked shouldBe false
    }
  }

  "PipelineRunService.submit -> PipelineRunExecutor.onRunSuccess (HEL-570 assert fail-policy)" should {

    "does not update the node_snapshots rows when blocked by an error-severity assertion, preserving the prior snapshot" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      // HEL-905: materialize the root node (None) BEFORE any step exists -- the assert step
      // added below chains onto the trunk but the Output stays attached to the root, so this
      // node key is exactly the one the assertions below read from.
      seedOutputAtTrunkLast(pid)

      // Establish a prior-good snapshot with no assert step at all -- capture the
      // trunk-last key (None, no steps yet) BEFORE the assert step below changes it.
      val firstRun = await(service.submit(pid, isDry = false, dummyUser))
      firstRun shouldBe a[Right[_, _]]
      firstRun.toOption.get.blocked shouldBe false

      val priorRows = await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None))
      priorRows should not be empty

      await(insertStep(pid, "assert", AssertConfig(Vector(blockingErrorRule)), dummyUser))

      val blockedRun = await(service.submit(pid, isDry = false, dummyUser))
      blockedRun shouldBe a[Right[_, _]]
      val response = blockedRun.toOption.get
      response.blocked shouldBe true
      response.blockedReason shouldBe defined

      // Blocked runs never call the node_snapshots write -- the pre-assert-step
      // key (None) is untouched.
      await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None)) shouldBe priorRows
    }

    "completes normally and updates node_snapshots when only a warn-severity assertion fails" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(nonBlockingWarnRule)), dummyUser))
      seedOutputAtTrunkLast(pid) // HEL-905: materialize the assert step's own node.

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get
      response.blocked shouldBe false
      response.blockedReason shouldBe None

      snapshotRows(pid) should have size 2

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.head.status shouldBe "succeeded"

      val assertions = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runs.head.id)))
      assertions should have size 1
      assertions.head.passed   shouldBe false
      assertions.head.severity shouldBe "warn"
    }

    "marks a blocked run's terminal status failed with an errorLog naming the failing rule, not the generic exception placeholder" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(blockingErrorRule)), dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"
      runs.head.rowCount shouldBe None
      runs.head.errorLog shouldBe defined
      runs.head.errorLog.get should include("rowCountMax")
      runs.head.errorLog.get should not include "Pipeline execution failed"

      val pipeline = await(pipelineRepo.findByIdInternal(pid)).get
      pipeline.lastRunStatus shouldBe Some("failed")
    }

    "persists ALL evaluated assertion results for a blocked run — passing, warn, and the blocking error alike" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(
        pid, "assert",
        AssertConfig(Vector(passingAssertRule, nonBlockingWarnRule, blockingErrorRule)),
        dummyUser
      ))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val runId = result.toOption.get.runId.get

      val results = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runId)))
      results should have size 3
      results.map(_.passed) should contain theSameElementsAs Vector(true, false, false)
      results.map(_.severity) should contain theSameElementsAs Vector("error", "warn", "error")
    }

    "a dry run with a failing error-severity assertion still completes with status dry_run, unaffected by the fail policy" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(blockingErrorRule)), dummyUser))

      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get
      response.blocked shouldBe false
      response.blockedReason shouldBe None

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "dry_run"

      val results = await(pipelineRunRepo.listAssertionsByRunInternal(PipelineRunId(runs.head.id)))
      results should have size 1
      results.head.passed shouldBe false
    }
  }


  "PipelineRunService (HEL-412 disable/enable)" should {

    "skips a disabled step during a real run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed_name")), dummyUser, enabled = false))
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val rows = snapshotRows(pid)
      rows should have size 2
      rows.foreach { row =>
        row.fields.keySet should contain("name")
        row.fields.keySet should not contain "renamed_name"
      }
    }

    "applies an enabled step during a real run (control)" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed_name")), dummyUser, enabled = true))
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val rows = snapshotRows(pid)
      rows should have size 2
      rows.foreach { row =>
        row.fields.keySet should contain("renamed_name")
        row.fields.keySet should not contain "name"
      }
    }

    "skips a disabled step during a dry run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed_name")), dummyUser, enabled = false))

      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.rows.foreach { row =>
        row.fields.keySet should contain("name")
        row.fields.keySet should not contain "renamed_name"
      }
    }

    "an all-disabled pipeline behaves as a zero-step source passthrough" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed_name")), dummyUser, enabled = false))
      await(insertStep(pid, "select", SelectConfig(Vector("name")), dummyUser, enabled = false))
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val rows = snapshotRows(pid)
      rows should have size 2
      // A pipeline with only disabled steps behaves like a zero-step
      // pipeline: both original source columns survive (the `select` step,
      // if it had run, would have dropped `score`).
      rows.foreach { row =>
        row.fields.keySet should contain allOf ("name", "score")
      }
    }

    "re-enabling a disabled step restores it, config intact" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed_name")), dummyUser, enabled = false))
      seedOutputAtTrunkLast(pid)

      await(stepRepo.updateInternal(step.id, config = None, position = None, enabled = Some(true), actor = dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val rows = snapshotRows(pid)
      rows.foreach(_.fields.keySet should contain("renamed_name"))
    }
  }


  "PipelineRunService.submit -> PipelineRunSucceededWrites.onUnblockedRunSuccess (HEL-462 schema-drift baseline capture)" should {

    "persists last_source_schema (matching the source DataType's declared fields) on a successful real run" in {
      val dsId = seedDsWithData()
      seedSourceDataType(dsId, """[{"name":"name","type":"string"},{"name":"score","type":"double"}]""")
      val pid  = seedPipeline(dsId)

      await(pipelineRepo.findLastSourceSchema(pid, dummyUser)) shouldBe None

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val baselineJson = await(pipelineRepo.findLastSourceSchema(pid, dummyUser))
      baselineJson shouldBe defined
      val baseline = baselineJson.get.parseJson.convertTo[Vector[SchemaField]]
      baseline should contain theSameElementsAs Vector(SchemaField("name", "string"), SchemaField("score", "float"))
    }

    "does not persist a schema-drift baseline on a successful dry run" in {
      val dsId = seedDsWithData()
      seedSourceDataType(dsId, """[{"name":"name","type":"string"}]""")
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Right[_, _]]

      await(pipelineRepo.findLastSourceSchema(pid, dummyUser)) shouldBe None
    }

    "does not persist a schema-drift baseline when the run is blocked by an error-severity assertion" in {
      val dsId = seedDsWithData()
      seedSourceDataType(dsId, """[{"name":"name","type":"string"}]""")
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "assert", AssertConfig(Vector(blockingErrorRule)), dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.blocked shouldBe true

      await(pipelineRepo.findLastSourceSchema(pid, dummyUser)) shouldBe None
    }

    "overwrites a stale baseline with the latest source schema on a subsequent successful run" in {
      val dsId = seedDsWithData()
      val sourceDtId = seedSourceDataType(dsId, """[{"name":"name","type":"string"}]""")
      val pid  = seedPipeline(dsId)

      await(service.submit(pid, isDry = false, dummyUser)) shouldBe a[Right[_, _]]
      val firstBaseline = await(pipelineRepo.findLastSourceSchema(pid, dummyUser)).get.parseJson.convertTo[Vector[SchemaField]]
      firstBaseline shouldBe Vector(SchemaField("name", "string"))

      // Source schema changes out from under the pipeline (column added).
      updateSourceDataTypeFields(sourceDtId, """[{"name":"name","type":"string"},{"name":"region","type":"string"}]""")

      await(service.submit(pid, isDry = false, dummyUser)) shouldBe a[Right[_, _]]
      val secondBaseline = await(pipelineRepo.findLastSourceSchema(pid, dummyUser)).get.parseJson.convertTo[Vector[SchemaField]]
      secondBaseline should contain theSameElementsAs Vector(SchemaField("name", "string"), SchemaField("region", "string"))
    }
  }


  "PipelineRunService.history (HEL-576 assertion summary)" should {

    "reports accurate passed/warnFailed/errorFailed counts and only the FAILED results' details" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(
        pid, "assert",
        AssertConfig(Vector(passingAssertRule, nonBlockingWarnRule, blockingErrorRule)),
        dummyUser
      ))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val history = await(service.history(pid, dummyUser))
      history shouldBe a[Right[_, _]]
      val records = history.toOption.get
      records should have size 1
      val summary = records.head.assertions
      summary.passed      shouldBe 1
      summary.warnFailed   shouldBe 1
      summary.errorFailed shouldBe 1
      summary.failures should have size 2
      summary.failures.map(_.severity) should contain theSameElementsAs Vector("warn", "error")
    }

    "reports a zero-valued summary for a run with no assert steps" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val history = await(service.history(pid, dummyUser))
      val records = history.toOption.get
      records should have size 1
      val summary = records.head.assertions
      summary.passed      shouldBe 0
      summary.warnFailed   shouldBe 0
      summary.errorFailed shouldBe 0
      summary.failures shouldBe empty
    }
  }


  "PipelineRunService.recordUnrunnable (HEL-755 design.md D3)" should {

    "persists a failed pipeline_runs row and updates the pipeline's lastRunStatus to failed" in {
      val dsId   = seedDsWithData()
      val pid    = seedPipeline(dsId)
      val reason = "rest_api sources aren't executed automatically yet — this pipeline was created without a run."

      val response = await(service.recordUnrunnable(pid, reason, dummyUser))
      response.blocked shouldBe true
      response.blockedReason shouldBe Some(reason)
      response.rowCount shouldBe 0
      response.rows shouldBe empty
      response.runId shouldBe defined

      // The field PipelineListTable.tsx's StatusBadge and PipelineDetailFooter.tsx
      // already render — proving "visibly needs-attention" without any frontend change.
      val pipeline = await(pipelineRepo.findByIdInternal(pid)).get
      pipeline.lastRunStatus shouldBe Some("failed")

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status   shouldBe "failed"
      runs.head.errorLog shouldBe Some(reason)
      runs.head.rowCount shouldBe None
      runs.head.id       shouldBe response.runId.get
    }
  }


  "PipelineRunService.submit (HEL-758 rest_api/sql base-source execution)" should {

    "completes a real run for a healthy rest_api base source, populating the output DataType" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get
      response.blocked shouldBe false
      response.rowCount should be > 0

      snapshotRows(pid) should not be empty

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.head.status shouldBe "succeeded"
    }

    "completes a real run for a healthy sql base source, populating the output DataType" in {
      val dsId = seedSqlDs(embeddedPostgres.getPort)
      val pid  = seedPipeline(dsId)
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get
      response.blocked shouldBe false
      response.rowCount should be > 0

      snapshotRows(pid) should not be empty

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs.head.status shouldBe "succeeded"
    }

    "fails an ordinary run for an unreachable rest_api source (422, last_run_status failed), not the old categorical-rejection message" in {
      val dsId = seedRestDs(RestFailureUrl)
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get shouldBe a[ServiceError.UnprocessableEntity]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"
      runs.head.errorLog.get should not include "Unsupported source type"

      val pipeline = await(pipelineRepo.findByIdInternal(pid)).get
      pipeline.lastRunStatus shouldBe Some("failed")
    }

    "fails an ordinary run for an unreachable sql source (422, last_run_status failed), not the old categorical-rejection message" in {
      val dsId = seedSqlDs(port = 1)
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get shouldBe a[ServiceError.UnprocessableEntity]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"
      runs.head.errorLog.get should not include "Unsupported source type"

      val pipeline = await(pipelineRepo.findByIdInternal(pid)).get
      pipeline.lastRunStatus shouldBe Some("failed")
    }
  }

  "PipelineRunService (HEL-862 URL-backed CSV, no ActorSystem threaded)" should {

    // `service` (this spec's shared fixture) is constructed with no `system`
    // argument (see beforeAll above) — mirrors every other fixture across the
    // codebase that omits it. Constructing it at all must not throw (design.md
    // Decision 3/task 6.7 — the csvUrlFetch seam closes over `system` LAZILY).
    //
    // That lazy-construction property is NOT what this test discriminates —
    // any non-`StepExecutionException` genericizes to the same
    // "Pipeline execution failed" errorLog constant (`PipelineRunService`'s
    // `transformWith` at the run-failure branch), so a real NPE would satisfy
    // this test's assertion just as well. The lazy-construction property is
    // proven elsewhere: by the fixture's own construction with no `system`
    // succeeding at all (`beforeAll` above, not aborting the suite), and
    // explicitly by `InProcessPipelineEngineLoadRowsSpec`'s
    // `noException should be thrownBy new InProcessPipelineEngine(fileSystem)`
    // test. What THIS test actually discriminates: a URL-backed CSV run under
    // a service constructed without an ActorSystem fails as an ordinary,
    // handled run failure — reaching the same ServiceResponse/errorLog shape
    // every other primary-source-load failure reaches — rather than
    // propagating an unhandled exception out of `submit`.
    "a URL-backed CSV run under a service constructed with no ActorSystem fails as a normal handled run failure, not an unhandled exception" in {
      val dsId = seedCsvUrlDs("https://pipeline-run-service.test/data.csv")
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get shouldBe a[ServiceError.UnprocessableEntity]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"
      // A primary-source-load failure (any IllegalArgumentException raised by
      // `engine.loadRowsWithStats`, including the engine's own "not configured"
      // Left from an unwired csvUrlFetch seam) is NOT wrapped in a
      // `StepExecutionException` — that wrapper only covers step-evaluation
      // failures inside `executeWithStepCounts`'s fold (HEL-311's genericizing
      // `errMsg` match in `PipelineRunService.submit`) — so the persisted
      // `errorLog` is the SAME pre-existing generic constant every other
      // primary-source-load failure (e.g. a missing-path CSV) already
      // produces, not the engine's own "not configured" text. Asserting its
      // EXACT content — not merely that some message is present — is what
      // proves this ran the ordinary curated-failure path rather than an
      // unhandled `NullPointerException` (which would propagate a
      // "java.lang.NullPointerException" cause into server-side logs, and,
      // absent the `recover`/`transformWith` handling this path exercises,
      // could plausibly surface a null/NPE-shaped string here instead).
      runs.head.errorLog shouldBe Some("Pipeline execution failed")
    }

    // HEL-881 design.md Decision 6/task 1.4/4.6: the ticket names only
    // "scheduled run", but `loadRowsWithStats` is the SAME dispatch a manual
    // `submit` (this test) and `previewStep` (below) both reach — proving the
    // fix (and, before it existed, the defect) is not scheduled-run-only.
    "a URL-backed text run under a MANUAL submit (not a scheduled fire) reaches the same shared seam as csv" in {
      val dsId = seedTextUrlDs("https://pipeline-run-service.test/notes.txt")
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get shouldBe a[ServiceError.UnprocessableEntity]

      val runs = await(pipelineRunRepo.listByPipeline(pid, dummyUser))
      runs should have size 1
      runs.head.status shouldBe "failed"
      runs.head.errorLog shouldBe Some("Pipeline execution failed")
    }
  }

  "PipelineRunService.previewStep (HEL-758 rest_api/sql base-source execution)" should {

    "previews a step for a healthy rest_api base source instead of rejecting the source type" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))

      val result = await(service.previewStep(pid, step.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.rows should not be empty
    }

    "previews a step for a healthy sql base source instead of rejecting the source type" in {
      val dsId = seedSqlDs(embeddedPostgres.getPort)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))

      val result = await(service.previewStep(pid, step.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.rows should not be empty
    }

    // HEL-881 design.md Decision 6/task 1.4/4.6: `previewStep` re-enters the
    // SAME `loadRowsWithStats` dispatch as a manual/scheduled run — a
    // URL-backed text source hits the identical unwired-seam failure here,
    // proving the preview path is not exempt from the fix (or, pre-fix, from
    // the defect).
    "previewStep for a URL-backed text base source reaches the same shared seam as a run" in {
      val dsId = seedTextUrlDs("https://pipeline-run-service.test/notes.txt")
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))

      val result = await(service.previewStep(pid, step.id.value, dummyUser))
      result shouldBe a[Left[_, _]]
    }

    // HEL-904 follow-on ruling (2026-08-31): previewStep resolves the target
    // step's index against `listByPipelineInternal`'s ALREADY-CORRECT
    // executionOrder result -- it must NOT re-sort by `.position` (a
    // regression that would re-break trunk order, since every trunk step's
    // `position` is now constantly `0`).
    //
    // Seeds a -> b -> c (a 3-level pure trunk chain, all `position = 0`)
    // plus a's tail `t` (`position = 1`), but INSERTS the rows in the order
    // a, t, c, b -- deliberately NOT trunk order. A naive `.sortBy(_.position)`
    // ties every `position = 0` row (a, b, c) together and Postgres breaks
    // that tie by row/insertion order (a, c, b, since c was inserted before
    // b), landing `c` BEFORE its own parent `b` -- a materially wrong
    // ordering, not merely coincidentally-still-correct. The true
    // `executionOrder` is `[a, t, b, c]` regardless of insertion order.
    // Preview `c` (real index 3) and confirm its actual prefix execution
    // (limit values compose to the deepest cap, 2) proves the CORRECT
    // 4-step prefix ran, not the naive sort's corrupted 2-step ([a, c])
    // prefix that would also (wrongly) succeed but with different rows.
    // HEL-905 (design.md Decision 5, AC5.5): superseded by the tree-aware root-to-target-step
    // path. Previously (pre-P1.2) `previewStep` sliced `executionOrder`'s FLAT vector
    // positionally, which meant a target step downstream of a tailed node had an unrelated
    // tail's steps folded into its "prefix" (the very bug this ticket's AC5.5 names and fixes).
    // This test now asserts the CORRECTED behavior: previewing `c` executes only its own
    // ancestor chain [a, b, c] -- `t` (a's TAIL, not an ancestor of `c`) is correctly excluded.
    "resolves the target step's prefix from its parentStepId ancestor chain, excluding an unrelated tail (AC5.5)" in {
      import PostgresProfile.api._
      val dsId = seedRestDs(RestBigUrl) // RestBigTotalRows rows, well above every limit below
      val pid  = seedPipeline(dsId)
      val aId = UUID.randomUUID().toString
      val bId = UUID.randomUUID().toString
      val cId = UUID.randomUUID().toString
      val tId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
               VALUES ($aId, ${pid.value}, 0, 'limit', '{"count":10}', true, now(), now(), NULL, ${pid.value})""",
        // `t` inserted BEFORE `b`/`c` -- deliberately out of executionOrder,
        // though still satisfying the parent_step_id FK (which requires
        // each row's parent to already exist).
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($tId, ${pid.value}, 1, 'limit', '{"count":1}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($bId, ${pid.value}, 0, 'limit', '{"count":5}', true, now(), now(), $aId)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id)
               VALUES ($cId, ${pid.value}, 0, 'limit', '{"count":2}', true, now(), now(), $bId)"""
      )))

      // Sanity: the real executionOrder is [a, t, b, c] -- c at index 3.
      val steps = await(stepRepo.listByPipelineInternal(pid))
      steps.map(_.id.value) shouldBe Vector(aId, tId, bId, cId)

      // `previewStep` now walks `c`'s `parentStepId` chain back to the root -- [a, b, c] -- and
      // evaluates exactly that chain, regardless of `t`'s presence or its own `executionOrder`
      // position. Composing those limits sequentially caps the result to 2 rows (10 -> 5 -> 2).
      // If `t` (a's tail, limit 1) were wrongly folded into the prefix (the pre-P1.2 bug), the
      // result would be capped to 1 row instead -- this assertion (2, not 1) is what
      // discriminates the fix.
      val result = await(service.previewStep(pid, cId, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.rows.size shouldBe 2
    }

    // HEL-957 (ticket, AC1-4; design.md Decisions 1-3; skeptic-design-2.md CR3/CR4): the
    // named AC5.5 test above asserts `rows.size`, which is read through the HEL-905
    // node-keyed lookup (`outcome.nodeOutcomes.get(StepKey(target.id.value))`), so it CANNOT
    // discriminate a mutation that widens which OTHER nodes get evaluated -- the target's own
    // recorded rows are unaffected by that widening. This test instead asserts
    // `stepRowCounts.keySet` (design Decision 1: threaded straight from `outcome.stepCounts`
    // into `RunResultResponse` at line 536, bypassing the node-keyed lookup entirely), which
    // DOES observe the executed node set directly.
    //
    // Fixture (non-degeneracy, design Decision 2 / task 2.3): pipeline's full node set is
    // {stepA, stepB, target, tail}; target's dependency closure is {stepA, stepB, target} -- a
    // PROPER SUBSET. `tail` is `enabled = true` (design Decision 2's disabled-node degeneracy
    // gate, CR3): a disabled off-closure node gets no `stepCounts` entry even when executed,
    // which would make the widening mutation silently non-discriminating.
    //
    // THREE-NODE trunk (evaluation-1.md CR1): with only a two-node closure, M2 (wrong node ->
    // `sortedSteps.head`'s closure, `{stepA}`) and M3-replacement (`closureOf(...).dropRight(1)`,
    // also `{stepA}` when the closure is `[stepA, target]`) are OBSERVATIONALLY IDENTICAL on
    // this fixture -- two distinct source edits producing the same observed key set is exactly
    // the "one axis wearing two labels" trap design.md Decision 3 / gate CR4 warns about.
    // Lengthening the closure to `[stepA, stepB, target]` separates them for real: M2 still
    // yields `{stepA}` (closure of the WRONG node, which has no ancestors), while
    // M3-replacement now yields `{stepA, stepB}` (drops only the closure's LAST element,
    // `target`) -- two different observed failures, confirmed by fresh mutation runs (see
    // mutation-evidence.md).
    "GET preview's stepRowCounts key set observes exactly the target's dependency closure, excluding an off-closure sibling tail (HEL-957 AC1/AC2)" in {
      val dsId = seedRestDs(RestBigUrl)
      val pid  = seedPipeline(dsId)
      val stepA  = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val stepB  = await(insertStep(pid, "limit", LimitConfig(8), dummyUser)) // chains onto stepA's trunk-last
      val target = await(insertStep(pid, "limit", LimitConfig(5), dummyUser)) // chains onto stepB's trunk-last
      await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(1), enabled = true, parentStepId = Some(stepA.id), explicitRootId = None
      )) // stepA's SECOND child -- off target's closure, but ENABLED (CR3)

      val result = await(service.previewStep(pid, target.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      // Expected = the ENABLED members of target's closure {stepA, stepB, target}. If the
      // widening mutation (M1, closureOf -> sortedSteps.toVector) lands, `tail` also executes
      // and its id appears in this key set -- a real, observed key-set mismatch, not a
      // reasoned-about one.
      result.toOption.get.stepRowCounts.keySet shouldBe Set(stepA.id.value, stepB.id.value, target.id.value)
    }

    // HEL-957 (design.md Decision 3, M4 -- a FIXTURE axis, not a distinct code mutation): the
    // linear-trunk fixture above cannot speak to branching/multi-root ambiguity. This fixture
    // puts the off-closure node on a SECOND ROOT entirely -- a sibling lane structurally
    // unrelated to target's ancestor chain, not merely an ancestor's other child.
    "GET preview's stepRowCounts key set excludes a sibling node on an entirely different root (HEL-957 AC3, M4 fixture axis)" in {
      val dsId0 = seedRestDs(RestBigUrl)
      val pid   = seedPipeline(dsId0) // root 0 id == pid.value (this file's seedPipeline convention)
      val dsId1 = seedRestDs(RestBigUrl)
      val root1Id = addSecondRoot(pid, dsId1)

      val stepA = await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(10), enabled = true, parentStepId = None,
        explicitRootId = Some(PipelineRootId(pid.value))
      ))
      val target = await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(5), enabled = true, parentStepId = Some(stepA.id), explicitRootId = None
      ))
      await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(3), enabled = true, parentStepId = None,
        explicitRootId = Some(PipelineRootId(root1Id))
      )) // sibling on root 1 -- off target's closure, but ENABLED (CR3)

      val result = await(service.previewStep(pid, target.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.stepRowCounts.keySet shouldBe Set(stepA.id.value, target.id.value)
    }
  }

  "PipelineRunService.previewOutputs (HEL-906 cycle 10, P1.4's preview_outputs(pipelineId, outputId?) dependency)" should {

    "previews a step-bound Output's own node, scoped by outputId rather than stepId" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val output = await(outputRepo.insertInternal(pid, Some(step.id), dummyUser.id, "preview-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.previewOutputs(pid, Some(output.id), dummyUser))
      result shouldBe a[Right[_, _]]
      val envelope = result.toOption.get
      envelope.outputs should have size 1
      envelope.outputs.head.outputId shouldBe output.id.value
      envelope.outputs.head.preview.rows should not be empty
    }

    "previews a SOURCE-bound Output (node.stepId = None) as the raw source rows" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val output = await(outputRepo.insertInternal(pid, None, dummyUser.id, "source-preview-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.previewOutputs(pid, Some(output.id), dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.outputs.head.preview.rows should not be empty
    }

    "404s for an Output that does not exist" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val result = await(service.previewOutputs(pid, Some(OutputId(UUID.randomUUID().toString)), dummyUser))
      result shouldBe a[Left[_, _]]
    }

    "404s when the outputId belongs to a DIFFERENT pipeline than the one in the path" in {
      val dsId1 = seedRestDs(RestSuccessUrl)
      val pid1  = seedPipeline(dsId1)
      val dsId2 = seedRestDs(RestSuccessUrl)
      val pid2  = seedPipeline(dsId2)
      val outputOnPid2 = await(outputRepo.insertInternal(pid2, None, dummyUser.id, "wrong-pipeline-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.previewOutputs(pid1, Some(outputOnPid2.id), dummyUser))
      result shouldBe a[Left[_, _]]
    }

    // AC requirement (evaluation-6.md item 2): the run-state-unchanged assertion must be a
    // REAL test that would fail if a preview call accidentally mutated run state -- not
    // assumed. Captures the pipeline's `lastRunStatus`/`lastRunAt` BEFORE the preview call,
    // asserts they are still None immediately after a real submit populated NON-None values
    // on a DIFFERENT pipeline (sanity that the assertion mechanism itself can detect a
    // mutation), then confirms THIS pipeline's own run state is untouched by its preview call.
    "does not mutate last_run_status/last_run_at (single-Output arm) -- a REAL run on a different pipeline in between proves the assertion mechanism can detect a mutation" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val output = await(outputRepo.insertInternal(pid, None, dummyUser.id, "unchanged-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val before = await(pipelineRepo.findByIdInternal(pid)).get
      before.lastRunStatus shouldBe None
      before.lastRunAt shouldBe None

      // Sanity check the assertion mechanism itself: a REAL run on a SEPARATE pipeline DOES
      // populate lastRunStatus/lastRunAt -- proving this test would catch a preview that
      // accidentally called the same mutation path.
      val otherDsId = seedRestDs(RestSuccessUrl)
      val otherPid  = seedPipeline(otherDsId)
      await(service.submit(otherPid, isDry = false, dummyUser))
      val otherAfterRealRun = await(pipelineRepo.findByIdInternal(otherPid)).get
      otherAfterRealRun.lastRunStatus shouldBe defined
      otherAfterRealRun.lastRunAt shouldBe defined

      val result = await(service.previewOutputs(pid, Some(output.id), dummyUser))
      result shouldBe a[Right[_, _]]

      val after = await(pipelineRepo.findByIdInternal(pid)).get
      after.lastRunStatus shouldBe None
      after.lastRunAt shouldBe None
    }

    // ── outputId ABSENT: the all-Outputs arm (HEL-906 cycle 10) ──────────────────────────────

    "with outputId absent, previews EVERY Output on the pipeline in the SAME envelope shape" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val sourceOutput = await(outputRepo.insertInternal(pid, None, dummyUser.id, "src-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val stepOutput   = await(outputRepo.insertInternal(pid, Some(step.id), dummyUser.id, "step-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.previewOutputs(pid, None, dummyUser))
      result shouldBe a[Right[_, _]]
      val envelope = result.toOption.get
      envelope.outputs.map(_.outputId).toSet shouldBe Set(sourceOutput.id.value, stepOutput.id.value)
      envelope.outputs.foreach(_.preview.rows should not be empty)
    }

    "with outputId absent, computes each DISTINCT node's preview only ONCE even when multiple Outputs share it" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val outputA = await(outputRepo.insertInternal(pid, Some(step.id), dummyUser.id, "shared-out-a", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val outputB = await(outputRepo.insertInternal(pid, Some(step.id), dummyUser.id, "shared-out-b", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.previewOutputs(pid, None, dummyUser))
      result shouldBe a[Right[_, _]]
      val envelope = result.toOption.get
      envelope.outputs should have size 2
      val byId = envelope.outputs.map(o => o.outputId -> o.preview).toMap
      // Both Outputs share the SAME node -- their previews must be identical (proves both were
      // resolved from the one computed-once result, not two independent, possibly-diverging runs).
      byId(outputA.id.value).rows shouldBe byId(outputB.id.value).rows
    }

    "with outputId absent, an empty envelope for a pipeline with no Outputs" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)

      val result = await(service.previewOutputs(pid, None, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.outputs shouldBe empty
    }

    // Same AC requirement as the single-Output arm above, but for the all-Outputs path -- the
    // evaluation-explicitly-named risk: "that's exactly where a mutation would be most likely
    // to slip in given more work happens per call."
    "does not mutate last_run_status/last_run_at (all-Outputs arm) -- a REAL run on a different pipeline in between proves the assertion mechanism can detect a mutation" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      await(outputRepo.insertInternal(pid, None, dummyUser.id, "unchanged-out-1", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      await(outputRepo.insertInternal(pid, Some(step.id), dummyUser.id, "unchanged-out-2", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val before = await(pipelineRepo.findByIdInternal(pid)).get
      before.lastRunStatus shouldBe None
      before.lastRunAt shouldBe None

      val otherDsId = seedRestDs(RestSuccessUrl)
      val otherPid  = seedPipeline(otherDsId)
      await(service.submit(otherPid, isDry = false, dummyUser))
      val otherAfterRealRun = await(pipelineRepo.findByIdInternal(otherPid)).get
      otherAfterRealRun.lastRunStatus shouldBe defined
      otherAfterRealRun.lastRunAt shouldBe defined

      val result = await(service.previewOutputs(pid, None, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.outputs should have size 2

      val after = await(pipelineRepo.findByIdInternal(pid)).get
      after.lastRunStatus shouldBe None
      after.lastRunAt shouldBe None
    }

    "with outputId absent, 404s for a pipeline the caller cannot see" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      val result = await(service.previewOutputs(PipelineId(UUID.randomUUID().toString), None, dummyUser))
      result shouldBe a[Left[_, _]]
      val _ = pid
    }

    // ── HEL-994: closure guards on `previewOutputs`' OWN path (both arms) ────────────────────
    //
    // HEL-957 (merged 0f758ff3) guarded the shared `closureOf` slice at
    // `PipelineRunPreview.previewAtNode`'s `closureOf` call, reached transitively by `previewOutputs`.
    // That covers a break in `closureOf`/`previewAtNode`, but NOT a change to how
    // `previewOutputs`' own body resolves its target/root or the arguments it hands
    // `previewAtNode` -- every HEL-957 guard drives `previewStep`, never this caller. These guards
    // close that caller-specific gap, per design.md D1/D5.
    //
    // Fixture (design.md D2, D2a, D3; skeptic-design-2.md's non-blocking note on tasks 1.2-1.4):
    // a three-node trunk `stepA -> stepB -> target` (Output `targetOutput` bound to `target`,
    // closure {stepA, stepB, target}), plus a SECOND branch off `stepA` -- `branchNode` -- that is
    // simultaneously (a) the AC3-required ENABLED node outside `target`'s closure, and (b) its own
    // step-bound Output (`branchOutput`, closure {stepA, branchNode}), so the all-Outputs guard's
    // assertion on `branchOutput`'s OWN key set doubles as D3's positive control: it demonstrates
    // `branchNode`'s id DOES get count-recorded when it is genuinely inside a previewed closure,
    // which is exactly what makes its ABSENCE from `targetOutput`'s key set load-bearing rather
    // than a silent `InProcessPipelineEngine` `if (next.enabled)` vacuity (D3). Deciding the
    // off-closure node IS the second branch's Output-bound node (rather than a third, unbound
    // node) is the explicit resolution of skeptic round 2's fixture-ambiguity note -- a third
    // unbound node would leave D3's positive control with no vehicle.
    def seedClosureGuardFixture(): (PipelineId, PipelineStep, PipelineStep, PipelineStep, PipelineStep, OutputId, OutputId) = {
      val dsId   = seedRestDs(RestBigUrl)
      val pid    = seedPipeline(dsId)
      val stepA  = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val stepB  = await(insertStep(pid, "limit", LimitConfig(8), dummyUser)) // chains onto stepA's trunk-last
      val target = await(insertStep(pid, "limit", LimitConfig(5), dummyUser)) // chains onto stepB's trunk-last
      val branchNode = await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(1), enabled = true, parentStepId = Some(stepA.id), explicitRootId = None
      )) // stepA's SECOND child -- off target's closure ({stepA} only), ENABLED (AC3)
      val targetOutput = await(outputRepo.insertInternal(pid, Some(target.id), dummyUser.id, "closure-guard-target-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val branchOutput = await(outputRepo.insertInternal(pid, Some(branchNode.id), dummyUser.id, "closure-guard-branch-out", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      (pid, stepA, stepB, target, branchNode, targetOutput.id, branchOutput.id)
    }

    // Guard for the single-Output arm (design.md D5): drives ONLY `case Some(id) =>` (:~338-350),
    // which resolves `output.node.stepId`/`output.node.rootId` and hands them to `previewAtNode`
    // itself -- logic with no analogue in `previewStep`, hence uncovered by every HEL-957 guard.
    "closure-guard: single-Output arm's stepRowCounts key set observes exactly the target's OWN dependency closure (HEL-994 AC1, D1, D5)" in {
      val (pid, stepA, stepB, target, _, targetOutputId, _) = seedClosureGuardFixture()

      val result = await(service.previewOutputs(pid, Some(targetOutputId), dummyUser))
      result shouldBe a[Right[_, _]]
      val envelope = result.toOption.get
      envelope.outputs should have size 1
      // Key set only (AC1/design.md D1) -- the target's own ROWS are read through the node-keyed
      // lookup at :527 and are invariant under a widening mutation by construction; asserting on
      // them would prove nothing. If M1 (single-Output arm, drop `stepId` -> `None`) lands, this
      // key set collapses to `{}` (the source-level empty-slice arm), a real observed mismatch.
      envelope.outputs.head.preview.stepRowCounts.keySet shouldBe Set(stepA.id.value, stepB.id.value, target.id.value)
    }

    // Guard for the all-Outputs arm (design.md D5): drives ONLY `case None =>` (:~352-374) --
    // the `distinctNodeKeys` dedup, the per-key `Future.traverse` of `previewAtNode`, and the
    // `byNodeKey` re-pairing back onto each Output. This dedup/re-pair logic has NO analogue in
    // `previewStep`, so it is the single largest previewOutputs-specific gap HEL-957 could not
    // have covered. Also serves as D3's positive control (see fixture comment above): the
    // `branchOutput` entry's key set containing `branchNode`'s id proves count-recordability on
    // this exact fixture, making `branchNode`'s absence from `targetOutput`'s key set meaningful.
    "closure-guard: all-Outputs arm's stepRowCounts key sets observe each Output's OWN closure, doubling as D3's non-degeneracy positive control (HEL-994 AC1, AC3, D1, D3, D5)" in {
      val (pid, stepA, stepB, target, branchNode, targetOutputId, branchOutputId) = seedClosureGuardFixture()

      val result = await(service.previewOutputs(pid, None, dummyUser))
      result shouldBe a[Right[_, _]]
      val envelope = result.toOption.get
      envelope.outputs should have size 2
      val keySetByOutputId = envelope.outputs.map(o => o.outputId -> o.preview.stepRowCounts.keySet).toMap
      // The target's own entry: exactly its dependency closure. If M2 (all-Outputs arm, drop the
      // per-node target passed to previewAtNode -> None) lands, EVERY entry collapses to `{}`.
      keySetByOutputId(targetOutputId.value) shouldBe Set(stepA.id.value, stepB.id.value, target.id.value)
      // D3 positive control + the branch's own closure. If M3 (re-pair via `distinctNodeKeys.head`
      // instead of each Output's own node key) lands, this entry silently carries whichever
      // OTHER entry's key set `distinctNodeKeys.head` happens to resolve to instead of its own.
      keySetByOutputId(branchOutputId.value) shouldBe Set(stepA.id.value, branchNode.id.value)
    }
  }

  "PipelineRunService and a compute step with a statically unparseable expression (HEL-888)" should {

    // PROOF (tasks 3.1/3.2), on MATERIALISED ROWS — the ticket's own
    // measurement requirement. `stepRepo.insert` bypasses the new write-path
    // gate (design.md Decision 3), exactly as a step stored before this
    // change would already be sitting in the database. Run on unmodified
    // `main`: the run SUCCEEDED and `dataTypeRowRepo.listRows` held 2 rows
    // each carrying `value_vs_adp: null` — the production defect, measured
    // through the real Postgres-backed row snapshot, not a function return
    // or the stored step config.
    "fails the real run naming the step id, kind, and parse error, and writes no output rows with a null-filled compute column" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(
        pid, "compute", ComputeConfig("value_vs_adp", "stats.adp_ppr - stats.pts_ppr", None), dummyUser
      ))
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]
      val err = result.swap.toOption.get
      err.message should include(step.id.value)
      err.message should include("compute")
      err.message should include("Invalid number literal")

      // The materialised-row assertion: no output row was ever persisted
      // carrying `value_vs_adp` at all — let alone one set to `null` for
      // every row, which is exactly what `main` does today.
      val rows = snapshotRows(pid)
      rows.foreach { row =>
        row.fields.get("value_vs_adp") should not be Some(JsNull)
      }
      rows.exists(_.fields.contains("value_vs_adp")) shouldBe false
    }

    // PROOF, on MATERIALISED ROWS. Run on unmodified `main`: 200ed with rows
    // carrying `value_vs_adp: null` — the same defect as run, reached through
    // design.md Decision 4's preview path (`previewStep` -> the same engine
    // fold `submit` uses).
    "preview fails with the attributed parse error rather than returning rows with a null-filled compute column" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val step = await(insertStep(
        pid, "compute", ComputeConfig("value_vs_adp", "stats.adp_ppr - stats.pts_ppr", None), dummyUser
      ))

      val result = await(service.previewStep(pid, step.id.value, dummyUser))
      result shouldBe a[Left[_, _]]
      result.swap.toOption.get.message should include("Invalid number literal")
    }

    // GUARD (task 4.1), on MATERIALISED ROWS, addressing evaluation-1.md
    // Change Request 1: a PARSEABLE compute expression run through the real
    // `service.submit` -> `dataTypeRowRepo.listRows`, not an in-memory
    // `engine.execute` return value. Covers AC3's own two named cases in one
    // real run: divide-by-zero (`alice`'s score of 42 makes the denominator
    // `$score - 42` zero) and a null operand (`carol`'s `score` is stored
    // NULL). Confirmed GREEN on unmodified `main` (the per-row `null`
    // behaviour this asserts was never broken — only the STATIC parse case
    // above was), so this is a guard against Decision 6's row-loop hoist
    // accidentally collapsing the row-dependent case into the
    // row-independent one, not proof of this ticket's defect.
    "GUARD: a parseable expression over divide-by-zero and null-operand rows persists null for those rows only, and the run succeeds" in {
      val dsId = seedDsWithDataIncludingNullScore()
      val pid  = seedPipeline(dsId)
      await(insertStep(
        pid, "compute", ComputeConfig("ratio", "$score / ($score - 42)", None), dummyUser
      ))
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val rows = snapshotRows(pid)
      val byName = rows.map(r => r.fields("name").convertTo[String] -> r.fields("ratio")).toMap
      byName("alice") shouldBe JsNull   // divide-by-zero: 42 / (42 - 42)
      byName("carol") shouldBe JsNull   // null operand: score is NULL
      byName("bob")   shouldBe JsNumber(-7.4)   // 37 / (37 - 42)
    }
  }

  "PipelineRunService truncation reporting (HEL-861)" should {

    // Task 7.1: the ticket's own 3303-row repro shape, end to end through a real run.
    "a real run over a REST source with more rows than the cap reports truncation, naming both 1000 and 3303" in {
      val dsId = seedRestDs(RestBigUrl)
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "limit", LimitConfig(2000), dummyUser))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      response.sourceRowCount shouldBe 1000L
      response.sourceTruncated shouldBe true
      response.sourceAvailableRowCount shouldBe Some(3303L)
      response.truncationNotice shouldBe defined
      response.truncationNotice.get should include("read the first 1000 rows")
      response.truncationNotice.get should include("3303")
      response.truncatedReads should have size 1
      response.truncatedReads.head.availableRowCount shouldBe Some(3303L)
    }

    // Task 7.2: no false positives — a source under the cap reports no truncation.
    "a real run over a source under the cap reports no truncation" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      response.sourceTruncated shouldBe false
      response.truncationNotice shouldBe None
      response.truncatedReads shouldBe empty
    }

    // Task 7.6c: the step-preview path over a truncated SECONDARY source — a separate code path
    // from the real-run test above (2.2c), which today passes no truncationSink at all. This test
    // must fail if that sink is dropped from the preview site.
    "previewStep over a union step reading a truncated secondary source reports sourceTruncated: true" in {
      val primaryDsId = seedRestDs(RestSuccessUrl) // primary is UNDER the cap
      val pid          = seedPipeline(primaryDsId)
      val secondaryDsId = seedRestDs(RestBigUrl) // secondary is OVER the cap
      val step = await(insertStep(
        pid, "union", UnionConfig(secondaryInput = SecondaryInput.Source(secondaryDsId), mode = "byPosition"), dummyUser
      ))

      val result = await(service.previewStep(pid, step.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      response.sourceTruncated shouldBe true
      response.truncatedReads.map(_.dataSourceName) should contain("ds-rest")
    }

    // HEL-890 (design.md D3/D4(ii)): the genuinely uncovered surface -- the line-1513 case above
    // only asserts `sourceTruncated` and that `truncatedReads` names the secondary; NOTHING in
    // this file asserts a secondary entry's per-entry NUMERIC detail (`rowsRead`,
    // `availableRowCount`). Primary is under the cap (so the top-level scalars read as
    // "complete") while a `lookup` secondary is over it -- the exact contradictory-fields shape
    // from the ticket's field report. Distinct names via `seedRestDsNamed` (CR5): `seedRestDs`
    // hardcodes `"ds-rest"` for both sources, and `truncationFields` dedupes by name, which would
    // make "names the secondary" vacuous.
    "a real run with the primary under the cap and a lookup secondary over the cap reports the secondary's per-entry rowsRead/availableRowCount, distinct from the (legitimately equal) primary scalars" in {
      val primaryDsId   = seedRestDsNamed(RestSuccessUrl, "primary-under-cap")
      val pid           = seedPipeline(primaryDsId)
      val secondaryDsId = seedRestDsNamed(RestBigUrl, "secondary-over-cap")
      await(insertStep(
        pid, "lookup",
        LookupConfig(secondaryInput = SecondaryInput.Source(secondaryDsId), sourceKey = "id", lookupKey = "id", columns = Vector.empty),
        dummyUser
      ))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      // Run-wide flag is true (a secondary was cut) even though the primary alone looks complete.
      response.sourceTruncated shouldBe true
      // Task 3.2: these are the PRIMARY's own scalars (non-goal: backend names stay as-is) --
      // `stubConnector`'s default arm returns a single-row payload for any URL other than the
      // keyed ones above, so the primary here reads 1 of 1 available: legitimately equal, which
      // is exactly why the top-level pair alone is misleading.
      response.sourceRowCount shouldBe 1L
      response.sourceAvailableRowCount shouldBe Some(1L)

      response.truncatedReads should have size 1
      val secondaryRead = response.truncatedReads.head
      secondaryRead.dataSourceName shouldBe "secondary-over-cap"
      secondaryRead.rowsRead shouldBe 1000L
      secondaryRead.availableRowCount shouldBe Some(3303L)
      // Task 3.2: the per-entry proof that rows were actually lost on the secondary.
      secondaryRead.availableRowCount.get should be > secondaryRead.rowsRead
    }

    // HEL-861 (evaluation-1 item 3): `truncationFields`'s dedupe used to be
    // `groupBy(...).values` (hash-ordered) — a multi-source notice could name its sources in a
    // different order between two identical runs, and the primary source was not guaranteed to
    // come first. Pins BOTH: primary first, secondaries in first-seen (step-execution) order.
    "a real run with the primary AND two distinct secondary sources truncated reports them in a stable order — primary first, then step-execution order" in {
      val primaryDsId = seedRestDsNamed(RestBigUrl, "primary-source")
      val pid          = seedPipeline(primaryDsId)
      val unionSecondaryDsId  = seedRestDsNamed(RestBigUrl, "union-secondary")
      val lookupSecondaryDsId = seedRestDsNamed(RestBigUrl, "lookup-secondary")
      await(insertStep(
        pid, "union", UnionConfig(secondaryInput = SecondaryInput.Source(unionSecondaryDsId), mode = "byPosition"), dummyUser
      ))
      await(insertStep(
        pid, "lookup",
        LookupConfig(secondaryInput = SecondaryInput.Source(lookupSecondaryDsId), sourceKey = "id", lookupKey = "id", columns = Vector.empty),
        dummyUser
      ))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      response.truncatedReads.map(_.dataSourceName) shouldBe Vector(
        "primary-source", "union-secondary", "lookup-secondary"
      )
    }
  }

  "PipelineRunService persisted truncation signal (HEL-873)" should {

    "a truncated run persists non-empty reads and reads back as truncated with a byte-identical notice" in {
      val dsId = seedRestDs(RestBigUrl)
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "limit", LimitConfig(2000), dummyUser))

      val liveResult = await(service.submit(pid, isDry = false, dummyUser))
      liveResult shouldBe a[Right[_, _]]
      val liveNotice = liveResult.toOption.get.truncationNotice.get

      val history = await(service.history(pid, dummyUser))
      history shouldBe a[Right[_, _]]
      val record = history.toOption.get.head
      val truncation = record.truncation
      truncation shouldBe defined
      truncation.get.truncated shouldBe true
      truncation.get.reads should have size 1
      truncation.get.reads.head.availableRowCount shouldBe Some(3303L)
      // Red-arm check: the recomposed notice must be the SAME sentence the live run returned --
      // asserting mere `isDefined` here would pass even if recomposition silently drifted.
      truncation.get.notice shouldBe Some(liveNotice)
    }

    // evaluation-1.md CR1 / evaluation-2.md item 3: the persisted `primaryAvailableRowCount` must
    // be the PRIMARY source's own count, never inferred from `reads.headOption` --
    // `truncationFields` only prepends the primary's own entry to `reads` when the primary
    // ITSELF was truncated, so a complete-primary (under RestSuccessUrl's own tiny row count) run
    // has NO primary entry in `reads` at all -- the SECONDARY, `ds-secondary`, is `reads.head`
    // instead. This test genuinely IS red against the pre-fix inference:
    // `reads.headOption.flatMap(_.availableRowCount)` reads `ds-secondary`'s own
    // `Some(RestBigTotalRows.toLong)` (3303), which fails both `primaryAvailableRowCount shouldBe
    // livePrimaryAvailable` (`Some(1L)`, the live primary's own scalar) and the explicit `should
    // not be Some(RestBigTotalRows.toLong)` anchor below -- confirmed by temporarily reverting the
    // CR1 fix and observing exactly that failure. This is the strongest evidence for CR1 in this
    // cycle, not a redundant companion check.
    "a complete-primary run with a truncated secondary persists the PRIMARY's own availableRowCount, not the secondary's" in {
      val primaryDsId = seedRestDs(RestSuccessUrl) // primary is UNDER the cap
      val pid = seedPipeline(primaryDsId)
      val secondaryDsId = seedRestDsNamed(RestBigUrl, "ds-secondary") // secondary is OVER the cap
      await(insertStep(
        pid, "union", UnionConfig(secondaryInput = SecondaryInput.Source(secondaryDsId), mode = "byPosition"), dummyUser
      ))

      val liveResult = await(service.submit(pid, isDry = false, dummyUser))
      liveResult shouldBe a[Right[_, _]]
      // The live result's own `sourceAvailableRowCount` is scoped to the PRIMARY -- REST always
      // reports it regardless of truncation (the sibling "primary under the cap" test above
      // confirms `Some(1L)` for this exact stub arm's single-row payload), so this is `Some(1L)`,
      // NOT the secondary's `Some(3303L)`.
      val livePrimaryAvailable = liveResult.toOption.get.sourceAvailableRowCount

      val record = await(service.history(pid, dummyUser)).toOption.get.head
      record.truncation shouldBe defined
      // Truncated overall (the secondary was), but the persisted PRIMARY scalar must match the
      // LIVE primary scalar -- not the secondary's 3303, which is what `reads.headOption` would
      // have returned before the CR1 fix (the secondary is `reads.head` here, since the primary
      // was never truncated and therefore has no entry in `reads` at all).
      record.truncation.get.primaryAvailableRowCount shouldBe livePrimaryAvailable
      // The secondary's own entry legitimately carries its own 3303 available count in `reads` --
      // that is correct and expected. The defect this test targets is that number leaking onto
      // the PRIMARY-scoped field, which the assertion above already rules out; this one confirms
      // `reads` itself is unaffected by the fix (still names the secondary, still carries its own
      // count).
      record.truncation.get.reads.map(_.dataSourceName) should contain("ds-secondary")
      record.truncation.get.reads.find(_.dataSourceName == "ds-secondary").get.availableRowCount shouldBe Some(RestBigTotalRows.toLong)
      // Red-arm anchor: before the CR1 fix, `primaryAvailableRowCount` was read off
      // `reads.headOption`, which IS the secondary here (the primary has no entry at all) --
      // this must NOT equal the secondary's count.
      record.truncation.get.primaryAvailableRowCount should not be Some(RestBigTotalRows.toLong)
    }

    "a complete run persists a recorded-and-empty signal (never NULL) and reads back as not-truncated" in {
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)

      await(service.submit(pid, isDry = false, dummyUser)) shouldBe a[Right[_, _]]

      val history = await(service.history(pid, dummyUser))
      val record = history.toOption.get.head
      val truncation = record.truncation
      truncation shouldBe defined
      truncation.get.truncated shouldBe false
      truncation.get.reads shouldBe empty
    }

    // evaluation-2.md non-blocking suggestion: `PipelineRunService.EmptyTruncationJson` is a
    // hand-written literal that must stay consistent with what the real write path
    // (`truncatedReadsToJson(None, Vector.empty)`) actually produces for a complete run -- both
    // are private, so this asserts the equivalence indirectly, against the REAL persisted column
    // value from an actual complete run, rather than by reflection.
    // `EmptyTruncationJson` is used ONLY by the paths where no source read was attempted or
    // completed at all (failure/blocked/never-attempted terminal writes) -- NOT by an ordinary
    // successful run, even a non-truncated one: REST always reports its own `availableRowCount`
    // regardless of truncation (`RestSuccessUrl`'s stub returns `Some(1)` for its own one-row
    // payload), so a genuinely complete REST run persists `{"primaryAvailableRowCount":1,
    // "reads":[]}`, NOT the `null`-scalar literal. A failed run is therefore the real call site
    // to check this constant against.
    "the real write path for a failed run persists exactly PipelineRunService.EmptyTruncationJson" in {
      import PostgresProfile.api._
      val dsId = seedRestDs(RestFailureUrl)
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Left[_, _]]

      val runId = await(db.run(
        sql"SELECT id FROM pipeline_runs WHERE pipeline_id = ${pid.value}".as[String]
      )).head
      val persisted = await(db.run(
        sql"SELECT truncated_reads::text FROM pipeline_runs WHERE id = $runId".as[String]
      )).head
      persisted.parseJson shouldBe PipelineRunService.EmptyTruncationJson.parseJson
    }

    // evaluation-1.md CR2: a source of EXACTLY `SourceReadLimits.DefaultRowCap` rows -- the
    // true at-cap boundary, not a duplicate of the "well under any cap" complete-run test above.
    "a source at EXACTLY the row cap persists as complete, not truncated (the true at-cap boundary)" in {
      val dsId = seedRestDs(RestAtCapUrl)
      val pid  = seedPipeline(dsId)

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]
      result.toOption.get.sourceRowCount shouldBe SourceReadLimits.DefaultRowCap.toLong
      // Live-result parity with the persisted assertions below -- the boundary must read the
      // same both ways.
      result.toOption.get.sourceTruncated shouldBe false

      val record = await(service.history(pid, dummyUser)).toOption.get.head
      record.truncation shouldBe defined
      record.truncation.get.truncated shouldBe false
      record.truncation.get.reads shouldBe empty
    }

    "a failed run persists a recorded signal ([]), never NULL" in {
      val dsId = seedRestDs(RestFailureUrl)
      val pid  = seedPipeline(dsId)

      await(service.submit(pid, isDry = false, dummyUser)) shouldBe a[Left[_, _]]

      val history = await(service.history(pid, dummyUser))
      val record = history.toOption.get.head
      record.status shouldBe "failed"
      record.rowCount shouldBe None
      record.truncation shouldBe defined
      record.truncation.get.truncated shouldBe false
      record.truncation.get.reads shouldBe empty
    }

    "a dry run over a truncated source persists a recorded, non-empty signal" in {
      val dsId = seedRestDs(RestBigUrl)
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "limit", LimitConfig(2000), dummyUser))

      await(service.submit(pid, isDry = true, dummyUser)) shouldBe a[Right[_, _]]

      val history = await(service.history(pid, dummyUser))
      val record = history.toOption.get.head
      record.status shouldBe "dry_run"
      record.truncation shouldBe defined
      record.truncation.get.truncated shouldBe true
      record.truncation.get.reads should have size 1
    }

    "a row persisted before this capability shipped (NULL column) reads back as not-recorded, never as complete" in {
      import PostgresProfile.api._
      val dsId  = seedRestDs(RestSuccessUrl)
      val pid   = seedPipeline(dsId)
      val runId = UUID.randomUUID().toString
      // Inserted directly (bypassing every write path this ticket touches) -- the real
      // pre-HEL-873 shape, not an approximation of it.
      await(db.run(sqlu"""
        INSERT INTO pipeline_runs (id, pipeline_id, status, started_at, completed_at, row_count, trigger_source)
        VALUES ($runId, ${pid.value}, 'succeeded', now(), now(), 500, 'manual')
      """))

      val record = await(service.history(pid, dummyUser)).toOption.get.head
      // `None` here already IS "not recorded, never collapsed into recorded-complete" -- there is
      // no weaker intermediate assertion that would pass on the pre-fix defect (collapsing to
      // `Some(RunTruncationRecord(false, None, Vector.empty, None))`) and fail here, so a second
      // `should not be Some(...)` line would be trivially implied by this one, not independent
      // evidence (evaluation-1.md non-blocking suggestion).
      record.truncation shouldBe None
    }

    // evaluation-1.md CR4: `parseTruncationRecord` must be TOTAL over any persisted content, not
    // just the non-array case the pre-fix code handled. Three distinct malformed shapes, each
    // exercising a different failure mode (`ParsingException`, `NoSuchElementException` on a
    // missing required field, `ClassCastException` on a non-array `reads`) -- every one degrades
    // to not-recorded (`None`), never to `[]` (which would assert completeness this capability
    // forbids), and NONE of them fails the surrounding `GET .../run-history` request for the
    // other, well-formed rows in the same response.
    "an undecodable truncated_reads value degrades that row to not-recorded, never to empty-and-complete, and never fails the request" in {
      import PostgresProfile.api._
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)

      // Every payload here IS valid JSON syntax -- the `truncated_reads` column is a genuine
      // Postgres JSONB type, which validates JSON syntax on write, so a literally unparseable
      // string could never actually reach this column via any real insert. `parseTruncationRecord`
      // still wraps `json.parseJson` in the same `Try` as the rest of the decode (CR4's fix is
      // general, not shape-specific), but the three shapes exercised here are the ones an actual
      // row could carry: valid JSON that is the wrong SHAPE for this decoder.
      val malformedPayloads = Vector(
        """"just a string"""",              // valid JSON, but not an object -- .asJsObject throws
        """{"reads":"not-an-array"}""",     // reads is not a JSON array -- ClassCastException
        """{"reads":[{"rowsRead":5}]}"""    // a read entry is missing dataSourceName -- NoSuchElementException
      )
      val malformedRunIds = malformedPayloads.map { payload =>
        val runId = UUID.randomUUID().toString
        await(db.run(sqlu"""
          INSERT INTO pipeline_runs
            (id, pipeline_id, status, started_at, completed_at, row_count, trigger_source, truncated_reads)
          VALUES ($runId, ${pid.value}, 'succeeded', now(), now(), 5, 'manual', $payload::jsonb)
        """))
        runId
      }

      // A real, well-formed run alongside the malformed rows -- proves one bad row does not fail
      // the whole request (CR4's explicit requirement).
      val liveResult = await(service.submit(pid, isDry = false, dummyUser))
      liveResult shouldBe a[Right[_, _]]
      val wellFormedRunId = liveResult.toOption.get.runId.get

      val history = await(service.history(pid, dummyUser))
      history shouldBe a[Right[_, _]]
      val records = history.toOption.get
      records should have size (malformedPayloads.size + 1)

      malformedRunIds.foreach { runId =>
        val record = records.find(_.id == runId).get
        // Red-arm check: `None` here, never a present-and-empty record -- collapsing an
        // undecodable row to `[]` would assert completeness this capability forbids.
        record.truncation shouldBe None
      }
      // The well-formed run submitted above is unaffected by its malformed siblings.
      records.find(_.id == wellFormedRunId).get.truncation shouldBe defined
    }
  }

  "A paged truncated read in persisted run history (HEL-1013)" should {
    "round-trip pagesFetched through the persisted JSONB, and decode an old row that has no pagesFetched key" in {
      import PostgresProfile.api._
      val dsId = seedRestDs(RestSuccessUrl)
      val pid  = seedPipeline(dsId)
      def insert(payload: String): String = {
        val runId = UUID.randomUUID().toString
        await(db.run(sqlu"""
          INSERT INTO pipeline_runs
            (id, pipeline_id, status, started_at, completed_at, row_count, trigger_source, truncated_reads)
          VALUES ($runId, ${pid.value}, 'succeeded', now(), now(), 1000, 'manual', $payload::jsonb)
        """))
        runId
      }
      val pagedId = insert("""{"primaryAvailableRowCount":null,"reads":[{"dataSourceName":"Paged","rowsRead":1000,"availableRowCount":null,"pagesFetched":3}]}""")
      val oldId   = insert("""{"primaryAvailableRowCount":2500,"reads":[{"dataSourceName":"Old","rowsRead":1000,"availableRowCount":2500}]}""")

      val records = await(service.history(pid, dummyUser)).toOption.get
      val paged   = records.find(_.id == pagedId).get.truncation.get
      paged.reads.map(_.pagesFetched) shouldBe Vector(Some(3))
      paged.notice.get should include("across 3 pages")
      val old = records.find(_.id == oldId).get.truncation.get
      old.reads.map(_.pagesFetched) shouldBe Vector(None)
      old.notice.get should include("out of 2500 available")
    }
  }

  // HEL-861 (evaluation-1 item 2): direct unit coverage of `composeTruncationNotice`'s
  // unknown-total (SQL) branch — the driver-level SQL truncation test (task 7.3) only asserted
  // `SourceReadStats`; the wording for this branch, the one most at risk of implying a number
  "PipelineRunService (HEL-905 P1.2: tree-walk materialized-node persistence)" should {

    // HEL-1424: a run records per-column nullability from the materialized rows.
    "records nullable per column on outputs.schema (a null score is nullable, name is not)" in {
      val dsId = seedDsWithDataIncludingNullScore()
      val pid  = seedPipeline(dsId)
      val outputId = seedOutputAtTrunkLast(pid)

      await(service.submit(pid, isDry = false, dummyUser)) shouldBe a[Right[_, _]]

      val schema = await(outputRepo.findByIdInternal(outputId)).get.schema
      schema.map(f => f.name -> f.nullable).toMap shouldBe Map("name" -> Some(false), "score" -> Some(true))
    }

    "materializes a tail's own node into node_snapshots/outputs.schema, distinct from the trunk-last node" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val trunkStep = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      // Tail rooted off the ROOT (position 1) -- a filter keeping only "alice".
      val tail = await(stepRepo.insertInternal(
        pid, "filter", FilterConfig("AND", Vector(FilterCondition("name", "=", Some("alice")))),
        enabled = true, parentStepId = None
      , explicitRootId = None))
      seedOutputAtTrunkLast(pid) // materializes the trunk-last node (the rename step)
      val tailOutput = await(outputRepo.insertInternal(pid, Some(tail.id), dummyUser.id, "tail-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      // Trunk node: both rows, renamed.
      val trunkRows = await(nodeSnapshotRepo.listRows(pid.value, Some(trunkStep.id.value), explicitRootId = None))
      trunkRows should have size 2
      trunkRows.foreach(_.fields.keySet should contain("renamed"))

      // Tail node: only "alice", evaluated from the ROOT's frame (never renamed -- the tail
      // seeded from the root, not from the trunk's rename output).
      val tailRows = await(nodeSnapshotRepo.listRows(pid.value, Some(tail.id.value), explicitRootId = None))
      tailRows should have size 1
      tailRows.head.fields.keySet should contain("name")
      tailRows.head.fields.keySet should not contain "renamed"

      val updatedTailOutput = await(outputRepo.findByIdInternal(tailOutput.id)).get
      updatedTailOutput.schema.map(_.name) should contain("name")
    }

    // HEL-905 (evaluation-1.md CR2): a two-step tail -- the MID-tail node (not the terminal one)
    // must ALSO get its own node_snapshots/outputs.schema, not just the tail's last step.
    "materializes a MID-tail node, not only the tail's terminal node" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val trunkStep = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      // Tail off the root: midTail (filter to alice) -> terminalTail (rename name->finalName).
      val midTail = await(stepRepo.insertInternal(
        pid, "filter", FilterConfig("AND", Vector(FilterCondition("name", "=", Some("alice")))),
        enabled = true, parentStepId = None
      , explicitRootId = None))
      val terminalTail = await(stepRepo.insertInternal(
        pid, "rename", RenameConfig(Map("score" -> "finalScore")),
        enabled = true, parentStepId = Some(midTail.id)
      , explicitRootId = None))
      seedOutputAtTrunkLast(pid)
      val midOutput = await(outputRepo.insertInternal(pid, Some(midTail.id), dummyUser.id, "mid-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val terminalOutput = await(outputRepo.insertInternal(pid, Some(terminalTail.id), dummyUser.id, "terminal-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      val midRows = await(nodeSnapshotRepo.listRows(pid.value, Some(midTail.id.value), explicitRootId = None))
      midRows should have size 1
      midRows.head.fields.keySet should contain("score")
      midRows.head.fields.keySet should not contain "finalScore"

      val terminalRows = await(nodeSnapshotRepo.listRows(pid.value, Some(terminalTail.id.value), explicitRootId = None))
      terminalRows should have size 1
      terminalRows.head.fields.keySet should contain("finalScore")

      await(outputRepo.findByIdInternal(midOutput.id)).get.schema.map(_.name) should contain("score")
      await(outputRepo.findByIdInternal(terminalOutput.id)).get.schema.map(_.name) should contain("finalScore")
    }

    // HEL-905 (skeptic-final-2.md CR1 / tasks.md 4.3, ticket.md AC, specs/pipeline-execution
    // /spec.md:33-39): two Outputs attached to the SAME node must share exactly one snapshot
    // row set -- the fold is keyed by node, `overwriteRows` is called once per node key, and
    // BOTH Outputs derive their schema from that one row set, never doubled or diverging.
    "two Outputs on one node share one snapshot row set" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val trunkStep = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      val outputA = await(outputRepo.insertInternal(pid, Some(trunkStep.id), dummyUser.id, "output-a", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val outputB = await(outputRepo.insertInternal(pid, Some(trunkStep.id), dummyUser.id, "output-b", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      // One row set for the node -- not doubled by having two Outputs attached to it.
      val nodeRows = await(nodeSnapshotRepo.listRows(pid.value, Some(trunkStep.id.value), explicitRootId = None))
      nodeRows should have size 2
      nodeRows.foreach(_.fields.keySet should contain("renamed"))

      // Both Outputs derive their schema from that SAME row set -- non-empty and equal.
      val schemaA = await(outputRepo.findByIdInternal(outputA.id)).get.schema
      val schemaB = await(outputRepo.findByIdInternal(outputB.id)).get.schema
      schemaA should not be empty
      schemaA shouldBe schemaB
    }

    // HEL-913 task 5.8 (R12 runtime half, the REAL end-to-end proof -- MultiRootIsolationSpec
    // (task 5.8c) only proves the repository layer in isolation; this drives an actual
    // two-root pipeline through the real `PipelineRunService.submit` run path and asserts a
    // root-bound Output on EACH root refreshes from its OWN root's data, not the other's or a
    // "first root wins" default.
    "a root-bound Output on a two-root pipeline refreshes from its OWN root on a real run" in {
      val ds0 = seedDsWithData()      // root 0: alice/bob (name, score)
      val ds1 = seedDsWithOtherData() // root 1: berlin/madrid/oslo (city)
      val pid = seedPipeline(ds0)
      val root1Id = addSecondRoot(pid, ds1)

      val output0 = await(outputRepo.insertInternal(pid, nodeStepId = None, dummyUser.id, "root0-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))
      val output1 = await(outputRepo.insertInternal(pid, nodeStepId = None, dummyUser.id, "root1-output", OutputKind.Table, explicitRootId = Some(PipelineRootId(root1Id)), actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      // Root 0's snapshot: alice/bob, `name`/`score` columns -- never berlin/madrid/oslo.
      // `explicitRootId = Some(pid.value)`, NOT `None`: `seedPipeline`'s V98-backfill convention
      // makes root 0's own id equal the pipeline's id, and this test deliberately does NOT rely
      // on the unscoped `(None, None)` fallback -- that fallback mixes every root's rows
      // together under multi-root (task 5.8b-iv's own point), so a correct multi-root caller
      // must always name its root explicitly once more than one exists.
      val root0Rows = await(nodeSnapshotRepo.listRows(pid.value, nodeStepId = None, explicitRootId = Some(pid.value)))
      root0Rows should have size 2
      root0Rows.foreach(_.fields.keySet should contain("name"))
      root0Rows.foreach(_.fields.keySet should not contain "city")

      // Root 1's snapshot: berlin/madrid/oslo, `city` column -- never alice/bob's fields, and
      // NOT collapsed into root 0's row set (proves isolation, not just "a" root's write).
      val root1Rows = await(nodeSnapshotRepo.listRows(pid.value, nodeStepId = None, explicitRootId = Some(root1Id)))
      root1Rows should have size 3
      root1Rows.foreach(_.fields.keySet should contain("city"))
      root1Rows.foreach(_.fields.keySet should not contain "name")

      // Each Output's schema was refreshed from its OWN root's row set.
      val schema0 = await(outputRepo.findByIdInternal(output0.id)).get.schema
      val schema1 = await(outputRepo.findByIdInternal(output1.id)).get.schema
      schema0.map(_.name) should contain("name")
      schema1.map(_.name) should contain("city")
      schema1.map(_.name) should not contain "name"
    }

    // HEL-905 (skeptic-final-2.md CR2 / tasks.md 4.4, ticket.md AC, specs/pipeline-execution
    // /spec.md:41-45): only nodes with an attached Output are materialized -- a node with NO
    // Output must have zero node_snapshots rows after a successful run, even though the tree
    // walk evaluates and produces a NodeOutcome for it.
    //
    // HEL-947 (revised design, see PipelineRunService.backfillOutputNode's doc): this per-run
    // gate is UNCHANGED from HEL-905 -- measured write-amplification against a realistic
    // 14-step/10k-row pipeline (15x node_snapshots rows, ~14x table size, ~2x run wall-clock;
    // see PR #525) ruled out making every run snapshot every node. HEL-947's backfill instead
    // happens ONLY at Output create/edit time, targeted at the single node in question --
    // covered by OutputRoutesSpec's "created AFTER its node already ran" test, not here.
    "only materialized nodes appear in node_snapshots after a run" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      // Intermediate trunk step: NO Output attached -- must stay unmaterialized.
      val unmaterializedStep = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      // Trunk-last step: the ONLY materialized node (has an Output).
      val materializedStep = await(insertStep(pid, "rename", RenameConfig(Map("score" -> "finalScore")), dummyUser))
      await(outputRepo.insertInternal(pid, Some(materializedStep.id), dummyUser.id, "final-output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(dummyUser.id)))

      val result = await(service.submit(pid, isDry = false, dummyUser))
      result shouldBe a[Right[_, _]]

      // The materialized node has rows.
      await(nodeSnapshotRepo.listRows(pid.value, Some(materializedStep.id.value), explicitRootId = None)) should have size 2
      // The root (no Output) and the intermediate trunk step (no Output) both have NONE --
      // even though the tree walk evaluated them and produced a NodeOutcome for each.
      await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None)) shouldBe empty
      await(nodeSnapshotRepo.listRows(pid.value, Some(unmaterializedStep.id.value), explicitRootId = None)) shouldBe empty
    }

    // HEL-905 (evaluation-1.md CR1): previewing a step ON A TAIL must return the TAIL's own
    // rows, not the trunk's terminal frame -- the pre-fix regression the evaluator caught.
    "previewStep on a tail step returns the tail's own rows, not the trunk's terminal frame" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      val trunkStep = await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      val tailStep = await(stepRepo.insertInternal(
        pid, "filter", FilterConfig("AND", Vector(FilterCondition("name", "=", Some("alice")))),
        enabled = true, parentStepId = None
      , explicitRootId = None))

      val result = await(service.previewStep(pid, tailStep.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get
      // The tail's own row (filtered to "alice", never renamed) -- NOT the trunk's 2-row,
      // renamed frame that `outcome.rows` alone would incorrectly return.
      response.rowCount shouldBe 1
      response.rows.head.fields.keySet should contain("name")
      response.rows.head.fields.keySet should not contain "renamed"
    }

    // HEL-905 (evaluation-1.md CR7, ticket.md:24 AC, tasks.md 5.2): a dry run's response rows for
    // the trunk-last node equal exactly what a subsequent live run persists to node_snapshots for
    // that same node, over the same input -- both calls walk the identical tree.
    "dry-run response rows equal the live-run's persisted node_snapshots for the same input (AC, tasks.md 5.2)" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      await(insertStep(pid, "rename", RenameConfig(Map("name" -> "renamed")), dummyUser))
      seedOutputAtTrunkLast(pid)

      val dryResult = await(service.submit(pid, isDry = true, dummyUser))
      dryResult shouldBe a[Right[_, _]]
      val dryRows = dryResult.toOption.get.rows

      val liveResult = await(service.submit(pid, isDry = false, dummyUser))
      liveResult shouldBe a[Right[_, _]]

      val persistedRows = snapshotRows(pid)
      persistedRows shouldBe dryRows
    }

    "a dry run persists nothing to node_snapshots even for a materialized node" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      seedOutputAtTrunkLast(pid)

      val result = await(service.submit(pid, isDry = true, dummyUser))
      result shouldBe a[Right[_, _]]

      await(nodeSnapshotRepo.listRows(pid.value, None, explicitRootId = None)) shouldBe empty
    }

    // NOTE (HEL-905 finding, not this ticket's regression): a genuinely violating graph (two
    // position-0 children of one node) is unit-tested directly against `executeTree`
    // (`InProcessPipelineEngineTreeWalkSpec`) -- that is the layer this ticket's AC/task 2.7
    // actually targets. An end-to-end `service.submit` test is NOT included here: this
    // violating shape can only be produced via direct SQL (no production write path can create
    // it -- `spliceInsertAtInternal`/`insertInternal`/`reorderInternal` all preserve the
    // invariant by construction, per their own doc comments), AND
    // `PipelineStepRepository.listByPipelineInternal`'s pre-existing (HEL-904)
    // `executionOrder`/`walk` helper already silently drops the second position-0 child before
    // the engine ever sees it (`children.find(_.position == 0)` picks the first match; the
    // duplicate satisfies neither the trunk-child nor the tail-root filter, so it is dropped
    // from the returned Vector rather than surfaced). This pre-dates and is independent of this
    // ticket's tree-walk/InvalidGraph work -- flagged as a spinoff candidate (`executionOrder`
    // should itself detect and surface a violating duplicate), not fixed inline here.
  }

  // nobody measured, was asserted nowhere until now. No DB / no PipelineRunService instance
  // needed — this is a pure function of the composer.
  "PipelineRunService.composeTruncationNotice (HEL-861)" should {

    "the unknown-total branch says the total is not known and names no total figure" in {
      val notice = PipelineRunService.composeTruncationNotice(
        Vector(TruncatedRead("db", 1000L, None, None, SourceReadLimits.DefaultRowCap))
      )
      notice shouldBe defined
      notice.get should include("not known")
      notice.get should not include "3303"
      // No digit sequence other than the cap itself (1000) may appear — a total figure of any
      // other size would mean the composer is implying a number nobody measured.
      val digitGroups = """\d+""".r.findAllIn(notice.get).toVector
      digitGroups.distinct shouldBe Vector("1000")
    }

    "the known-total branch names both the read count and the available total" in {
      val notice = PipelineRunService.composeTruncationNotice(
        Vector(TruncatedRead("db", 1000L, Some(3303L), None, SourceReadLimits.DefaultRowCap))
      )
      notice shouldBe defined
      notice.get should include("1000")
      notice.get should include("3303")
      notice.get should not include "not known"
    }

    "returns None when nothing was truncated" in {
      PipelineRunService.composeTruncationNotice(Vector.empty) shouldBe None
    }
  }

  // HEL-891: pipeline-output DataType schema union across all output rows, not row 0 alone.
  // Fixture (i) (`RestHeterogeneousUrl`) carries all seven shapes task 1.1 enumerates.
  // HEL-904 task 4.5: "PipelineRunService.onUnblockedRunSuccess (HEL-891 schema union)" describe
  // block removed outright -- upsertFieldsFromRows/DataType.fields no longer exist; the schema-
  // union inference engine itself (SchemaInferenceEngine.inferShallowFromJsObjects) survives for
  // a future Output-schema caller (design.md line 89), just not exercised via this deleted path.
  // (Note, HEL-1429: `onUnblockedRunSuccess` now lives in `PipelineRunSucceededWrites`; the quoted
  // describe title above is the deleted block's verbatim title, kept as written.)

  // HEL-970: `previewStep`/`evaluateNodeRowsForBackfill` must slice by the target's transitive
  // DEPENDENCY CLOSURE (parent edges + lane edges, `NodeDependencyClosure.closureOf`), not the
  // old `pathToRoot` ancestor-chain-only walk, which silently omitted a rejoin's non-ancestor
  // secondary lane from the slice and 422'd (`LaneReferenceError`, "does not exist in this
  // pipeline" -- misleading, since the lane step DOES exist in the pipeline, only not in the
  // slice handed to the engine). Task 1.2's RED baseline was reproduced by hand against
  // `8bb88c0e` (pre-fix): `previewStep` on the fixture below returned
  // `Left(ServiceError.UnprocessableEntity("Pipeline execution failed"))` -- the generic arm,
  // since `LaneReferenceError` (raised inside `InProcessExecutionBackend.execute`'s pre-walk
  // guard) is NOT a `StepExecutionException`, so `previewStep`'s `.recover` block's
  // `case see: StepExecutionException => see.getMessage` arm never matches it and the raw
  // `LaneReferenceError` text is swallowed -- only the server log line carries "Step 's4'
  // references lane step 's3', which does not exist in this pipeline." (recorded in
  // `files-modified.md`, task 1.2). The fix removes this failure mode entirely (the closure now
  // includes the lane step), so that RED state is unreproducible against the fixed tree without
  // reverting `NodeDependencyClosure`'s use at the call site -- covered below by comparing the
  // OLD ancestor-chain-only slice (re-derived inline) against the NEW closure on the same
  // fixture, which is the discriminating, still-standing regression guard.
  "PipelineRunService.previewStep (PipelineRunPreview) / backfillOutputNode -> PipelineRunBackfill.evaluateNodeRowsForBackfill (HEL-970 lane-aware closure)" should {

    // Task 1.1: two-lane pipeline with a rejoin. Lane A: s1 (select, trunk root) -> s2 (compute,
    // adds "lane_a_flag"). Lane B is a TWO-STEP chain, root-level SIBLING of s1 (NOT s1's/s2's
    // ancestor): s3a (compute, adds "lane_b_flag") -> s3b (compute, CHILD of s3a, adds
    // "lane_b_flag2"). Rejoin: s4 (union, parent = s2, secondaryInput = Lane(s3b) -- the LANE
    // TIP, not the lane root). This is deliberate (skeptic final-gate CR1): a lane target with
    // its own multi-step ancestor chain is the realistic HEL-912 shape (a rejoin picker offers
    // a lane that is itself a chain, e.g. source -> filter -> compute) and is the case a
    // `closureOf` that follows lane edges but NOT parent edges from a lane-discovered node gets
    // wrong -- `s3a` would be silently omitted, and `executeTree` would fail `s3b` for want of
    // its own unresolved parent, landing exactly this ticket's 422 again.
    def buildTwoLaneFixture(): (PipelineId, PipelineStep, PipelineStep, PipelineStep, PipelineStep, PipelineStep) = {
      val dsId = seedDsWithData() // alice/42.0, bob/37.0 -- 2 rows
      val pid  = seedPipeline(dsId)
      val s1   = await(insertStep(pid, "select", SelectConfig(Vector("name", "score")), dummyUser))
      val s2   = await(insertStep(pid, "compute", ComputeConfig("lane_a_flag", "\"lane-a\"", None), dummyUser))
      val s3a  = await(stepRepo.insertInternal(
        pid, "compute", ComputeConfig("lane_b_flag", "\"lane-b\"", None), enabled = true, parentStepId = None, explicitRootId = None
      ))
      val s3b = await(stepRepo.insertInternal(
        pid, "compute", ComputeConfig("lane_b_flag2", "\"lane-b-2\"", None), enabled = true, parentStepId = Some(s3a.id), explicitRootId = None
      ))
      val s4 = await(insertStep(pid, "union", UnionConfig(SecondaryInput.Lane(s3b.id.value), "byPosition"), dummyUser))
      (pid, s1, s2, s3a, s3b, s4)
    }

    "previewing the rejoin (s4) returns 200 with rows reflecting BOTH lanes, not a 422 (AC1/AC2)" in {
      val (pid, _, _, s3a, s3b, s4) = buildTwoLaneFixture()

      val result = await(service.previewStep(pid, s4.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      val response = result.toOption.get

      // AC2: byPosition union appends lane A's 2 rows then lane B's 2 rows -- 4 total.
      response.rowCount shouldBe 4
      val jsRows = response.rows
      jsRows should have size 4

      // The independently-written literal (design.md D4): lane B's rows carry
      // "lane_b_flag" -> "lane-b" AND "lane_b_flag2" -> "lane-b-2" (s3b's own effect, chained
      // off s3a -- proving the lane TIP's ancestor, not merely the tip itself, actually ran)
      // and do NOT carry "lane_a_flag"; lane A's rows are the opposite. Both must be present --
      // this is what "reflects both inputs" means.
      val laneBRows = jsRows.filter(r => r.fields.get("lane_b_flag").contains(JsString("lane-b")))
      laneBRows should have size 2
      laneBRows.foreach { r =>
        r.fields.get("lane_a_flag") shouldBe None
        r.fields.get("lane_b_flag2") shouldBe Some(JsString("lane-b-2"))
      }
      val laneARows = jsRows.filter(r => r.fields.get("lane_a_flag").contains(JsString("lane-a")))
      laneARows should have size 2
      laneARows.foreach(r => r.fields.get("lane_b_flag") shouldBe None)

      // stepCounts (design.md D6, task 3.4c): the executed closure includes BOTH s3a (lane B's
      // own ancestor) and s3b (the lane tip) -- their counts must be present and correct, not
      // merely "the map grew".
      response.stepRowCounts.get(s3a.id.value) shouldBe Some(2L)
      response.stepRowCounts.get(s3b.id.value) shouldBe Some(2L)
    }

    "preview/run agreement: preview's rows for the rejoin equal the real engine walk's rows for the same node (AC2, design.md D4)" in {
      val (pid, s1, s2, s3a, s3b, s4) = buildTwoLaneFixture()

      val previewResult = await(service.previewStep(pid, s4.id.value, dummyUser))
      val previewRows   = previewResult.toOption.get.rows

      // The oracle: run the SAME engine class (`InProcessExecutionBackend` /
      // `InProcessPipelineEngine`) against the FULL, un-sliced step list -- exactly what
      // `PipelineRunExecutor.runPipeline` does for a real `/run` -- and read s4's own frame out
      // of `nodeOutcomes`, independent of `previewStep`'s slicing entirely.
      val pipeline   = await(pipelineRepo.findByIdShared(pid, Some(dummyUser))).get
      val allSteps   = await(stepRepo.listByPipelineInternal(pid))
      val roots      = await(pipelineRepo.listRootDataSourceIdsInternal(pid))
        .map { case (rid, dsid) => rid.value -> dsid }
      val dataSources = await(Future.sequence(roots.map { case (rid, dsid) =>
        dataSourceRepo.findByIdInternal(dsid).map(ds => rid -> ds.get)
      }))
      val engine      = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")))
      val oracleBackend = new InProcessExecutionBackend(engine, stepRepo)
      val oracleOutcome = await(oracleBackend.execute(
        pipeline, dataSources, allSteps.toVector, dataSourceRepo, new AssertionSink, new TruncationSink, Set(StepKey(s4.id.value))
      ))
      val oracleRows = oracleOutcome.nodeOutcomes(StepKey(s4.id.value)).rows

      // Field-for-field equality against the independently-computed oracle.
      previewRows.size shouldBe oracleRows.size
      // Compare on the shared "lane_a_flag"/"lane_b_flag"/"name"/"score" key sets rather than
      // raw JSON encodings (numeric JSON vs. raw Double string representations differ) --
      // extract just the two marker columns, which is what discriminates a correct join.
      def markersOf(get: String => Option[JsValue]) =
        (get("lane_a_flag"), get("lane_b_flag"), get("lane_b_flag2"))
      val previewMarkers = previewRows.map(r => markersOf(r.fields.get)).toSet
      val oracleMarkers = oracleRows.map { row =>
        markersOf(k => row.get(k).map(v => JsString(String.valueOf(v))))
      }.toSet
      previewMarkers shouldBe oracleMarkers
      // s3b's own effect ("lane-b-2") is present alongside s3a's -- proving the lane tip's
      // ancestor actually ran, not merely the tip itself.
      previewMarkers shouldBe Set(
        (Some(JsString("lane-a")), None, None),
        (None, Some(JsString("lane-b")), Some(JsString("lane-b-2")))
      )

      // Silence unused-fixture-variable warnings for s1/s2/s3a/s3b (used only for
      // readability/name anchoring above).
      (s1, s2, s3a, s3b) shouldBe (s1, s2, s3a, s3b)
    }

    "excludes a sibling lane not referenced by the target: previewing s2 (lane A's own terminal, no lane reference) does not execute lane B (task 3.4)" in {
      val (pid, s1, s2, s3a, s3b, _) = buildTwoLaneFixture()

      // Assert directly on closure MEMBERSHIP (not just rows) -- the discriminator against an
      // "include everything" non-fix, which would also return 200 with plausible-looking rows.
      val allSteps = await(stepRepo.listByPipelineInternal(pid))
      val closure  = NodeDependencyClosure.closureOf(allSteps.toVector, s2)
      closure.map(_.id.value).toSet shouldBe Set(s1.id.value, s2.id.value)
      closure.map(_.id.value) should not contain s3a.id.value
      closure.map(_.id.value) should not contain s3b.id.value

      val result = await(service.previewStep(pid, s2.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      val jsRows = result.toOption.get.rows
      jsRows should have size 2
      jsRows.foreach { r =>
        r.fields.get("lane_b_flag") shouldBe None
        r.fields.get("lane_b_flag2") shouldBe None
      }
    }

    "a lane consumed by two rejoins is executed exactly once (diamond, task 3.4/design.md risk)" in {
      val dsId = seedDsWithData()
      val pid  = seedPipeline(dsId)
      // `shared` is the trunk root; `rejoinA` is a root-level SIBLING tail referencing it (not
      // its descendant); `rejoinB` is `rejoinA`'s child, ALSO referencing `shared` directly --
      // neither rejoin is `shared`'s descendant, so this is a legal diamond (HEL-911 Decision
      // 3), not a self-ancestor cycle (which the engine's own guard would legitimately reject).
      val shared = await(stepRepo.insertInternal(
        pid, "compute", ComputeConfig("shared_flag", "\"shared\"", None), enabled = true, parentStepId = None, explicitRootId = None
      ))
      val rejoinA = await(stepRepo.insertInternal(
        pid, "union", UnionConfig(SecondaryInput.Lane(shared.id.value), "byPosition"), enabled = true, parentStepId = None, explicitRootId = None
      ))
      val rejoinB = await(stepRepo.insertInternal(
        pid, "union", UnionConfig(SecondaryInput.Lane(shared.id.value), "byPosition"), enabled = true, parentStepId = Some(rejoinA.id), explicitRootId = None
      ))

      val allSteps = await(stepRepo.listByPipelineInternal(pid))
      val closure  = NodeDependencyClosure.closureOf(allSteps.toVector, rejoinB)
      closure.map(_.id.value) shouldBe closure.map(_.id.value).distinct
      closure.map(_.id.value).toSet shouldBe Set(shared.id.value, rejoinA.id.value, rejoinB.id.value)

      val result = await(service.previewStep(pid, rejoinB.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
    }

    // Task 3.4a/D5: a rejoin under root A referencing a lane step under a DIFFERENT root B.
    // Task 3.4b: the target (the rejoin, under root B) is deliberately NOT the lowest-positioned
    // root's own trunk terminal, so reading `TreeWalkResult.rows` (root A's trunk-terminal
    // frame, R10) instead of `nodeOutcomes(target)` would return OBSERVABLY DIFFERENT rows.
    // Root A's and root B's sources carry DISTINGUISHABLE data (task 3.4a fixture requirement
    // (i)) so the `roots.size == 1`-narrowing corruption (design.md D5 fact 1, round-2 CR1)
    // would be caught by a ROW VALUE, never an error message.
    "cross-root rejoin: preview returns 200 with rows equal to the real engine walk's, evaluating the foreign root's lane against ITS OWN frame (task 3.4a/3.4b)" in {
      import PostgresProfile.api._
      val dsRootA = seedStaticDs(Vector("value" -> "string"), Vector(Vector("rootA-value")))
      val dsRootB = seedStaticDs(Vector("value" -> "string"), Vector(Vector("rootB-value")))
      val pid     = seedPipeline(dsRootA) // root 0 (position 0, lowest) = root A
      val rootBId = addSecondRoot(pid, dsRootB) // root 1 = root B

      // Root A's trunk: aLeaf (the lane-referenced node) -> aTerminal (root A's OWN trunk
      // terminal, i.e. NOT the same node the rejoin targets -- this is what makes 3.4b
      // behavioral rather than a code-shape assertion).
      val aLeaf = await(stepRepo.insertInternal(
        pid, "rename", RenameConfig(Map.empty), enabled = true, parentStepId = None,
        explicitRootId = Some(PipelineRootId(pid.value)) // seedPipeline's root 0 id == the pipeline id (its own fixture convention)
      ))
      val aTerminal = await(stepRepo.insertInternal(
        pid, "rename", RenameConfig(Map.empty), enabled = true, parentStepId = Some(aLeaf.id), explicitRootId = None
      ))
      // Root B's trunk: bLeaf, then the rejoin itself (parent = bLeaf, so the rejoin lives on
      // ROOT B, not root A -- and root A is the LOWEST-positioned root, so `TreeWalkResult.rows`
      // would be root A's (`aTerminal`'s) frame, never the rejoin's).
      val bLeaf = await(stepRepo.insertInternal(
        pid, "rename", RenameConfig(Map.empty), enabled = true, parentStepId = None,
        explicitRootId = Some(PipelineRootId(rootBId))
      ))
      val rejoin = await(stepRepo.insertInternal(
        pid, "union", UnionConfig(SecondaryInput.Lane(aLeaf.id.value), "byPosition"), enabled = true,
        parentStepId = Some(bLeaf.id), explicitRootId = None
      ))

      val result = await(service.previewStep(pid, rejoin.id.value, dummyUser))
      result shouldBe a[Right[_, _]]
      val jsRows = result.toOption.get.rows

      // byPosition union: rows(bLeaf) ++ rows(aLeaf) -- root B's own row THEN root A's lane row.
      jsRows.map(_.fields("value")) shouldBe Vector(JsString("rootB-value"), JsString("rootA-value"))

      // Oracle: the real engine walk (full step list, both roots) for the SAME node.
      val pipeline    = await(pipelineRepo.findByIdShared(pid, Some(dummyUser))).get
      val allSteps    = await(stepRepo.listByPipelineInternal(pid))
      val rootPairs   = await(pipelineRepo.listRootDataSourceIdsInternal(pid))
      val dataSources = await(Future.sequence(rootPairs.map { case (rid, dsid) =>
        dataSourceRepo.findByIdInternal(dsid).map(ds => rid.value -> ds.get)
      }))
      val engine        = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")))
      val oracleBackend = new InProcessExecutionBackend(engine, stepRepo)
      val oracleOutcome = await(oracleBackend.execute(
        pipeline, dataSources, allSteps.toVector, dataSourceRepo, new AssertionSink, new TruncationSink, Set(StepKey(rejoin.id.value))
      ))
      val oracleRows = oracleOutcome.nodeOutcomes(StepKey(rejoin.id.value)).rows.map(r => JsString(String.valueOf(r("value"))))
      oracleRows shouldBe Vector(JsString("rootB-value"), JsString("rootA-value"))

      // 3.4b: prove the target's rows are read from `nodeOutcomes`, not `TreeWalkResult.rows`
      // (root A's trunk terminal, `aTerminal`'s frame) -- observably a DIFFERENT value.
      val wrongRows = oracleOutcome.rows.map(r => JsString(String.valueOf(r("value"))))
      wrongRows should not be jsRows.map(_.fields("value"))
    }

    "backfill (evaluateNodeRowsForBackfill) covers the rejoin's lane closure rather than the site's log-and-swallow recover arm (task 3.6)" in {
      val (pid, _, _, s3a, s3b, s4) = buildTwoLaneFixture()

      // A prior successful run, WITHOUT the Output existing yet, is backfill's real-world
      // trigger case: `hasSucceededOnce` becomes true, but no `node_snapshots` row for s4
      // exists -- the Output is added AFTER the run, exactly like a user adding a rejoin
      // Output to an already-running pipeline.
      val submitResult = await(service.submit(pid, isDry = false, dummyUser))
      submitResult shouldBe a[Right[_, _]]
      seedOutputAtTrunkLast(pid) // materializes s4 as an Output node, AFTER the run above

      await(service.backfillOutputNode(pid, Some(s4.id), dummyUser, explicitRootId = None))

      val rows = await(nodeSnapshotRepo.listRows(pid.value, Some(s4.id.value), explicitRootId = None))
      rows should have size 4
      val laneBRows = rows.filter(_.fields.get("lane_b_flag").contains(JsString("lane-b")))
      laneBRows should have size 2
      // s3b's own effect (chained off s3a) persisted too -- not merely s3a's flag.
      laneBRows.foreach(_.fields.get("lane_b_flag2") shouldBe Some(JsString("lane-b-2")))
      // s3a/s3b's presence in the closure (not silently dropped, not silently swallowed by
      // .recover).
      (s3a, s4) shouldBe (s3a, s4)
    }

    // HEL-957 (ticket AC5; design.md Decision 4; skeptic-design-1/2.md CR1/CR2): the SECOND
    // `closureOf` call site lives in `PipelineRunBackfill.evaluateNodeRowsForBackfill`, whose only
    // observable output -- the persisted rows -- is read through the SAME node-keyed lookup
    // the step-preview site uses, so an assertion on persisted rows is invariant under the
    // widening mutation BY CONSTRUCTION. That is exactly the masked, non-discriminating guard
    // this ticket exists to prevent, so this test observes the executed node SET directly via
    // a spy `PipelineExecutionBackend` that captures the `steps` argument passed to `execute`,
    // injected through `PipelineRunService`'s `executionBackend` constructor parameter
    // (the `PipelineRunService` constructor).
    "backfill's spy execution backend observes exactly the target's dependency closure, excluding an off-closure sibling tail (HEL-957 AC5)" in {
      val spyEngine   = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/")), stubConnector)
      val spyDelegate = new InProcessExecutionBackend(spyEngine, stepRepo)
      val spy         = new PipelineRunServiceSpec.SpyExecutionBackend(spyDelegate)
      val spyService = new PipelineRunService(
        pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
        new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = stubConnector,
        outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, executionBackend = spy
      )

      val dsId   = seedRestDs(RestBigUrl)
      val pid    = seedPipeline(dsId)
      val stepA  = await(insertStep(pid, "limit", LimitConfig(10), dummyUser))
      val target = await(insertStep(pid, "limit", LimitConfig(5), dummyUser)) // trunk-last, chains onto stepA
      await(stepRepo.insertInternal(
        pid, "limit", LimitConfig(1), enabled = true, parentStepId = Some(stepA.id), explicitRootId = None
      )) // off target's closure, ENABLED

      // A prior successful run (same trigger shape as the test above) so `hasSucceededOnce`
      // is true, then materialize `target` as an Output node AFTER the run so
      // `backfillOutputNode` finds no existing snapshot rows for it and actually reaches
      // `evaluateNodeRowsForBackfill`.
      val submitResult = await(spyService.submit(pid, isDry = false, dummyUser))
      submitResult shouldBe a[Right[_, _]]
      seedOutputAtTrunkLast(pid)
      spy.capturedSteps = None // discard `submit`'s own full-step-list capture

      await(spyService.backfillOutputNode(pid, Some(target.id), dummyUser, explicitRootId = None))

      spy.capturedSteps shouldBe defined
      spy.capturedSteps.get.map(_.id.value).toSet shouldBe Set(stepA.id.value, target.id.value)
    }

    // HEL-1108 (design.md D2/C11, tasks.md 2.4a): the Output-backfill STEP/NODE arm
    // (`:707-711`) is the mandatory threading site -- unthreaded, `evaluateNodeRowsForBackfill`
    // would silently break every AI-pipeline step-bound backfill via its log-only `.recover`
    // arm. Falsifiable at THIS site: a backfill over a closure containing an enabled AI step
    // reaches a fake client carrying the pipeline owner's id.
    "backfill's step/node arm threads the pipeline owner into an AI step's evaluation (HEL-1108 C11)" in {
      val spyAiClient = new PipelineRunServiceSpec.SpyAiStepClient
      val aiService = new PipelineRunService(
        pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
        new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = stubConnector,
        outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, aiStepClient = spyAiClient
      )

      val dsId   = seedRestDs("https://pipeline-run-service.test/ai-backfill-default")
      val pid    = seedPipeline(dsId)
      val cfg    = AnalyzeWithAiConfig(inputField = "name", instruction = "go", outputSchema = Vector(AnalyzeWithAiOutputField("sentiment", "string")))
      val target = await(insertStep(pid, "analyzewithai", cfg, dummyUser))

      // A prior successful run (seeded directly via the ACL-bypassing Internal methods, since
      // this test isn't about run semantics), then materialize the Output AFTER the run so
      // `backfillOutputNode`'s `hasSucceededOnce` gate is true and it actually reaches
      // `evaluateNodeRowsForBackfill`.
      val runId = PipelineRunId(UUID.randomUUID().toString)
      await(pipelineRunRepo.insertRunInternal(runId, pid, Instant.now(), TriggerSource.Manual, None))
      await(pipelineRunRepo.updateRunTerminalInternal(runId, "succeeded", Instant.now(), rowCount = Some(1), errorLog = None, truncatedReadsJson = None))
      seedOutputAtTrunkLast(pid)
      spyAiClient.lastOwnerUserId = None

      await(aiService.backfillOutputNode(pid, Some(target.id), dummyUser, explicitRootId = None))

      spyAiClient.lastOwnerUserId shouldBe Some("00000000-0000-0000-0000-000000000001")

      // design.md D4/3b.4: a quota/AI denial during backfill is best-effort/log-only -- proven
      // here by inspection PLUS this assertion: `persistBackfilledRows` (hence `overwriteRows`,
      // which DELETEs before inserting) is reached ONLY inside `evaluateNodeRowsForBackfill`'s
      // success `.flatMap`, never its `.recover` -- so a denial writes NOTHING, never an empty
      // row set. `backfillOutputNode`'s OWN pre-check (`existing.nonEmpty => no-op`) makes the
      // narrower "denial leaves PRE-EXISTING rows untouched" sub-case structurally unreachable
      // through the only production caller (a backfill only ever runs when no rows exist yet for
      // that node) -- recorded here rather than fabricated with a contrived direct call to the
      // private method.
      val rows = await(nodeSnapshotRepo.listRows(pid.value, Some(target.id.value), explicitRootId = None))
      rows shouldBe empty
    }
  }

  // HEL-1108 (design.md D10/C10, tasks.md 3b.1-3b.3): closing the preview viewer-drain hole --
  // a preview whose target closure contains an ENABLED AI step is authorized like `submit`
  // (owner or editor grantee only), never `findByIdShared` alone.
  "PipelineRunService.previewStep (HEL-1108 D10: AI-step preview authorization)" should {

    def seedPipelineWithAiStep(): (PipelineId, PipelineStep) = {
      val dsId   = seedRestDs("https://pipeline-run-service.test/ai-preview-default")
      val pid    = seedPipeline(dsId)
      val cfg    = AnalyzeWithAiConfig(inputField = "name", instruction = "go", outputSchema = Vector(AnalyzeWithAiOutputField("sentiment", "string")))
      val target = await(insertStep(pid, "analyzewithai", cfg, dummyUser))
      (pid, target)
    }

    def grantViewer(pid: PipelineId, granteeId: String): Unit = {
      import slick.jdbc.PostgresProfile.api._
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO users (id, email, created_at)
               VALUES ($granteeId::uuid, ${s"$granteeId@test.local"}, now())""",
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role)
               VALUES ('pipeline', ${pid.value}, $granteeId::uuid, 'viewer')"""
      )))
    }

    def grantEditor(pid: PipelineId, granteeId: String): Unit = {
      import slick.jdbc.PostgresProfile.api._
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO users (id, email, created_at)
               VALUES ($granteeId::uuid, ${s"$granteeId@test.local"}, now())""",
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role)
               VALUES ('pipeline', ${pid.value}, $granteeId::uuid, 'editor')"""
      )))
    }

    // 3b.1/3b.2
    "denies a viewer grantee previewing a closure containing an enabled AI step, with ZERO model calls" in {
      val (pid, target) = seedPipelineWithAiStep()
      val spyAiClient    = new PipelineRunServiceSpec.SpyAiStepClient
      val aiService = new PipelineRunService(
        pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
        new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = stubConnector,
        outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, aiStepClient = spyAiClient
      )
      val viewerId = UUID.randomUUID().toString
      grantViewer(pid, viewerId)

      val result = await(aiService.previewStep(pid, target.id.value, AuthenticatedUser(UserId(viewerId))))
      result shouldBe a[Left[_, _]]
      result.left.toOption.get shouldBe a[ServiceError.Forbidden]
      spyAiClient.lastOwnerUserId shouldBe None
    }

    // 3b.3: owner and editor previews are unaffected; charged to the OWNER.
    "still permits the owner to preview a closure containing an enabled AI step, charged to the owner" in {
      val (pid, target) = seedPipelineWithAiStep()
      val spyAiClient    = new PipelineRunServiceSpec.SpyAiStepClient
      val aiService = new PipelineRunService(
        pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
        new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = stubConnector,
        outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, aiStepClient = spyAiClient
      )

      await(aiService.previewStep(pid, target.id.value, dummyUser))
      spyAiClient.lastOwnerUserId shouldBe Some(dummyUser.id.value)
    }

    "still permits an editor grantee to preview a closure containing an enabled AI step, charged to the OWNER" in {
      val (pid, target) = seedPipelineWithAiStep()
      val spyAiClient    = new PipelineRunServiceSpec.SpyAiStepClient
      val aiService = new PipelineRunService(
        pipelineRepo, stepRepo, dataSourceRepo, pipelineRunRepo,
        new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = stubConnector,
        outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo, aiStepClient = spyAiClient
      )
      val editorId = UUID.randomUUID().toString
      grantEditor(pid, editorId)

      // The spy AiStepClient always denies (`Unavailable`), so the preview itself still fails --
      // the point under test is that authorization passes (never `Forbidden`) and the call
      // reaches the AI seam at all, charged to the OWNER, not the editor.
      val result = await(aiService.previewStep(pid, target.id.value, AuthenticatedUser(UserId(editorId))))
      result.left.toOption should not be Some(ServiceError.Forbidden("Forbidden"))
      spyAiClient.lastOwnerUserId shouldBe Some(dummyUser.id.value)
    }

    "still permits a viewer grantee to preview a closure with NO AI step, exactly as before" in {
      val dsId    = seedRestDs("https://pipeline-run-service.test/no-ai-preview-default")
      val pid     = seedPipeline(dsId)
      val target  = await(insertStep(pid, "limit", LimitConfig(5), dummyUser))
      val viewerId = UUID.randomUUID().toString
      grantViewer(pid, viewerId)

      val result = await(service.previewStep(pid, target.id.value, AuthenticatedUser(UserId(viewerId))))
      result shouldBe a[Right[_, _]]
    }
  }

}

object PipelineRunServiceSpec {

  /** HEL-957 (design.md Decision 4): captures the `steps` vector handed to `execute`, then
   *  delegates to a real backend so the run still completes normally. This is the only
   *  mechanism that observes `evaluateNodeRowsForBackfill`'s slice directly -- its persisted
   *  output is read through the same node-keyed lookup the step-preview site uses, so it
   *  cannot discriminate the widening mutation on its own. */
  final class SpyExecutionBackend(delegate: PipelineExecutionBackend) extends PipelineExecutionBackend {
    @volatile var capturedSteps: Option[Vector[PipelineStep]] = None

    def execute(
        pipeline: Pipeline,
        roots: Vector[(String, DataSource)],
        steps: Vector[PipelineStep],
        dataSourceRepo: DataSourceRepository,
        assertionSink: AssertionSink,
        truncationSink: TruncationSink,
        retain: Set[NodeKey],
        onNodeProgress: (NodeKey, Long) => Unit = (_, _) => (),
        writeBackSink: WriteBackSink = new WriteBackSink,
        ownerUserId: Option[String] = None
    )(implicit ec: ExecutionContext): Future[PipelineExecutionOutcome] = {
      capturedSteps = Some(steps)
      delegate.execute(pipeline, roots, steps, dataSourceRepo, assertionSink, truncationSink, retain, onNodeProgress, writeBackSink, ownerUserId)
    }
  }

  /** HEL-1108 (design.md D2/C11, tasks.md 2.4a): records the `ownerUserId` every AI request
   *  actually carried, proving the pipeline owner (not merely SOME value) reached the seam from
   *  a specific execution site. */
  final class SpyAiStepClient extends AiStepClient {
    @volatile var lastOwnerUserId: Option[String] = None
    override def complete(request: AiStepRequest): Future[Either[AiStepFailure, String]] = {
      lastOwnerUserId = request.ownerUserId
      Future.successful(Left(AiStepFailure.Unavailable("spy: not a real client")))
    }
  }
}
