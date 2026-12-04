package com.helio.services.proposals

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.PanelCapabilityService
import com.helio.services.pipelines.PipelineService
import com.helio.services.proposals.{DashboardAuthoringService, DashboardProposalService}
import com.helio.services.sources.DataSourceService
import com.helio.services.workspace.WorkspaceContextService
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.proposals.AuthoringConversationRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.infrastructure.ai.{ClaudeApiContentBlock, ClaudeApiException, ClaudeApiRequest, ClaudeApiResponse, ClaudeApiUsage, ClaudeClient, ClaudeConfig, ClaudeMessage, ClaudeRole, ClaudeStreamEvent, ClaudeTransport}
import com.helio.api.http.{AccessCheckerImpl, ResourceTypeRegistry, ResourceType => AclResourceType}
import com.helio.api.protocols.proposals.{AuthoringDisplayTurn, DashboardProposal}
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
import java.time.Instant
import java.util.UUID
import java.util.concurrent.{CopyOnWriteArrayList, LinkedBlockingQueue, ThreadPoolExecutor, TimeUnit}
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, ExecutionContextExecutor, Future, Promise}
import scala.jdk.CollectionConverters._

/** Shared fixtures and DB lifecycle of [[DashboardAuthoringServiceSpec]] (HEL-1974: moved out of the spec's class body, verbatim apart from
 *  `private` -> `protected`). */
trait DashboardAuthoringServiceSupport extends BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  // HEL-401 design.md D3: `DashboardAuthoringService`'s own `ec` is `ExecutionContextExecutor`
  // (not the plain `ExecutionContext` this file used pre-ticket) so it can build a
  // `MdcPropagatingExecutionContext(ec, ...)` for telemetry — `ActorSystem[_].executionContext`
  // already IS an `ExecutionContextExecutor` at runtime; this is a compile-time-only type-signature
  // widening (skeptic-flagged minor detail), not a behavior change.
  protected def routeEc: ExecutionContextExecutor           = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var outputRepo: OutputRepository = _
  protected var nodeSnapshotRepo: NodeSnapshotRepository = _

  protected var workspaceContextService: WorkspaceContextService     = _
  protected var panelCapabilityService: PanelCapabilityService       = _
  protected var dashboardProposalService: DashboardProposalService   = _
  // HEL-397: real repository over the same embedded Postgres — DashboardAuthoringService now
  // unconditionally persists a conversation row on every successful turn (transparent side effect
  // for single-shot callers, design.md D1), so every test below needs a working collaborator here,
  // not a mock.
  protected var conversationRepo: AuthoringConversationRepository    = _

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

    dataSourceRepo   = new DataSourceRepository(ctx)
    outputRepo       = new OutputRepository(ctx)
    nodeSnapshotRepo = new NodeSnapshotRepository(ctx)
    val pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)
    val pipelineStepRepo = new PipelineStepRepository(ctx)
    val dashboardRepo    = new DashboardRepository(ctx)

    val tmpDir = newTempDir("helio-authoring-spec")
    val fs     = new LocalFileSystem(tmpDir)
    val dataSourceService = new DataSourceService(dataSourceRepo, fs)
    val pipelineService   = new PipelineService(pipelineRepo, pipelineStepRepo, dataSourceRepo, outputRepo = outputRepo)

    val registry       = new ResourceTypeRegistry(
      AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value)))
    )
    val permissionRepo  = new ResourcePermissionRepository(ctx)
    val accessChecker   = new AccessCheckerImpl(permissionRepo, registry)
    val dashboardService = new DashboardService(dashboardRepo, accessChecker, outputRepo = outputRepo)

    workspaceContextService = new WorkspaceContextService(dashboardService, dataSourceService, outputRepo, pipelineService)
    panelCapabilityService  = new PanelCapabilityService(outputRepo, nodeSnapshotRepo)
    // dashboardService/panelService are never touched by `.validate` (the only method
    // DashboardAuthoringService calls) — null, same rationale as
    // DashboardProposalServiceValidateSpec. metricRepo: null mirrors PanelService's
    // nullable-optional wiring convention (no proposal panel here ever carries a metricId).
    dashboardProposalService = new DashboardProposalService(null, null, outputRepo)
    conversationRepo         = new AuthoringConversationRepository(ctx)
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

  // HEL-904 task 3.8/3.9: an "output"-kind panel's `validProposalJson` binding
  // now validates against a real Output (OutputRepository), not a DataType —
  // this helper additively seeds a pipeline + real Output REUSING the
  // DataType's own id string as the Output's id (`outputs.id` is an
  // independent TEXT PK, no FK to `data_types`, so this is a legitimate
  // reuse, not a collision) so every existing `insertPipelineOutputType`/
  // `validProposalJson(dt)` call site keeps working unmodified —
  // the DataType itself still exists too, for the workspace-non-emptiness
  // short-circuit callers that only need a DataType to be present.
  // Both helpers return a bare Output id string (HEL-904 cycle 29: the `DataType`/`DataTypeId`
  // wrapper types they used to build and return through are deleted -- neither exists anywhere in
  // `model.scala` anymore; every existing caller only ever read `.id.value` off the result).
  protected def insertPipelineOutputType(owner: AuthenticatedUser, name: String = "Sales"): String = {
    implicit val ec: ExecutionContext = routeEc
    val outputId    = UUID.randomUUID().toString
    val srcId       = UUID.randomUUID().toString
    val pipelineId  = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($srcId::uuid, 'authoring-spec-src', 'dataset', '{}'::jsonb, ${owner.id.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pipelineId, $name, ${owner.id.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pipelineId, $pipelineId, $srcId::uuid, 0)""",
      sqlu"""INSERT INTO outputs (id, pipeline_id, node_step_id, owner_id, name, kind, config, schema, position, created_at, updated_at, root_id)
             VALUES ($outputId, $pipelineId, NULL, ${owner.id.value}::uuid, $name, 'table', '{}'::jsonb, '[]'::jsonb, 0, now(), now(), $pipelineId)"""
    )))
    outputId
  }

  protected def insertCompanionType(owner: AuthenticatedUser): String = {
    implicit val ec: ExecutionContext = routeEc
    val now    = Instant.now()
    val source = CsvSource(
      id        = DataSourceId(UUID.randomUUID().toString),
      name      = "Sales CSV",
      ownerId   = owner.id,
      createdAt = now,
      updatedAt = now,
      config    = CsvSourceConfig("csv/test.csv")
    )
    await(dataSourceRepo.insert(source, owner))
    // HEL-904 task 2.10: no insert at all -- this fixture only needs a syntactically valid,
    // genuinely nonexistent id (the test's own point, per the describe-block comment above);
    // nothing downstream ever reads a persisted row for it.
    UUID.randomUUID().toString
  }


  protected def cannedResponse(text: String): Future[ClaudeApiResponse] =
    Future.successful(ClaudeApiResponse(
      id         = "msg_test",
      content    = Seq(ClaudeApiContentBlock("text", Some(text))),
      stopReason = Some("end_turn"),
      usage      = ClaudeApiUsage(10, 10)
    ))

  /** Sequenced `send`/`stream` responses (one per invocation, in call order) — extends
   *  `ClaudeClientSpec`'s single-response `FakeClaudeTransport` to support MULTIPLE queued
   *  responses, since these tests exercise the repair round-trip (2 `send` invocations). Indexing
   *  past the end of either vector throws `IndexOutOfBoundsException`, which doubles as a hard
   *  assertion that a third attempt never happens. */
  protected class FakeClaudeTransport(
      sendResponses: Vector[Future[ClaudeApiResponse]] = Vector.empty,
      streamResponses: Vector[Seq[ClaudeStreamEvent]] = Vector.empty
  ) extends ClaudeTransport {
    val sendInvocations   = new AtomicInteger(0)
    val streamInvocations = new AtomicInteger(0)
    // HEL-397 tasks.md 6.1: records every `send` request's messages so history-trimming tests can
    // assert on exactly what reached the transport, not just how many times.
    private val recordedRequests = new CopyOnWriteArrayList[ClaudeApiRequest]()
    def sendRequests: Vector[ClaudeApiRequest] = recordedRequests.asScala.toVector

    override def send(request: ClaudeApiRequest): Future[ClaudeApiResponse] = {
      recordedRequests.add(request)
      sendResponses(sendInvocations.getAndIncrement())
    }

    override def stream(request: ClaudeApiRequest): Source[ClaudeStreamEvent, NotUsed] =
      Source(streamResponses(streamInvocations.getAndIncrement()).toList)
  }

  /** `maxInputTokens` defaults to a budget no real test prompt here approaches — task 7.1/7.3
   *  override it down to `1` to force `ClaudeClient`'s own pre-flight `GuardrailExceeded` rejection
   *  (a distinct code path from the empty-workspace short-circuit above: that one never reaches
   *  `ClaudeClient` at all, this one is rejected BY `ClaudeClient.send`/`stream` itself). */
  protected def newAuthoringService(
      transport: FakeClaudeTransport,
      maxInputTokens: Int = 100000,
      capabilityService: PanelCapabilityService = null,
      conversations: AuthoringConversationRepository = null,
      serviceEc: ExecutionContextExecutor = routeEc
  ): DashboardAuthoringService = {
    val claudeConfig = ClaudeConfig(apiKey = "sk-ant-test", model = "claude-test", temperature = 1.0, maxOutputTokens = 4096, maxInputTokens = maxInputTokens)
    val claudeClient = new ClaudeClient(claudeConfig, transport)(routeEc)
    new DashboardAuthoringService(
      workspaceContextService,
      Option(capabilityService).getOrElse(panelCapabilityService),
      dashboardProposalService,
      claudeClient,
      Option(conversations).getOrElse(conversationRepo)
    )(serviceEc)
  }

  // HEL-1609: a single-thread EC the test can drain to quiescence deterministically (no sleeps).
  // `drainToQuiescence` queues a marker that re-queues itself while anything else is queued; when
  // the marker runs with an empty queue it is the only task left, so every hop has completed.
  protected final class DrainableEc extends ExecutionContextExecutor {
    private val executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue[Runnable])
    override def execute(r: Runnable): Unit      = executor.execute(r)
    override def reportFailure(t: Throwable): Unit = t.printStackTrace()
    def drainToQuiescence(): Unit = {
      val done = Promise[Unit]()
      val marker: Runnable = new Runnable {
        override def run(): Unit = if (executor.getQueue.isEmpty) { done.trySuccess(()); () } else executor.execute(this)
      }
      executor.execute(marker)
      await(done.future)
    }
    def shutdown(): Unit = { executor.shutdownNow(); () }
  }

  // HEL-392 fold-in (tasks.md 7.1/7.2/7.3): drives `mapClaudeError`'s three branches end-to-end.
  protected def apiErrorResponse(status: Int, body: String): Future[ClaudeApiResponse] =
    Future.failed(ClaudeApiException(status, body))

  protected def transportFailureResponse(): Future[ClaudeApiResponse] =
    Future.failed(new RuntimeException("connection refused"))

  protected val goal = "Show total revenue"

  protected def validProposalJson(outputId: String): String =
    s"""{"dashboardName":"Sales","panels":[{"title":"Total","type":"output","outputId":"$outputId","fieldMapping":{"value":"revenue"}}]}"""

  // Well-formed JSON, but fails DashboardProposalService.validate's structural check (blank
  // dashboardName) — exercises the "parses fine, fails validate" repair trigger, not just a parse
  // failure.
  protected val invalidProposalJson: String = """{"dashboardName":"","panels":[]}"""
  protected def seedConversation(
      owner: AuthenticatedUser,
      apiHistory: Vector[ClaudeMessage] = Vector(ClaudeMessage(ClaudeRole.User, "seed"), ClaudeMessage(ClaudeRole.Assistant, "seed-response")),
      totalTokensUsed: Int = 0
  ): AuthoringConversationRepository.AuthoringConversationRecord = {
    val now = Instant.now()
    val record = AuthoringConversationRepository.AuthoringConversationRecord(
      id              = AuthoringConversationId(UUID.randomUUID().toString),
      ownerId         = owner.id,
      apiHistory      = apiHistory,
      displayTurns    = Vector(AuthoringDisplayTurn("user", "seed"), AuthoringDisplayTurn("assistant", "seed-response")),
      latestProposal  = Some(DashboardProposal("Seed", Vector.empty)),
      latestPatchSet  = None,
      totalTokensUsed = totalTokensUsed,
      createdAt       = now,
      updatedAt       = now
    )
    await(conversationRepo.create(record))
    record
  }
}
