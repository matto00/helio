package com.helio.services.workspace

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.dashboards.DashboardService
import com.helio.services.pipelines.PipelineService
import com.helio.services.sources.DataSourceService
import com.helio.services.workspace.{WorkspaceContextService, WorkspaceSearchService}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.domain.engine.SchemaField
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.api.http.{AccessCheckerImpl, ResourceTypeRegistry, ResourceType => AclResourceType}
import com.helio.api.protocols.sources.{StaticColumnPayload, StaticDataSourceRequest}
import com.helio.domain.model._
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

/** Shared fixtures and DB lifecycle of [[WorkspaceSearchServiceSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait WorkspaceSearchServiceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _

  protected var dataSourceRepo: DataSourceRepository         = _
  protected var pipelineRepo: PipelineRepository             = _
  protected var pipelineStepRepo: PipelineStepRepository     = _
  protected var dashboardRepo: DashboardRepository           = _
  protected var permissionRepo: ResourcePermissionRepository = _

  protected var dashboardService: DashboardService             = _
  protected var dataSourceService: DataSourceService           = _
  protected var outputRepo: OutputRepository                   = _
  protected var nodeSnapshotRepo: NodeSnapshotRepository        = _
  protected var pipelineService: PipelineService               = _
  protected var workspaceContextService: WorkspaceContextService = _
  protected var service: WorkspaceSearchService                 = _

  protected val userAId = UUID.randomUUID().toString
  protected val userBId = UUID.randomUUID().toString
  protected val userA   = AuthenticatedUser(UserId(userAId))
  protected val userB   = AuthenticatedUser(UserId(userBId))

  override def beforeAll(): Unit = {
    implicit val ec: ExecutionContext = typedSystem.executionContext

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
    permissionRepo   = new ResourcePermissionRepository(ctx)

    val tmpDir = newTempDir("helio-workspace-search-spec")
    val fs     = new LocalFileSystem(tmpDir)
    dataSourceService = new DataSourceService(dataSourceRepo, fs)
    outputRepo        = new OutputRepository(ctx)
    nodeSnapshotRepo  = new NodeSnapshotRepository(ctx)
    pipelineService   = new PipelineService(pipelineRepo, pipelineStepRepo, dataSourceRepo, outputRepo = outputRepo)

    val registry = new ResourceTypeRegistry(
      AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value)))
    )
    val accessChecker = new AccessCheckerImpl(permissionRepo, registry)
    dashboardService  = new DashboardService(dashboardRepo, accessChecker, outputRepo = outputRepo)

    workspaceContextService = new WorkspaceContextService(
      dashboardService, dataSourceService, outputRepo, pipelineService,
      nodeSnapshotRepoOpt = Some(nodeSnapshotRepo)
    )
    service = new WorkspaceSearchService(dashboardService, dataSourceService, outputRepo, pipelineService, workspaceContextService)

    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userAId::uuid, ${s"a-$userAId@test.local"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userBId::uuid, ${s"b-$userBId@test.local"}, now())"""
    )))
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)


  protected def createSource(user: AuthenticatedUser, name: String = s"src-${UUID.randomUUID()}"): DataSource = {
    val req = StaticDataSourceRequest(
      name    = name,
      `type`  = "static",
      columns = Vector(StaticColumnPayload("value", "string")),
      rows    = Vector(Vector(JsString("x"))),
      tag     = None
    )
    await(dataSourceService.createStatic(req, user)) match {
      case Right(ds) => ds
      case Left(err) => fail(s"createStatic failed: $err")
    }
  }

  /** Test-only shape mirroring the pre-3.5 `PipelineSummary` plus a real
   *  `outputDataTypeId` -- HEL-904 task 3.5: `pipelineRepo.create` no longer
   *  mints a DataType at all, so this helper creates the pipeline and a
   *  companion DataType separately, then wires the two together via
   *  `setOutputDataTypeIdInternalForTest` (a test-only back door), so this
   *  spec can keep exercising the still-live legacy DataType read paths
   *  (task 3.2/3.12 have not yet rewired them onto Outputs). */
  protected final case class SeededPipeline(
      id: String,
      sourceDataSourceName: String,
      outputDataTypeId: String
  )

  protected def createPipeline(
      user: AuthenticatedUser,
      sourceId: DataSourceId,
      name: String = s"pipe-${UUID.randomUUID()}",
      outputName: String = s"out-${UUID.randomUUID()}"
  ): SeededPipeline = {
    val summary = await(pipelineRepo.create(name, Vector(sourceId), user)) match {
      case Right(s)  => s
      case Left(err) => fail(s"pipeline create failed: $err")
    }
    // HEL-904 task 2.10: the vestigial companion `data_types` row +
    // `setOutputDataTypeIdInternalForTest` wiring is removed outright (see
    // `WorkspaceContextServiceSpec`'s identical rewire) -- `outputDataTypeId`
    // (name kept for this file's own diff-minimization) holds the real
    // Output's id created below, not a legacy companion DataType's.
    val createdOutput = await(outputRepo.insertInternal(PipelineId(summary.id), nodeStepId = None, user.id, outputName, OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(user.id)))
    SeededPipeline(
      id                   = summary.id,
      sourceDataSourceName = summary.sourceDataSourceName,
      outputDataTypeId     = createdOutput.id.value
    )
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

  // HEL-904 task 3.12: `id` is now an Output id (see `createPipeline`'s own doc) -- updates
  // `outputs.schema` instead of `data_types.fields`, mirroring
  // `WorkspaceContextServiceSpec`'s identical rewire.
  protected def setDataTypeFields(outputIdStr: String, fields: Vector[DataField]): Unit =
    await(outputRepo.updateSchemaInternal(OutputId(outputIdStr), fields.map(f => SchemaField(f.name, f.dataType))))

  protected def grantPipelineRole(pipelineId: String, granteeId: UserId, role: Role): Unit =
    await(permissionRepo.insert(ResourcePermission(
      resourceType = "pipeline",
      resourceId   = pipelineId,
      granteeId    = Some(granteeId),
      role         = role,
      createdAt    = Instant.now()
    )))


}
