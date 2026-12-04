package com.helio.services.proposals

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.api.routes.proposals.DashboardAuthoringRoutes
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.assistant.AssistantDailyUsageRepository
import com.helio.infrastructure.persistence.auth.UserRepository
import com.helio.services.auth.{ChatAccessService, UserTierConfig}
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.proposals.AuthoringConversationRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.infrastructure.ai.{ClaudeApiContentBlock, ClaudeApiRequest, ClaudeApiResponse, ClaudeApiUsage, ClaudeClient, ClaudeConfig, ClaudeStreamEvent, ClaudeTransport}
import com.helio.api.http.{AccessCheckerImpl, ResourceTypeRegistry, TraceContextDirective, ResourceType => AclResourceType}
import com.helio.api.JsonProtocols
import com.helio.api.protocols.sources.{StaticColumnPayload, StaticDataSourceRequest}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.services.proposals.{DashboardAuthoringService, DashboardProposalService}
import com.helio.services.sources.DataSourceService
import com.helio.services.pipelines.PipelineService
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.PanelCapabilityService
import com.helio.services.workspace.WorkspaceContextService
import com.helio.testsupport.JsonLogCapture
import org.apache.pekko.NotUsed
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.headers.RawHeader
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity}
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.stream.scaladsl.Source
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, ExecutionContextExecutor, Future}

/** Shared fixtures and DB lifecycle of [[AuthoringTelemetrySpec]] (HEL-1974: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait AuthoringTelemetrySupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with Eventually with TempDirectorySupport =>
  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContextExecutor           = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var chatAccess: ChatAccessService      = _
  protected var outputRepo: OutputRepository       = _
  protected var nodeSnapshotRepo: NodeSnapshotRepository = _
  protected var pipelineRepo: PipelineRepository   = _
  protected var dataSourceRepo: DataSourceRepository = _

  protected var workspaceContextService: WorkspaceContextService   = _
  protected var panelCapabilityService: PanelCapabilityService     = _
  protected var dashboardProposalService: DashboardProposalService = _
  protected var conversationRepo: AuthoringConversationRepository  = _

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  override def beforeAll(): Unit = {
    // Plain `ExecutionContext` (not `ExecutionContextExecutor`) — matches
    // `DashboardAuthoringRoutesSpec`'s own convention; declaring this identically-typed to
    // `ScalatestRouteTest`'s inherited `executor: ExecutionContextExecutor` makes the two
    // implicits equally specific and genuinely ambiguous at every repository-construction call
    // site below (confirmed: `sbt Test/compile` failed with exactly that ambiguity before this
    // fix). Repository construction only ever needs a plain `ExecutionContext` here regardless.
    implicit val ec: ExecutionContext = routeEc

    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()

    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx = new DbContext(db, db)
    // HEL-1205: these routes are tier-gated; every fixture user is owner-tier (uncounted) so the pre-existing HTTP-shell coverage is unchanged.
    chatAccess = new ChatAccessService(new UserRepository(db)(routeEc), new AssistantDailyUsageRepository(ctx)(routeEc), UserTierConfig(Set.empty, 50))

    dataSourceRepo       = new DataSourceRepository(ctx)
    pipelineRepo         = new PipelineRepository(ctx, dataSourceRepo)
    val pipelineStepRepo = new PipelineStepRepository(ctx)
    val dashboardRepo    = new DashboardRepository(ctx)

    val tmpDir = newTempDir("helio-authoring-telemetry-spec")
    val fs     = new LocalFileSystem(tmpDir)
    val dataSourceService = new DataSourceService(dataSourceRepo, fs)
    // HEL-904 task 3.12/4.1: WorkspaceContextService takes OutputRepository now (dataTypeService
    // no longer exists).
    outputRepo            = new OutputRepository(ctx)
    nodeSnapshotRepo      = new NodeSnapshotRepository(ctx)
    val pipelineService   = new PipelineService(pipelineRepo, pipelineStepRepo, dataSourceRepo, outputRepo = outputRepo)

    val registry        = new ResourceTypeRegistry(
      AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value)))
    )
    val permissionRepo   = new ResourcePermissionRepository(ctx)
    val accessChecker    = new AccessCheckerImpl(permissionRepo, registry)
    val dashboardService = new DashboardService(dashboardRepo, accessChecker, outputRepo = outputRepo)

    workspaceContextService  = new WorkspaceContextService(dashboardService, dataSourceService, outputRepo, pipelineService)
    panelCapabilityService   = new PanelCapabilityService(outputRepo, nodeSnapshotRepo)
    dashboardProposalService = new DashboardProposalService(null, null, outputRepo)
    conversationRepo         = new AuthoringConversationRepository(ctx)
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }


  protected def newUser(): AuthenticatedUser = {
    implicit val ec: ExecutionContext = routeEc
    val id = UUID.randomUUID().toString
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at, tier) VALUES ($id::uuid, ${s"$id@test.local"}, now(), 'owner')"""))
    AuthenticatedUser(UserId(id))
  }

  /** A fresh user with one pipeline-output DataType — a non-empty workspace. Returns the
   *  `DataType` too so callers that need to bind a proposal panel to it don't have to re-query. */
  protected def userWithWorkspace(): (AuthenticatedUser, String) = {
    implicit val ec: ExecutionContext = routeEc
    val owner = newUser()
    // HEL-904 task 3.12: `DashboardAuthoringService.assembleGroundedContext`'s "empty workspace"
    // check now filters `WorkspaceContextService.assemble`'s Output-backed `dataTypes` (not the
    // legacy source-companion/pipeline-output DataType split) -- a real pipeline + Output is
    // required for this fixture's workspace to read as non-empty.
    val req = StaticDataSourceRequest(
      name    = s"src-${UUID.randomUUID()}",
      `type`  = "static",
      columns = Vector(StaticColumnPayload("value", "string")),
      rows    = Vector(Vector(JsString("x"))),
      tag     = None
    )
    val dataSourceService = new DataSourceService(dataSourceRepo, new LocalFileSystem(newTempDir("helio-authoring-telemetry-src")))
    val source = await(dataSourceService.createStatic(req, owner)) match {
      case Right(ds) => ds
      case Left(err) => fail(s"createStatic failed: $err")
    }
    val summary = await(pipelineRepo.create(s"pipe-${UUID.randomUUID()}", Vector(source.id), owner)) match {
      case Right(s)  => s
      case Left(err) => fail(s"pipeline create failed: $err")
    }
    val createdOutput = await(outputRepo.insertInternal(
      PipelineId(summary.id), nodeStepId = None, owner.id, "Sales", OutputKind.Table,
      schema = Vector(SchemaField("revenue", "float"))
    , explicitRootId = None, actor = AuthenticatedUser(owner.id)))
    // `userWithWorkspace` returns the real Output's own id string (HEL-904 cycle 29: the
    // vestigial `DataType`/`DataTypeId` wrapper this used to be built through is deleted --
    // neither type exists anywhere in `model.scala` anymore) -- used to bind an "output"-kind
    // proposal panel's `outputId` field (task 3.9's Output-id semantics).
    (owner, createdOutput.id.value)
  }

  protected def cannedResponse(text: String): Future[ClaudeApiResponse] =
    Future.successful(ClaudeApiResponse(
      id         = "msg_test",
      content    = Seq(ClaudeApiContentBlock("text", Some(text))),
      stopReason = Some("end_turn"),
      usage      = ClaudeApiUsage(10, 10)
    ))

  protected val invalidProposalJson: String = """{"dashboardName":"","panels":[]}"""

  protected class FakeClaudeTransport(sendResponse: Future[ClaudeApiResponse], streamEvents: Seq[ClaudeStreamEvent] = Seq.empty) extends ClaudeTransport {
    override def send(request: ClaudeApiRequest): Future[ClaudeApiResponse]            = sendResponse
    override def stream(request: ClaudeApiRequest): Source[ClaudeStreamEvent, NotUsed] = Source(streamEvents.toList)
  }

  protected val SecretApiKey = "sk-ant-SECRET-SHOULD-NEVER-LEAK-xyz"

  /** `modelId` is always a fresh, unique-per-call value — the discriminator every capture window
   *  filters on (`JsonLogCapture`'s own doc comment: concurrent suites share one global logger). */
  protected def serviceWith(transport: ClaudeTransport, modelId: String, maxInputTokens: Int = 100000): DashboardAuthoringService = {
    val claudeConfig = ClaudeConfig(apiKey = SecretApiKey, model = modelId, temperature = 1.0, maxOutputTokens = 4096, maxInputTokens = maxInputTokens)
    new DashboardAuthoringService(workspaceContextService, panelCapabilityService, dashboardProposalService, new ClaudeClient(claudeConfig, transport)(routeEc), conversationRepo)(routeEc)
  }

  protected val traceDirective = new TraceContextDirective(projectId = None)
  protected val TraceValue     = "abc123trace"

  protected def tracedRoutesFor(serviceOpt: Option[DashboardAuthoringService], user: AuthenticatedUser): Route =
    traceDirective.withTraceContext {
      new DashboardAuthoringRoutes(serviceOpt, user, Some(chatAccess))(routeEc).routes
    }

  protected def tracedPost(path: String, body: String) =
    Post(path, HttpEntity(ContentTypes.`application/json`, body))
      .withHeaders(RawHeader(TraceContextDirective.TraceHeaderName, s"$TraceValue/9;o=1"))

  protected def requestBodyFor(goal: String): String = s"""{"goal":"$goal"}"""

  /** Finds the telemetry line(s) belonging to THIS call, filtering out any interleaved noise from
   *  concurrently-running suites (`JsonLogCapture`'s own doc comment). */
  protected def linesFor(read: () => String, modelId: String): Seq[JsObject] =
    JsonLogCapture.jsonLines(read()).filter(_.fields.get("modelId").contains(JsString(modelId)))
}
