package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateConnectorRequest, CreateSourceRequest, CreateSourceResponse, RestApiConfigPayload}
import com.helio.api.routes.googlesheets.StubGoogleTokenClient
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.googlesheets.GoogleSheetsGrantRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRootRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.testsupport.StoredColumns
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsTokenWiring}
import com.helio.services.pipelines.{PipelineRunService, PipelineService}
import com.helio.spark.PipelineRunCache
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.FeatureFlagTestSupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.flywaydb.core.Flyway
import org.scalatest.{BeforeAndAfterAll, Suite}
import slick.jdbc.{JdbcBackend, PostgresProfile}

import java.net.InetAddress
import java.nio.file.Paths
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.{Base64, UUID}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-2227: a Sheets connector, a stub that plays the Sheets API and records every request path, an embedded Postgres, and TWO services over the
 *  same repositories: `on` (googleSheets flag on for the caller) and `off` (flag off). Shared by the three HEL-2227 derivation specs. */
trait SheetsDerivationFixture extends BeforeAndAfterAll { this: Suite =>

  protected implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "sheets-derivation-fixture")
  protected implicit val ec: ExecutionContext              = typedSystem.executionContext

  /** Every path the stub Sheets server received, in order. */
  protected val seen = new ConcurrentLinkedQueue[String]()
  protected def seenPaths: Vector[String] = seen.asScala.toVector

  private var binding: Http.ServerBinding = _
  protected var port: Int                 = _
  protected def sheetsBase: String        = s"http://localhost:$port/v4"

  protected var embeddedPostgres: EmbeddedPostgres   = _
  protected var db: JdbcBackend.Database             = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var connectorRepo: ConnectorRepository   = _
  protected var driver: RestApiConnectorDriver       = _
  protected var on: SourceService                    = _
  protected var off: SourceService                   = _
  protected var pipelineService: PipelineService     = _
  protected var pipelineServiceOff: PipelineService  = _
  protected var runService: PipelineRunService       = _
  protected var ctx: DbContext                       = _

  private val clock = new Clock { override def now(): Instant = Instant.parse("2026-12-18T12:00:00Z") }
  protected val ownerId = UUID.randomUUID().toString
  protected val owner   = AuthenticatedUser(UserId(ownerId))
  protected val ValidId = "1AbC-d_9"

  private def handle(req: HttpRequest): Future[HttpResponse] = {
    seen.add(req.uri.path.toString)
    Future.successful(HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, """{"range":"'T'!A1","values":[["name","qty"],["a",1],["b",2]]}""")))
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(handle _), 10.seconds)
    port = binding.localAddress.getPort
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db  = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx = new DbContext(db, db)
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(
      new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2227-key"))
    )
    val credentials = new ConnectorCredentialRepository(ctx, backend)
    connectorRepo   = new ConnectorRepository(ctx, credentials)
    dataSourceRepo  = new DataSourceRepository(ctx)
    val grants      = new GoogleSheetsGrantRepository(ctx, credentials)
    val wiring      = GoogleSheetsTokenWiring.build(credentials, grants, new StubGoogleTokenClient("https://api.helio.test/cb"), clock, FeatureFlagTestSupport.sheetsOn, _ => Future.successful(Some(UserTier.Free)))
    val blocked     = (host: String, addr: InetAddress) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    driver = new RestApiConnectorDriver(
      connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = Some(credentials), isBlocked = blocked,
      tokenSource = Some(wiring.tokenSource), sheetsBaseUrl = sheetsBase
    )
    on  = new SourceService(dataSourceRepo, driver, connectorRepo = connectorRepo, featureGate = FeatureFlagTestSupport.sheetsOnGate)
    off = new SourceService(dataSourceRepo, driver, connectorRepo = connectorRepo, featureGate = FeatureFlagTestSupport.gate(FeatureFlagTestSupport.sheetsOff))
    val dsService = new DataSourceService(dataSourceRepo, new LocalFileSystem(Paths.get("/")))
    def pipelines(src: SourceService) = new PipelineService(
      new PipelineRepository(ctx, dataSourceRepo), new PipelineStepRepository(ctx), dataSourceRepo, connector = driver, outputRepo = new OutputRepository(ctx),
      pipelineRootRepo = new PipelineRootRepository(ctx), sourceService = src, dataSourceService = dsService
    )
    runService = new PipelineRunService(
      new PipelineRepository(ctx, dataSourceRepo), new PipelineStepRepository(ctx), dataSourceRepo, new PipelineRunRepository(ctx),
      new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = driver,
      isBlocked = blocked, outputRepo = new OutputRepository(ctx), nodeSnapshotRepo = new NodeSnapshotRepository(ctx)
    )
    pipelineService    = pipelines(on)
    pipelineServiceOff = pipelines(off)
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"$ownerId@hel2227.test"}, now())"""))
    await(grants.storeGrant(owner.id, StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1, clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly))
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
    super.afterAll()
  }

  protected lazy val sheetsConnector: Connector = {
    import spray.json._
    val config  = JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))
    val service = new ConnectorEntityService(connectorRepo, sheetsBaseUrl = sheetsBase, featureGate = FeatureFlagTestSupport.sheetsOnGate,
      isBlocked = (host: String, addr: InetAddress) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr))
    await(service.create(CreateConnectorRequest("Sheets", DataSourceKind.RestApi, sheetsBase, Some(config), ""), owner)).toOption.get
  }

  protected def sheetsParams(range: String = "A1:B3", tab: String = "Tab", id: String = ValidId): Map[String, String] =
    Map("spreadsheetId" -> id, "tab" -> tab, "range" -> range)

  /** A Sheets source created through the real create path (flag on). */
  protected def createSheets(range: String = "A1:B3", name: String = "Sheet"): CreateSourceResponse = {
    val payload = RestApiConfigPayload(connectorId = Some(sheetsConnector.id.value), parameters = Some(sheetsParams(range)))
    val created = await(on.createRest(CreateSourceRequest(name, DataSourceKind.RestApi, payload, None), owner)).toOption.get
    seen.clear()
    created
  }

  protected def storedRest(id: String): RestSource = await(StoredColumns.attach(dataSourceRepo, await(dataSourceRepo.findByIdInternal(DataSourceId(id))))).get.asInstanceOf[RestSource]

  /** The endpoint the derivation produces for `range` (tab "Tab", the default id). */
  protected def derivedEndpoint(range: String): String = s"/spreadsheets/$ValidId/values/'Tab'!$range"
}
