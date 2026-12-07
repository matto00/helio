package com.helio.services.pipelines

import com.helio.api.http.{AccessCheckerImpl, ResourceType => AclResourceType, ResourceTypeRegistry}
import com.helio.api.protocols.assistant.AssistantProposal
import com.helio.api.protocols.pipelines.{PipelineProposal, PipelineProposalApplyResponse}
import com.helio.api.protocols.proposals.{CombinedProposal, CombinedProposalProtocol, DashboardProposal}
import com.helio.domain.connectors.{ConnectorAuthShape, RestApiConnectorDriver}
import com.helio.domain.model.{AuthenticatedUser, DashboardId, DataSourceId, DataSourceKind, PanelId, PipelineId, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialRepository, ResourcePermissionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRootRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.assistant.{AssistantToolExecutor, HostKey}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.{OutputControlsValidator, PanelCapabilityService, PanelService}
import com.helio.services.proposals.{CombinedProposalService, DashboardProposalService}
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.sources.{ContentSourceSupport, DataSourceService, SourceService}
import com.helio.services.workspace.{WorkspaceContextService, WorkspaceSearchService}
import com.helio.spark.PipelineRunCache
import com.helio.testkit.{TempDirectorySupport, VerifiedEmbeddedPostgres}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-1900: a REST root authored by a pipeline proposal, or by the workspace assistant, keeps its `pagination` end to end.
 *  Real services over embedded Postgres and a local `page`-style stub (pages 1 and 2 of 2 rows, page 3 empty), the real
 *  `RestApiConnectorDriver` with NO `fetchOverride` (an override disables paging). Every proposal below starts from wire JSON,
 *  as a client or the model sends it. */
class ProposalRestPaginationCarryoverSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport with CombinedProposalProtocol {

  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "proposal-rest-pagination-carryover-spec")
  private implicit val ec: ExecutionContext              = typedSystem.executionContext

  private val log                         = new ConcurrentLinkedQueue[String]()
  private var binding: Http.ServerBinding = _
  private var port: Int                   = _

  private var embeddedPostgres: EmbeddedPostgres       = _
  private var db: JdbcBackend.Database                 = _
  private var proposalService: PipelineProposalService = _
  private var pipelineService: PipelineService         = _
  private var runService: PipelineRunService           = _
  private var sourceService: SourceService             = _
  private var connectorRepo: ConnectorRepository       = _
  private var outputRepo: OutputRepository            = _
  private var dashboardProposalService: DashboardProposalService = _
  private var combinedService: CombinedProposalService = _

  private val ownerId = UUID.randomUUID().toString
  private val owner   = AuthenticatedUser(UserId(ownerId))

  private def rows(from: Int, n: Int): String = (from until from + n).map(i => s"""{"id":$i}""").mkString("[", ",", "]")

  private def handle(req: HttpRequest): Future[HttpResponse] = {
    log.add(req.uri.toRelative.toString)
    val p    = req.uri.query().get("page").fold(1)(_.toInt)
    val body = if (p <= 2) rows((p - 1) * 2 + 1, 2) else "[]"
    Future.successful(HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, body)))
  }

  override def beforeAll(): Unit = {
    import PostgresProfile.api._
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(handle _), 10.seconds)
    port = binding.localAddress.getPort
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx            = new DbContext(db, db)
    val dataSourceRepo = new DataSourceRepository(ctx)
    connectorRepo      = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider())))
    outputRepo = new OutputRepository(ctx)
    val isBlocked: (String, InetAddress) => Boolean = (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    val driver = new RestApiConnectorDriver(connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = None, isBlocked = isBlocked)
    sourceService = new SourceService(dataSourceRepo, driver, connectorRepo = connectorRepo)
    val dataSourceService = new DataSourceService(dataSourceRepo, new LocalFileSystem(newTempDir("proposal-rest-pagination-carryover")))
    val pipelineRepo = new PipelineRepository(ctx, dataSourceRepo)
    pipelineService = new PipelineService(
      pipelineRepo, new PipelineStepRepository(ctx), dataSourceRepo, connector = driver,
      outputRepo = outputRepo, pipelineRootRepo = new PipelineRootRepository(ctx), sourceService = sourceService, dataSourceService = dataSourceService
    )
    runService = new PipelineRunService(
      new PipelineRepository(ctx, dataSourceRepo), new PipelineStepRepository(ctx), dataSourceRepo, new PipelineRunRepository(ctx),
      new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = driver, isBlocked = isBlocked,
      outputRepo = outputRepo, nodeSnapshotRepo = new NodeSnapshotRepository(ctx)
    )
    proposalService = new PipelineProposalService(sourceService, dataSourceService, pipelineService, runService, dataSourceRepo, outputRepo, SourceFetchBudget.default())
    val dashboardRepo  = new DashboardRepository(ctx)
    val panelRepo      = new PanelRepository(ctx)
    val registry = new ResourceTypeRegistry(
      AclResourceType("dashboard",   id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("panel",       id => panelRepo.findByIdInternal(PanelId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("data-source", id => dataSourceRepo.findByIdInternal(DataSourceId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("pipeline",    id => pipelineRepo.findByIdInternal(PipelineId(id)).map(_.map(_.ownerId.value)))
    )
    val accessChecker    = new AccessCheckerImpl(new ResourcePermissionRepository(ctx), registry)
    val dashboardService = new DashboardService(dashboardRepo, accessChecker, outputRepo = outputRepo)
    val panelService     = new PanelService(panelRepo, accessChecker, dashboardRepo, outputRepo = outputRepo, dataSourceRepo = dataSourceRepo, dataSourceService = dataSourceService)
    val controls         = new OutputControlsValidator(outputRepo, new NodeSnapshotRepository(ctx))
    dashboardProposalService = new DashboardProposalService(dashboardService, panelService, outputRepo, controls, dataSourceRepo)
    combinedService          = new CombinedProposalService(proposalService, dashboardProposalService)
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"p-$ownerId@helio.test"}, now())"""))
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
    super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  private val paging = """{"style":"page","pageSize":2}"""

  private def rootJson(name: String, pagination: Option[String]): String = {
    val pg = pagination.fold("")(p => s""","pagination":$p""")
    s"""{"type":"rest_api","name":"$name","config":{"url":"http://localhost:$port/pages","method":"GET"$pg}}"""
  }

  private def proposalJson(name: String, pagination: Option[String]): JsValue =
    s"""{"pipelineName":"$name","roots":[${rootJson(name, pagination)}],"steps":[],"outputs":[]}""".parseJson

  private def storedPagination(sourceName: String): Option[JsValue] = {
    import PostgresProfile.api._
    val cfg = await(db.run(sql"SELECT config FROM data_sources WHERE owner_id = $ownerId::uuid AND name = $sourceName".as[String])).head
    cfg.parseJson.asJsObject.fields.get("pagination")
  }

  private def ids(rs: Vector[JsObject]): Vector[Int] = rs.map(_.fields("id").convertTo[Int])

  private def count(table: String): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT count(*) FROM #$table WHERE owner_id = $ownerId::uuid".as[Int])).head
  }

  private def pipelineCount(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT count(*) FROM pipelines".as[Int])).head
  }

  /** Apply's response run, then a separate real run whose requests are counted alone. */
  private def assertPagedEndToEnd(name: String, applied: PipelineProposalApplyResponse): Unit = {
    storedPagination(name) shouldBe Some(paging.parseJson)
    ids(applied.run.rows) shouldBe Vector(1, 2, 3, 4)
    log.clear()
    val run = await(runService.submit(PipelineId(applied.pipeline.id), isDry = false, owner)).toOption.get
    log.asScala.toVector should have size 3
    run.rowCount shouldBe 4
    ids(run.rows) shouldBe Vector(1, 2, 3, 4)
  }

  "A pipeline proposal with a paged REST root (HEL-1900)" should {
    "store the pagination, page on apply and on a later run" in {
      val name    = s"paged-${UUID.randomUUID()}"
      val applied = await(proposalService.apply(proposalJson(name, Some(paging)).convertTo[PipelineProposal], owner))
      applied shouldBe a[Right[_, _]]
      assertPagedEndToEnd(name, applied.toOption.get)
    }
  }

  // GUARD test (HEL-1906) for HEL-1900 behaviour that already works: a proposal root that references an existing Connector by
  // `connectorId` (not a bare url) goes through SourceService's connectorId branch, a separate path from the bare-url legs above.
  "A pipeline proposal with a paged connectorId REST root (HEL-1900, guard test HEL-1906)" should {
    "store the pagination, page on apply and on a later run" in {
      val name = s"connector-paged-${UUID.randomUUID()}"
      val cfg  = ConnectorAuthShape.encode(ConnectorAuthShape(authType = "none"))
      val connector = await(connectorRepo.create(owner.id, s"stub-$name", DataSourceKind.RestApi, s"http://localhost:$port", cfg, "", s"cred-$name"))
      val root = s"""{"type":"rest_api","name":"$name","config":{"connectorId":"${connector.id.value}","endpoint":"/pages","method":"GET","pagination":$paging}}"""
      val proposal = s"""{"pipelineName":"$name","roots":[$root],"steps":[],"outputs":[]}""".parseJson.convertTo[PipelineProposal]
      val applied  = await(proposalService.apply(proposal, owner))
      applied shouldBe a[Right[_, _]]
      assertPagedEndToEnd(name, applied.toOption.get)
    }
  }

  private def newExecutor(): AssistantToolExecutor = {
    val wsOutputs = new OutputRepository(null)
    val ctxSvc    = new WorkspaceContextService(null, null, wsOutputs, null)
    new AssistantToolExecutor(
      new WorkspaceSearchService(null, null, wsOutputs, null, ctxSvc),
      new PanelCapabilityService(wsOutputs, null),
      new DashboardProposalService(null, null, wsOutputs),
      proposalService,
      combinedService,
      null,
      sourceService,
      owner,
      Set(HostKey("localhost", port))
    )
  }

  "An assistant-authored pipeline proposal with a paged REST root (HEL-1900)" should {
    "be accepted as verified, emit the pagination, and page when the emitted proposal is applied" in {
      val name     = s"assistant-paged-${UUID.randomUUID()}"
      val executor = newExecutor()
      val config   = s"""{"url":"http://localhost:$port/pages","method":"GET","pagination":$paging}""".parseJson
      val tested   = await(executor.execute("test_connection", JsObject("type" -> JsString("rest_api"), "config" -> config)))
      tested.toOption.get.parseJson.asJsObject.fields("ok") shouldBe JsBoolean(true)

      val result = await(executor.execute("propose_pipeline", proposalJson(name, Some(paging))))
      result shouldBe a[Right[_, _]]
      val emitted = result.toOption.get.parseJson
      emitted.asJsObject.fields("roots").convertTo[Vector[JsObject]].head.fields("config").asJsObject.fields.get("pagination") shouldBe Some(paging.parseJson)
      executor.proposal.collect { case AssistantProposal.Pipeline(p) => p }.isDefined shouldBe true

      val applied = await(proposalService.apply(emitted.convertTo[PipelineProposal], owner))
      applied shouldBe a[Right[_, _]]
      assertPagedEndToEnd(name, applied.toOption.get)
    }
  }

  private def combinedJson(name: String, pagination: Option[String]): JsValue =
    s"""{"pipeline":${proposalJson(name, pagination).compactPrint},"dashboard":{"dashboardName":"D-$name","panels":[]}}""".parseJson

  "A combined proposal with a paged REST root (HEL-1900)" should {
    "store the pagination, page on apply and on a later run" in {
      val name    = s"combined-paged-${UUID.randomUUID()}"
      val applied = await(combinedService.apply(combinedJson(name, Some(paging)).convertTo[CombinedProposal], owner))
      applied shouldBe a[Right[_, _]]
      assertPagedEndToEnd(name, applied.toOption.get.pipeline)
    }

    "page when the proposal the assistant emits for propose_combined is applied" in {
      val name     = s"assistant-combined-paged-${UUID.randomUUID()}"
      val executor = newExecutor()
      val config   = s"""{"url":"http://localhost:$port/pages","method":"GET","pagination":$paging}""".parseJson
      await(executor.execute("test_connection", JsObject("type" -> JsString("rest_api"), "config" -> config))).toOption.get.parseJson.asJsObject.fields("ok") shouldBe JsBoolean(true)
      val result = await(executor.execute("propose_combined", combinedJson(name, Some(paging))))
      result shouldBe a[Right[_, _]]
      val emitted = result.toOption.get.parseJson
      emitted.asJsObject.fields("pipeline").asJsObject.fields("roots").convertTo[Vector[JsObject]].head.fields("config").asJsObject.fields.get("pagination") shouldBe Some(paging.parseJson)
      val applied = await(combinedService.apply(emitted.convertTo[CombinedProposal], owner))
      applied shouldBe a[Right[_, _]]
      assertPagedEndToEnd(name, applied.toOption.get.pipeline)
    }
  }

  private val offsetNoLimit = """{"style":"offset"}"""
  private val tooMany       = """{"style":"page","maxRequests":101}"""

  private val badCases = Vector(
    offsetNoLimit -> "roots[0].config: pagination.limit is required",
    tooMany       -> "roots[0].config: pagination.maxRequests must be an integer from 1 to 100"
  )

  private def badMessage[T](f: Future[Either[ServiceError, T]]): String = {
    await(f) match {
      case Left(err: ServiceError.BadRequest) => err.message
      case other                              => fail(s"expected a BadRequest, got $other")
    }
  }

  "A malformed pagination on an inline proposal REST root (HEL-1900)" should {
    badCases.foreach { case (bad, expected) =>
      s"be refused with exactly '$expected' by validate, analyze and apply, creating nothing ($bad)" in {
        val proposal = proposalJson(s"bad-${UUID.randomUUID()}", Some(bad)).convertTo[PipelineProposal]
        val sources = count("data_sources"); val connectors = count("connectors"); val pipelines = pipelineCount()
        badMessage(proposalService.validate(proposal, owner)) shouldBe expected
        badMessage(pipelineService.analyzeProposal(proposal, owner)) shouldBe expected
        badMessage(proposalService.apply(proposal, owner)) shouldBe expected
        count("data_sources") shouldBe sources
        count("connectors") shouldBe connectors
        pipelineCount() shouldBe pipelines
      }

      s"be refused by analyze on the connectorId branch (the bare-url branch is covered above) ($bad)" in {
        val connectorProposal = s"""{"pipelineName":"c","roots":[{"type":"rest_api","name":"c","config":{"connectorId":"00000000-0000-0000-0000-0000000000aa","endpoint":"/pages","pagination":$bad}}],"steps":[],"outputs":[]}""".parseJson
        badMessage(pipelineService.analyzeProposal(connectorProposal.convertTo[PipelineProposal], owner)) shouldBe expected
      }

      s"be refused by a combined proposal's validate ($bad)" in {
        val combined = CombinedProposal(proposalJson(s"bad-${UUID.randomUUID()}", Some(bad)).convertTo[PipelineProposal], DashboardProposal("D", Vector.empty))
        badMessage(new CombinedProposalService(proposalService, dashboardProposalService).validate(combined, owner)) shouldBe expected
      }
    }
  }

  // GUARDS (green on main and after; not a red test): unchanged behaviour without pagination, and the dry runs never page.
  "Guards (HEL-1900)" should {
    "store no pagination and make exactly one request on a run when the root has none (guard)" in {
      val name    = s"unpaged-${UUID.randomUUID()}"
      val applied = await(proposalService.apply(proposalJson(name, None).convertTo[PipelineProposal], owner)).toOption.get
      storedPagination(name) shouldBe None
      log.clear()
      val run = await(runService.submit(PipelineId(applied.pipeline.id), isDry = false, owner)).toOption.get
      log.asScala.toVector should have size 1
      ids(run.rows) shouldBe Vector(1, 2)
    }

    "make exactly one request in analyze and exactly one in validate with pagination set (guard)" in {
      val proposal = proposalJson(s"dry-${UUID.randomUUID()}", Some(paging)).convertTo[PipelineProposal]
      log.clear()
      await(pipelineService.analyzeProposal(proposal, owner)) shouldBe a[Right[_, _]]
      log.asScala.toVector should have size 1
      log.clear()
      await(proposalService.validate(proposal, owner)) shouldBe a[Right[_, _]]
      log.asScala.toVector should have size 1
    }
  }
}
