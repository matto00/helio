package com.helio.services.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.testkit.TempDirectorySupport
import com.helio.services.auth.AccessChecker
import com.helio.services.panels.PanelCapabilityService
import com.helio.services.patchsets.{PatchSetPreviewService, RefinementGrounding, RefinementService}
import com.helio.services.pipelines.PipelineService
import com.helio.services.workspace.WorkspaceContextService
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.PanelService
import com.helio.services.sources.DataSourceService
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.proposals.AuthoringConversationRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.infrastructure.ai.{ClaudeApiContentBlock, ClaudeApiRequest, ClaudeApiResponse, ClaudeApiUsage, ClaudeClient, ClaudeConfig, ClaudeStreamEvent, ClaudeTransport}
import com.helio.api.http.{AccessCheckerImpl, ResourceTypeRegistry, ResourceType => AclResourceType}
import com.helio.api.protocols.panels.CreatePanelRequest
import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, CreatePipelineStepRequest}
import com.helio.api.protocols.sources.{StaticColumnPayload, StaticDataSourceRequest}
import com.helio.domain.model._
import org.apache.pekko.NotUsed
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.stream.scaladsl.Source
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json.{JsObject, JsString}
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, ExecutionContextExecutor, Future}
import scala.jdk.CollectionConverters._

/** Shared fixtures and DB lifecycle of [[RefinementServiceSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait RefinementServiceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContextExecutor = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _

  protected var dashboardRepo: DashboardRepository       = _
  protected var panelRepo: PanelRepository               = _
  protected var dataSourceRepo: DataSourceRepository     = _
  protected var pipelineRepo: PipelineRepository         = _
  protected var pipelineStepRepo: PipelineStepRepository = _

  protected var dashboardService: DashboardService = _
  protected var panelService: PanelService         = _
  protected var dataSourceService: DataSourceService = _
  protected var pipelineService: PipelineService     = _
  protected var patchSetPreviewService: PatchSetPreviewService = _
  protected var refinementGrounding: RefinementGrounding       = _
  protected var conversationRepo: AuthoringConversationRepository = _
  // HEL-2007: kept so a spec can build its own PatchSetPreviewService over a real SourceService.
  protected var dbCtx: DbContext                          = _
  protected var accessCheckerFixture: AccessChecker       = _
  protected var outputRepoFixture: OutputRepository       = _

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  override def beforeAll(): Unit = {
    implicit val ec: ExecutionContext = routeEc

    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()

    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx = new DbContext(db, db)
    dbCtx = ctx

    dashboardRepo    = new DashboardRepository(ctx)
    panelRepo         = new PanelRepository(ctx)
    dataSourceRepo    = new DataSourceRepository(ctx)
    pipelineRepo      = new PipelineRepository(ctx, dataSourceRepo)
    pipelineStepRepo  = new PipelineStepRepository(ctx)

    val registry = new ResourceTypeRegistry(
      AclResourceType("dashboard",   id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("panel",       id => panelRepo.findByIdInternal(PanelId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("data-source", id => dataSourceRepo.findByIdInternal(DataSourceId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("pipeline",    id => pipelineRepo.findByIdInternal(PipelineId(id)).map(_.map(_.ownerId.value)))
    )
    val permissionRepo = new ResourcePermissionRepository(ctx)
    val accessChecker: AccessChecker = new AccessCheckerImpl(permissionRepo, registry)
    accessCheckerFixture = accessChecker
    val tmpDir = newTempDir("helio-refinement-spec")
    val fs     = new LocalFileSystem(tmpDir)

    // HEL-904 task 3.12/4.1: WorkspaceContextService takes OutputRepository now (dataTypeService
    // no longer exists).
    val outputRepo     = new OutputRepository(ctx)
    outputRepoFixture  = outputRepo
    dashboardService   = new DashboardService(dashboardRepo, accessChecker, outputRepo = outputRepo)
    panelService        = new PanelService(panelRepo, accessChecker, dashboardRepo, outputRepo = outputRepo)
    dataSourceService   = new DataSourceService(dataSourceRepo, fs)
    val nodeSnapshotRepo = new NodeSnapshotRepository(ctx)
    pipelineService      = new PipelineService(pipelineRepo, pipelineStepRepo, dataSourceRepo, outputRepo = outputRepo)

    val workspaceContextService = new WorkspaceContextService(dashboardService, dataSourceService, outputRepo, pipelineService)
    val panelCapabilityService  = new PanelCapabilityService(outputRepo, nodeSnapshotRepo)
    patchSetPreviewService = new PatchSetPreviewService(
      panelRepo, dashboardRepo, dataSourceRepo, pipelineRepo, pipelineStepRepo, accessChecker, outputRepo, null, SourceFetchBudget.default()
    )
    refinementGrounding = new RefinementGrounding(dashboardRepo, panelRepo, pipelineService, workspaceContextService, panelCapabilityService)
    conversationRepo = new AuthoringConversationRepository(ctx)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }


  protected def newUser(): AuthenticatedUser = {
    implicit val ec: ExecutionContext = routeEc
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id@test.local"}, now())"""))
    AuthenticatedUser(UserId(id))
  }

  protected def createDashboardFor(owner: AuthenticatedUser): Dashboard =
    await(dashboardService.create(DashboardService.CreateDashboardInput(Some("Dash")), owner))._1

  protected def createPanelFor(dashboardId: DashboardId, owner: AuthenticatedUser, title: String = "Original title"): Panel =
    await(panelService.create(CreatePanelRequest(Some(dashboardId.value), Some(title), Some("divider"), None), owner)) match {
      case Right((p, _)) => p
      case Left(e)  => fail(s"createPanelFor failed: $e")
    }

  protected def createSourceAndPipeline(owner: AuthenticatedUser): PipelineId = {
    val req = StaticDataSourceRequest(
      name    = s"src-${UUID.randomUUID()}",
      `type`  = "static",
      columns = Vector(StaticColumnPayload("value", "string")),
      rows    = Vector(Vector(JsString("x")))
    )
    val ds = await(dataSourceService.createStatic(req, owner)) match {
      case Right(d) => d
      case Left(e)  => fail(s"createStatic failed: $e")
    }
    val summary = await(pipelineService.create(CreatePipelineRequest(s"pipe-${UUID.randomUUID()}", Vector(CreatePipelineRootRequest(Some(ds.id.value)))), owner)) match {
      case Right(s) => s
      case Left(e)  => fail(s"pipeline create failed: $e")
    }
    PipelineId(summary.id)
  }

  protected def addRenameStep(pipelineId: PipelineId, owner: AuthenticatedUser, from: String, to: String): String =
    await(pipelineService.addStep(pipelineId, CreatePipelineStepRequest("rename", JsObject("renames" -> JsObject(from -> JsString(to)))), owner)) match {
      case Right(s) => s.id
      case Left(e)  => fail(s"addStep failed: $e")
    }

  // ── Stub Claude transport (zero real network calls) — mirrors
  //    DashboardAuthoringServiceSupport's own FakeClaudeTransport verbatim. ─────

  protected def cannedResponse(text: String): Future[ClaudeApiResponse] =
    Future.successful(ClaudeApiResponse(
      id         = "msg_test",
      content    = Seq(ClaudeApiContentBlock("text", Some(text))),
      stopReason = Some("end_turn"),
      usage      = ClaudeApiUsage(10, 10)
    ))

  protected class FakeClaudeTransport(sendResponses: Vector[Future[ClaudeApiResponse]] = Vector.empty) extends ClaudeTransport {
    val sendInvocations = new AtomicInteger(0)
    private val recordedRequests = new CopyOnWriteArrayList[ClaudeApiRequest]()
    def sendRequests: Vector[ClaudeApiRequest] = recordedRequests.asScala.toVector

    override def send(request: ClaudeApiRequest): Future[ClaudeApiResponse] = {
      recordedRequests.add(request)
      sendResponses(sendInvocations.getAndIncrement())
    }

    override def stream(request: ClaudeApiRequest): Source[ClaudeStreamEvent, NotUsed] =
      throw new UnsupportedOperationException("RefinementService never streams")
  }

  protected def newRefinementService(transport: FakeClaudeTransport, maxInputTokens: Int = 100000): RefinementService = {
    val claudeConfig = ClaudeConfig(apiKey = "sk-ant-test", model = "claude-test", temperature = 1.0, maxOutputTokens = 4096, maxInputTokens = maxInputTokens)
    val claudeClient = new ClaudeClient(claudeConfig, transport)(routeEc)
    new RefinementService(refinementGrounding, patchSetPreviewService, claudeClient, conversationRepo)(routeEc)
  }

  protected def panelUpdateJson(panelId: String, title: String, summary: String = "Rename panel"): String =
    s"""{"summary":"$summary","edits":[{"target":{"kind":"panel","id":"$panelId"},"op":"update","patch":{"title":"$title"}}]}"""

  protected def pipelineUpdateJson(pipelineId: String, name: String): String =
    s"""{"summary":"Rename pipeline","edits":[{"target":{"kind":"pipeline","id":"$pipelineId"},"op":"update","patch":{"name":"$name"}}]}"""


}
