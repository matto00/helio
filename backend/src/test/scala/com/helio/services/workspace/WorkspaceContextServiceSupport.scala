package com.helio.services.workspace

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.dashboards.DashboardService
import com.helio.services.pipelines.PipelineService
import com.helio.services.sources.DataSourceService
import com.helio.services.workspace.WorkspaceContextService
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.domain.engine.SchemaField
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.api.http.{AccessCheckerImpl, ResourceTypeRegistry, ResourceType => AclResourceType}
import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources.{StaticColumnPayload, StaticDataSourceRequest}
import com.helio.api.protocols.workspace.WorkspaceContextResponse
import com.helio.domain._
import com.helio.domain.model._
import com.helio.testsupport.JsonSchemaValidation
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json.JsString
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and setup of [[WorkspaceContextServiceSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait WorkspaceContextServiceSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContext                   = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _

  protected var dataSourceRepo: DataSourceRepository     = _
  protected var pipelineRepo: PipelineRepository         = _
  protected var pipelineStepRepo: PipelineStepRepository = _
  protected var dashboardRepo: DashboardRepository       = _

  protected var dataSourceService: DataSourceService = _
  protected var outputRepo: OutputRepository         = _
  protected var nodeSnapshotRepo: NodeSnapshotRepository = _
  protected var pipelineService: PipelineService     = _
  protected var service: WorkspaceContextService     = _
  protected var connectorRepo: ConnectorRepository   = _
  // HEL-828: a second service instance WITH connectorRepoOpt wired -- `service` above stays
  // connectorRepoOpt = None (default), matching every pre-existing test's expectation of
  // connectors = Vector.empty; this instance is used only by the new "connectors" test group.
  protected var serviceWithConnectors: WorkspaceContextService = _

  protected val userAId = UUID.randomUUID().toString
  protected val userBId = UUID.randomUUID().toString
  protected val userEmptyId = UUID.randomUUID().toString
  protected val userA   = AuthenticatedUser(UserId(userAId))
  protected val userB   = AuthenticatedUser(UserId(userBId))
  // Dedicated to the 4.1 "empty workspace" scenario so that test's exact-zero
  // assertions never depend on running before every other test in this file
  // that creates resources for userA/userB.
  protected val userEmpty = AuthenticatedUser(UserId(userEmptyId))

  override def beforeAll(): Unit = {
    // Local (method-scoped), not a class-level field — shadows RouteTest's
    // inherited `executor` cleanly instead of competing with it (a
    // class-level `implicit val ec` is ambiguous with a trait member at the
    // same scope depth; mirrors BoundPanelRoutesSpec's identical local-scope
    // pattern).
    implicit val ec: ExecutionContext = routeEc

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
    dashboardRepo    = new DashboardRepository(ctx)

    val tmpDir = newTempDir("helio-workspace-context-spec")
    val fs     = new LocalFileSystem(tmpDir)
    dataSourceService = new DataSourceService(dataSourceRepo, fs)
    // HEL-904 task 3.12: WorkspaceContextService takes OutputRepository now (dataTypeService
    // dropped from that constructor).
    outputRepo = new OutputRepository(ctx)
    // HEL-914 task 6.6: `PipelineService.laneTree` reads ITS OWN `outputRepo` field (not
    // `WorkspaceContextService`'s) to report bound Outputs -- wired here so this fixture
    // matches `ApiRoutes`'s real construction (the required `outputRepo` at the same positional
    // slot).
    pipelineService   = new PipelineService(pipelineRepo, pipelineStepRepo, dataSourceRepo, outputRepo = outputRepo)
    nodeSnapshotRepo = new NodeSnapshotRepository(ctx)

    // Only "dashboard" is exercised by DashboardService's own AccessChecker
    // call in this fixture (mirrors BoundPanelRoutesSpec's identical carve-out).
    val registry        = new ResourceTypeRegistry(
      AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value)))
    )
    val permissionRepo   = new ResourcePermissionRepository(ctx)
    val accessChecker    = new AccessCheckerImpl(permissionRepo, registry)
    val dashboardService = new DashboardService(dashboardRepo, accessChecker, outputRepo = outputRepo)

    // HEL-904 task 3.12: WorkspaceContextService takes OutputRepository (sample rows/columnStats
    // now come from NodeSnapshotRepository, replacing DataTypeRowRepository).
    service = new WorkspaceContextService(
      dashboardService, dataSourceService, outputRepo, pipelineService,
      nodeSnapshotRepoOpt = Some(nodeSnapshotRepo),
      pipelineStepRepoOpt = Some(pipelineStepRepo)
    )
    connectorRepo = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider())))
    serviceWithConnectors = new WorkspaceContextService(
      dashboardService, dataSourceService, outputRepo, pipelineService,
      connectorRepoOpt = Some(connectorRepo),
      nodeSnapshotRepoOpt = Some(nodeSnapshotRepo),
      pipelineStepRepoOpt = Some(pipelineStepRepo)
    )

    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userAId::uuid, ${s"a-$userAId@test.local"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userBId::uuid, ${s"b-$userBId@test.local"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userEmptyId::uuid, ${s"empty-$userEmptyId@test.local"}, now())"""
    )))
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  /** A freshly-inserted, isolated user with NO resources of its own -- for any test whose
    * assertion would be corrupted by accumulated fixture state. This file's harness is a shared
    * `BeforeAndAfterAll` instance (no per-test truncation), so `userA`/`userB` accumulate every
    * OTHER test's pipelines/sources over the suite's run order; a test whose result (a byte-budget
    * decision, a query-count assertion) depends on how many EARLIER tests happened to run first is
    * wrong even when it currently passes -- not a timing workaround, a correctness bug in the test
    * itself (this is the same reasoning `userEmpty`'s own doc comment already applies to the 4.1
    * "empty workspace" scenario; this helper generalizes it for tests that need a NON-empty but
    * still fully-isolated fixture). `assemble` is owner-scoped, so `service.assemble(freshUser)`
    * over pipelines/sources created ONLY under this user is unaffected by anything the rest of the
    * suite does, in either direction. */
  protected def freshUser(): AuthenticatedUser = {
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"fresh-$id@test.local"}, now())"""))
    AuthenticatedUser(UserId(id))
  }

  // ── HEL-371 cycle-2: real JSON Schema validation (design.md/evaluation-1.md
  // change request 1/2) ───────────────────────────────────────────────────
  //
  // HEL-372 tasks.md 4.1: the schema-file-location + ajv-equivalent-validation
  // harness itself now lives in `JsonSchemaValidation` (shared test support) —
  // this spec was already past CONTRIBUTING's ~400-line guidance before this
  // ticket's new cases, so the mechanics were extracted rather than grown
  // further; only the response-specific `schemaValidationErrors` wrapper stays
  // local to this spec.

  protected val workspaceContextJsonSchema = JsonSchemaValidation.compile("workspace/workspace-context.schema.json")

  /** Real ajv-equivalent validation (networknt/json-schema-validator, JSON
   *  Schema 2020-12) of an assembled response against
   *  `schemas/workspace/workspace-context.schema.json` — not just a Scala-side
   *  round-trip deserialization, which cannot catch a schema `required` list
   *  disagreeing with spray-json's omit-`None`-fields wire behavior (the
   *  exact bug this closes; see evaluation-1.md change request 1). */
  protected def schemaValidationErrors(body: WorkspaceContextResponse): Vector[String] =
    JsonSchemaValidation.validationErrors(workspaceContextJsonSchema, workspaceContextResponseFormat.write(body).compactPrint)

  // ── Fixtures ────────────────────────────────────────────────────────────

  /** A `static` DataSource (+ its auto-created companion DataType, `sourceId`
   *  set — the source-companion / non-pipeline-output case). `tag` defaults
   *  to `None` (the common case exercised by most tests below); pass
   *  `Some(...)` to cover the tag-present wire case (schema validity 4.6b). */
  protected def createSource(
      user: AuthenticatedUser,
      name: String = s"src-${UUID.randomUUID()}",
      tag: Option[String] = None
  ): DataSource = {
    val req = StaticDataSourceRequest(
      name    = name,
      `type`  = "static",
      columns = Vector(StaticColumnPayload("value", "string")),
      rows    = Vector(Vector(JsString("x"))),
      tag     = tag
    )
    await(dataSourceService.createStatic(req, user)) match {
      case Right(ds) => ds
      case Left(err) => fail(s"createStatic failed: $err")
    }
  }

  /** Test-only shape mirroring the pre-3.5 `PipelineSummary` -- `id` and
   *  `outputId` are the only fields this spec's own assertions
   *  read. */
  protected final case class SeededPipeline(id: String, outputId: String)

  /** A Pipeline over `sourceId` (+ its freshly-inserted output DataType,
   *  `sourceId` absent — the pipeline-output / panel-bindable case).
   *
   *  HEL-904 task 3.5: `pipelineRepo.create` no longer mints a DataType at
   *  all — this helper creates the pipeline and a companion DataType
   *  separately, then wires the two together via
   *  `setOutputDataTypeIdInternalForTest` (a test-only back door), so this
   *  spec can keep exercising the still-live legacy DataType read/write
   *  paths (task 3.12 has not yet rewired them onto Outputs). */
  protected def createPipeline(
      user: AuthenticatedUser,
      sourceId: DataSourceId,
      name: String = s"pipe-${UUID.randomUUID()}",
      outputName: String = s"out-${UUID.randomUUID()}"
  ): SeededPipeline = {
    val summary = await(pipelineRepo.create(name, Vector(sourceId), user)) match {
      case Right(s)   => s
      case Left(err)  => fail(s"pipeline create failed: $err")
    }
    // HEL-904 task 2.10: the vestigial companion `data_types` row +
    // `setOutputDataTypeIdInternalForTest` wiring (kept alive since task 4.1
    // purely to satisfy `pipelines.output_data_type_id`'s FK) is removed
    // outright -- that column is dropped by this task, and this fixture step
    // had zero effect on anything `WorkspaceContextService.assemble` reads.
    // Only the real Output created below (`SeededPipeline.outputId`)
    // is ever exercised by this file's call sites.
    val createdOutput = await(outputRepo.insertInternal(PipelineId(summary.id), nodeStepId = None, user.id, outputName, OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(user.id)))
    SeededPipeline(id = summary.id, outputId = createdOutput.id.value)
  }

  protected def createDashboard(user: AuthenticatedUser, name: String = s"dash-${UUID.randomUUID()}"): Dashboard = {
    val now = Instant.now()
    val dash = Dashboard(
      id         = DashboardId(UUID.randomUUID().toString),
      name       = name,
      meta       = ResourceMeta(user.id.value, now, now),
      appearance = DashboardAppearance.Default,
      layout     = DashboardLayout.Default,
      ownerId    = user.id
    )
    await(dashboardRepo.insert(dash))
  }

  /** A freshly-created pipeline's output DataType starts with `fields =
   *  Vector.empty` (`PipelineRepository.create`) — real fields only land
   *  after a run. Sample-row tests (4.3/4.4/4.5) need a declared schema to
   *  sample against without running a real pipeline run, so this sets it
   *  directly via the owner-scoped repo update, the same op `DataTypeService.update`
   *  itself performs. */
  // HEL-904 task 3.12: `id` is now the Output's own id string (`SeededPipeline.outputId`
  // holds an Output id post-rewire, see `createPipeline`'s own doc) -- this helper's NAME is kept
  // (minimizing the diff against this file's many call sites) but its implementation now updates
  // `outputs.schema` (`Vector[SchemaField]`) instead of `data_types.fields`
  // (`Vector[DataField]`) -- `displayName` has no `SchemaField` slot and is dropped. HEL-1424: `nullable` is now
  // stored (the helper passes `Some(f.nullable)`), so these fixtures keep asserting the value they declare
  // instead of silently reading the new legacy default (`true`).
  protected def setDataTypeFields(outputIdStr: String, fields: Vector[DataField]): Unit =
    await(outputRepo.updateSchemaInternal(OutputId(outputIdStr), fields.map(f => SchemaField(f.name, f.dataType, Some(f.nullable)))))

  // ── 4.1 Empty workspace ─────────────────────────────────────────────────

}
