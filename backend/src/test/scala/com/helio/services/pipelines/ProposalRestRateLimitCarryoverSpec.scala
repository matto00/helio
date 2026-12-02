package com.helio.services.pipelines

import com.helio.api.http.{AccessCheckerImpl, ResourceType => AclResourceType, ResourceTypeRegistry}
import com.helio.api.protocols.pipelines.PipelineProposal
import com.helio.api.protocols.proposals.CombinedProposalProtocol
import com.helio.api.protocols.sources.{CreateSourceRequest, RestApiConfigPayload}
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
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.{OutputControlsValidator, PanelService}
import com.helio.services.proposals.{CombinedProposalService, DashboardProposalService}
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.sources.{ContentSourceSupport, DataSourceService, SourceService}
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

/** HEL-597: a REST source created directly, or authored by a pipeline proposal, keeps its `rateLimit` in the stored config, and a malformed one is a 400.
 *  Real services over embedded Postgres and a local stub, the real `RestApiConnectorDriver`. Every
 *  request below starts from wire JSON, as a client or the model sends it. */
class ProposalRestRateLimitCarryoverSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll with TempDirectorySupport with CombinedProposalProtocol {

  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "proposal-rest-ratelimit-carryover-spec")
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
    val dataSourceService = new DataSourceService(dataSourceRepo, new LocalFileSystem(newTempDir("proposal-rest-ratelimit-carryover")))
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

  private val limit = """{"maxRetries":2,"maxWaitSeconds":30,"retryOn503":true,"minIntervalMs":250}"""

  private def storedRateLimit(sourceName: String): Option[JsValue] = {
    import PostgresProfile.api._
    val cfg = await(db.run(sql"SELECT config FROM data_sources WHERE owner_id = $ownerId::uuid AND name = $sourceName".as[String])).head
    cfg.parseJson.asJsObject.fields.get("rateLimit")
  }

  private def rootJson(name: String, rateLimit: Option[String]): String = {
    val rl = rateLimit.fold("")(p => s""","rateLimit":$p""")
    s"""{"type":"rest_api","name":"$name","config":{"url":"http://localhost:$port/pages","method":"GET"$rl}}"""
  }

  private def proposalJson(name: String, rateLimit: Option[String]): JsValue =
    s"""{"pipelineName":"$name","roots":[${rootJson(name, rateLimit)}],"steps":[],"outputs":[]}""".parseJson

  private def payload(json: String): RestApiConfigPayload = json.parseJson.convertTo[RestApiConfigPayload](restApiConfigPayloadFormat)

  "A pipeline proposal REST root with a rateLimit (HEL-597)" should {
    "store it on the created source for a bare url" in {
      val name = s"rl-url-${UUID.randomUUID()}"
      await(proposalService.apply(proposalJson(name, Some(limit)).convertTo[PipelineProposal], owner)) shouldBe a[Right[_, _]]
      storedRateLimit(name) shouldBe Some(limit.parseJson)
    }

    "store it on the created source for a connectorId root" in {
      val name      = s"rl-connector-${UUID.randomUUID()}"
      val cfg       = ConnectorAuthShape.encode(ConnectorAuthShape(authType = "none"))
      val connector = await(connectorRepo.create(owner.id, s"stub-$name", DataSourceKind.RestApi, s"http://localhost:$port", cfg, "", s"cred-$name"))
      val root      = s"""{"type":"rest_api","name":"$name","config":{"connectorId":"${connector.id.value}","endpoint":"/pages","method":"GET","rateLimit":$limit}}"""
      val proposal  = s"""{"pipelineName":"$name","roots":[$root],"steps":[],"outputs":[]}""".parseJson.convertTo[PipelineProposal]
      await(proposalService.apply(proposal, owner)) shouldBe a[Right[_, _]]
      storedRateLimit(name) shouldBe Some(limit.parseJson)
    }

    "store no rateLimit key when none was sent" in {
      val name = s"rl-none-${UUID.randomUUID()}"
      await(proposalService.apply(proposalJson(name, None).convertTo[PipelineProposal], owner)) shouldBe a[Right[_, _]]
      storedRateLimit(name) shouldBe None
    }
  }

  "A direct REST source create with a rateLimit (HEL-597)" should {
    "store it for a bare url" in {
      val name = s"rl-direct-url-${UUID.randomUUID()}"
      val req  = CreateSourceRequest(name, DataSourceKind.RestApi, payload(s"""{"url":"http://localhost:$port/pages","rateLimit":$limit}"""), None)
      await(sourceService.createRest(req, owner)) shouldBe a[Right[_, _]]
      storedRateLimit(name) shouldBe Some(limit.parseJson)
    }

    "store it for a connectorId" in {
      val name      = s"rl-direct-connector-${UUID.randomUUID()}"
      val cfg       = ConnectorAuthShape.encode(ConnectorAuthShape(authType = "none"))
      val connector = await(connectorRepo.create(owner.id, s"stub-$name", DataSourceKind.RestApi, s"http://localhost:$port", cfg, "", s"cred-$name"))
      val req       = CreateSourceRequest(name, DataSourceKind.RestApi, payload(s"""{"connectorId":"${connector.id.value}","endpoint":"/pages","rateLimit":$limit}"""), None)
      await(sourceService.createRest(req, owner)) shouldBe a[Right[_, _]]
      storedRateLimit(name) shouldBe Some(limit.parseJson)
    }
  }

  private val badCases = Vector(
    """{"maxRetries":11}"""              -> "rateLimit.maxRetries must be an integer from 0 to 10",
    """{"maxRetries":2,"retries":5}"""    -> "rateLimit.retries is not accepted"
  )

  private def badMessage[T](f: Future[Either[ServiceError, T]]): String =
    await(f) match {
      case Left(err: ServiceError.BadRequest) => err.message
      case other                              => fail(s"expected a BadRequest, got $other")
    }

  "A malformed rateLimit (HEL-597)" should {
    badCases.foreach { case (bad, expected) =>
      s"be refused on an inline proposal root by validate, analyze and apply, creating nothing ($bad)" in {
        val proposal = proposalJson(s"bad-${UUID.randomUUID()}", Some(bad)).convertTo[PipelineProposal]
        badMessage(proposalService.validate(proposal, owner)) shouldBe s"roots[0].config: $expected"
        badMessage(pipelineService.analyzeProposal(proposal, owner)) shouldBe s"roots[0].config: $expected"
        badMessage(proposalService.apply(proposal, owner)) shouldBe s"roots[0].config: $expected"
      }

      s"be refused by analyze on the connectorId branch ($bad)" in {
        val connectorProposal = s"""{"pipelineName":"c","roots":[{"type":"rest_api","name":"c","config":{"connectorId":"00000000-0000-0000-0000-0000000000aa","endpoint":"/pages","rateLimit":$bad}}],"steps":[],"outputs":[]}""".parseJson
        badMessage(pipelineService.analyzeProposal(connectorProposal.convertTo[PipelineProposal], owner)) shouldBe s"roots[0].config: $expected"
      }

      s"be a 400 on a direct create (bare url) and on infer and test, whatever the path ($bad)" in {
        val name   = s"bad-direct-${UUID.randomUUID()}"
        val before = count("data_sources")
        val body = payload(s"""{"url":"http://localhost:$port/pages","rateLimit":$bad}""")
        badMessage(sourceService.createRest(CreateSourceRequest(name, DataSourceKind.RestApi, body, None), owner)) shouldBe expected
        badMessage(sourceService.inferRest(body, owner)) shouldBe expected
        badMessage(sourceService.testRest(body, owner)) shouldBe expected
        val byConnector = payload(s"""{"connectorId":"00000000-0000-0000-0000-0000000000aa","endpoint":"/pages","rateLimit":$bad}""")
        badMessage(sourceService.createRest(CreateSourceRequest(name, DataSourceKind.RestApi, byConnector, None), owner)) shouldBe expected
        badMessage(sourceService.inferRest(byConnector, owner)) shouldBe expected
        count("data_sources") shouldBe before
      }
    }
  }

  private def count(table: String): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT count(*) FROM #$table WHERE owner_id = $ownerId::uuid".as[Int])).head
  }

  "A rateLimit on an infer or test request (HEL-597)" should {
    "be validated and then dropped, with one request and nothing persisted" in {
      val before = count("data_sources")
      log.clear()
      val body = payload(s"""{"url":"http://localhost:$port/pages","rateLimit":$limit}""")
      await(sourceService.inferRest(body, owner)) shouldBe a[Right[_, _]]
      log.asScala.toVector should have size 1
      count("data_sources") shouldBe before
    }
  }
}
