package com.helio.services.sources

import com.helio.api.ApiRoutes
import com.helio.api.protocols.sources.{CreateConnectorRequest, CreateSourceRequest, CreateSourceResponse, RestApiConfigPayload}
import com.helio.api.routes.googlesheets.StubGoogleTokenClient
import com.helio.domain.connectors.{ConnectorResolveContext, GoogleSheetsMessages, RestApiConnectorDriver}
import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.{ApiTokenRepository, ConnectorCredentialRepository, ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.googlesheets.GoogleSheetsGrantRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsSettings, GoogleSheetsTokenWiring}
import com.helio.services.pipelines.PipelineRunService
import com.helio.services.ServiceError
import com.helio.spark.PipelineRunCache
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{FeatureFlagTestSupport, StoredColumns}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.{Base64, UUID}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-504 5.6 / 5.7 / 5.8: a Sheets source created and run for real (embedded Postgres, the real driver, the real HEL-492 token provider with a
 *  stub Google token client) against a local stub that plays the Sheets API. No Google account, token or network is involved. */
class GoogleSheetsSourceFlowSpec extends AnyWordSpec with Matchers with Eventually with BeforeAndAfterAll {

  implicit override val patienceConfig: PatienceConfig = PatienceConfig(timeout = 10.seconds, interval = 20.millis)

  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "google-sheets-source-flow-spec")
  private implicit val ec: ExecutionContext              = typedSystem.executionContext

  private final case class Seen(path: String, query: String, authorization: Option[String])
  private val seen = new ConcurrentLinkedQueue[Seen]()

  private var binding: Http.ServerBinding = _
  private var port: Int                   = _
  private def sheetsBase: String          = s"http://localhost:$port/v4"

  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var dataSourceRepo: DataSourceRepository = _
  private var connectorRepo: ConnectorRepository = _
  private var grants: GoogleSheetsGrantRepository = _
  private var wiring: GoogleSheetsTokenWiring     = _
  private var driver: RestApiConnectorDriver      = _
  private var sourceService: SourceService        = _
  private var connectorService: ConnectorEntityService = _
  private var runService: PipelineRunService      = _
  private var credentials: ConnectorCredentialRepository = _
  private var ctx: DbContext                      = _

  private val clock = new Clock { override def now(): Instant = Instant.parse("2026-12-18T12:00:00Z") }
  private val stub  = new StubGoogleTokenClient("https://api.helio.test/cb")

  private val OwnerId     = UUID.randomUUID().toString
  private val NoGrantId   = UUID.randomUUID().toString
  private val owner       = AuthenticatedUser(UserId(OwnerId))
  private val noGrantUser = AuthenticatedUser(UserId(NoGrantId))
  private val ValidId     = "1AbC-d_9"

  /** A sheet of `columns` named `col1`..., then `rows` empty rows (Google trims trailing empty cells). */
  private def sheetOf(columns: Int, rows: Int): HttpResponse = {
    val header = (1 to columns).map(i => s""""col$i"""").mkString("[", ",", "]")
    HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, s"""{"range":"'S'!A1","values":[$header${",[]" * rows}]}"""))
  }

  private def handle(req: HttpRequest): Future[HttpResponse] = {
    val auth = req.headers.find(_.lowercaseName == "authorization").map(_.value)
    seen.add(Seen(req.uri.path.toString, req.uri.rawQueryString.getOrElse(""), auth))
    val id = req.uri.path.toString.split("/").lift(3).getOrElse("")
    val response = id match {
      case "denied" => HttpResponse(StatusCodes.Unauthorized, entity = HttpEntity(ContentTypes.`application/json`, s"""{"error":"rejected ${auth.getOrElse("")}"}"""))
      case "broken" => HttpResponse(StatusCodes.Conflict, entity = HttpEntity(ContentTypes.`application/json`, s"""{"error":"rejected ${auth.getOrElse("")}"}"""))
      case "empty"  => HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, """{"range":"'Tab'!A1:C3","majorDimension":"ROWS"}"""))
      case "mixed"  => HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, """{"values":[["name","qty","a2","a10","Zip"],["a",1,"x","","z"],["b",2,"x","y"]]}"""))
      case "wide"   => sheetOf(columns = 1001, rows = 1)
      case "heavy"  => sheetOf(columns = 800, rows = 1000)
      case _ =>
        HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, """{"range":"'Q1 Sales'!A1:C4","values":[["name","qty","paid"],["a",1,true],["b",2.5],["c",3,false]]}"""))
    }
    Future.successful(response)
  }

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
      new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel504-flow-key"))
    )
    credentials    = new ConnectorCredentialRepository(ctx, backend)
    connectorRepo  = new ConnectorRepository(ctx, credentials)
    dataSourceRepo = new DataSourceRepository(ctx)
    grants         = new GoogleSheetsGrantRepository(ctx, credentials)
    // HEL-2216 D2b: Sheets is off by default; this spec exercises Sheets, so it passes an explicit Sheets-on resolver as set-up.
    wiring         = GoogleSheetsTokenWiring.build(credentials, grants, stub, clock, FeatureFlagTestSupport.sheetsOn, _ => Future.successful(Some(UserTier.Free)))
    val blocked = (host: String, addr: InetAddress) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    driver = new RestApiConnectorDriver(
      connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = Some(credentials), isBlocked = blocked,
      tokenSource = Some(wiring.tokenSource), sheetsBaseUrl = sheetsBase
    )
    sourceService    = new SourceService(dataSourceRepo, driver, connectorRepo = connectorRepo, featureGate = FeatureFlagTestSupport.sheetsOnGate)
    connectorService = new ConnectorEntityService(connectorRepo, isBlocked = blocked, sheetsBaseUrl = sheetsBase, featureGate = FeatureFlagTestSupport.sheetsOnGate)
    runService = new PipelineRunService(
      new PipelineRepository(ctx, dataSourceRepo), new PipelineStepRepository(ctx), dataSourceRepo, new PipelineRunRepository(ctx),
      new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = driver,
      isBlocked = blocked, outputRepo = new OutputRepository(ctx), nodeSnapshotRepo = new NodeSnapshotRepository(ctx)
    )
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($OwnerId::uuid, ${s"$OwnerId@hel504.test"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($NoGrantId::uuid, ${s"$NoGrantId@hel504.test"}, now())"""
    )))
    await(grants.storeGrant(owner.id, StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1, clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly))
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
    super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  private def sheetsConnector(user: AuthenticatedUser): Connector = {
    val config = JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))
    val request = CreateConnectorRequest("Sheets", DataSourceKind.RestApi, sheetsBase, Some(config), "")
    await(connectorService.create(request, user)).toOption.get
  }

  private def create(c: Connector, user: AuthenticatedUser, id: String = ValidId, tab: String = "Q1 Sales", range: String = "A1:C10", name: String = "Sheet"): Either[ServiceError, CreateSourceResponse] = {
    seen.clear()
    val params = Map("spreadsheetId" -> id, "tab" -> tab, "range" -> range)
    await(sourceService.createRest(CreateSourceRequest(name, DataSourceKind.RestApi, RestApiConfigPayload(connectorId = Some(c.id.value), parameters = Some(params)), None), user))
  }

  private lazy val ownerConnector: Connector = sheetsConnector(owner)
  private def sourceCount(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT COUNT(*) FROM data_sources".as[Int].head))
  }

  "creating a Sheets source" should {
    "read the range with the owner's token, derive the request and store the inferred schema" in {
      val created = create(ownerConnector, owner).toOption.get
      created.fetchError shouldBe None
      // The schema engine lists columns by name; a column holding 1 and 2.5 is a float.
      created.inferredSchema.get.fields.map(f => f.name -> f.dataType) shouldBe Vector("name" -> "string", "paid" -> "boolean", "qty" -> "float")
      val request = seen.asScala.head
      request.path shouldBe s"/v4/spreadsheets/$ValidId/values/'Q1%20Sales'!A1:C10"
      Uri.Query(request.query).toMap shouldBe Map("majorDimension" -> "ROWS", "valueRenderOption" -> "UNFORMATTED_VALUE", "dateTimeRenderOption" -> "FORMATTED_STRING")
      request.authorization shouldBe Some(s"Bearer ${StubGoogleTokenClient.AccessToken1}")
      val stored = await(dataSourceRepo.findByIdInternal(DataSourceId(created.source.id))).get
      await(StoredColumns.of(dataSourceRepo, stored.id)).map(_.name) shouldBe Vector("name", "paid", "qty")
      stored.asInstanceOf[RestSource].config.rowShape shouldBe Some(RowShape.HeaderRow)
    }

    "encode a space, a quote and a bang in the tab" in {
      create(ownerConnector, owner, tab = "Bob's Q!1", name = "Quoted").toOption.get.fetchError shouldBe None
      seen.asScala.head.path shouldBe s"/v4/spreadsheets/$ValidId/values/'Bob''s%20Q!1'!A1:C10"
    }

    "create an empty source, with no read error, when Google omits values" in {
      val created = create(ownerConnector, owner, id = "empty", name = "Empty").toOption.get
      created.fetchError shouldBe None
      created.inferredSchema.map(_.fields) shouldBe Some(Vector.empty)
    }

    "keep the source and say Google Sheets is not connected when the owner has no grant" in {
      val theirs = sheetsConnector(noGrantUser)
      val before = sourceCount()
      val created = create(theirs, noGrantUser, name = "No grant").toOption.get
      created.inferredSchema shouldBe None
      created.fetchError.get should include("not connected")
      seen.size shouldBe 0
      sourceCount() shouldBe before + 1
    }

    "refresh a token that expires within 60 seconds and send the refreshed one" in {
      val soon = UUID.randomUUID().toString
      import PostgresProfile.api._
      await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($soon::uuid, ${s"$soon@hel504.test"}, now())"""))
      val user = AuthenticatedUser(UserId(soon))
      await(grants.storeGrant(user.id, StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1, clock.now().plusSeconds(30), GoogleSheetsScopes.Readonly))
      create(sheetsConnector(user), user, name = "Refreshed").toOption.get.fetchError shouldBe None
      seen.asScala.head.authorization shouldBe Some(s"Bearer ${StubGoogleTokenClient.AccessToken2}")
    }

    "refuse a bad parameter with a 400 naming it and save nothing" in {
      val before = sourceCount()
      val err = create(ownerConnector, owner, id = "a/b", name = "Bad").left.toOption.get
      err shouldBe a[ServiceError.BadRequest]
      err.message should include("spreadsheetId")
      create(ownerConnector, owner, tab = "", name = "Bad tab").left.toOption.get.message should include("tab")
      seen.size shouldBe 0
      sourceCount() shouldBe before
    }

    "never put the token in a fetch error, even when Google echoes it" in {
      // HEL-2313, HEL-2331: a `403`, a `429` and a `5xx` are answered with fixed texts, so the redaction proof uses a status that still quotes
      // the reply.
      val created = create(ownerConnector, owner, id = "broken", name = "Broken").toOption.get
      created.fetchError.get should include("[redacted]")
      created.fetchError.get should not include StubGoogleTokenClient.AccessToken1
      created.toString should not include StubGoogleTokenClient.AccessToken1
    }

    "say to reconnect, quoting nothing, when Google answers 401" in {
      // HEL-2331: a refused token is checked only on a grant older than 10 minutes.
      import PostgresProfile.api._
      await(db.run(sqlu"UPDATE google_sheets_grants SET updated_at = now() - interval '11 minutes' WHERE user_id = $OwnerId::uuid")) shouldBe 1
      val created = create(ownerConnector, owner, id = "denied", name = "Denied").toOption.get
      created.fetchError shouldBe Some(GoogleSheetsMessages.Reconnect)
      created.toString should not include StubGoogleTokenClient.AccessToken1
      // HEL-2293: the refused token is refreshed at once, though the read does not wait for it. The shared grant is put back afterwards.
      eventually(await(wiring.provider.accessTokenFor(owner.id)) shouldBe Right(StubGoogleTokenClient.AccessToken2))
      await(grants.storeGrant(owner.id, StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1, clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly))
    }
  }

  "a pipeline run over a Sheets source" should {
    "return the sheet's rows, read with the owner's token" in {
      val created = create(ownerConnector, owner, name = "Run source").toOption.get
      import PostgresProfile.api._
      val pid    = UUID.randomUUID().toString
      val stepId = UUID.randomUUID().toString
      await(db.run(DBIO.seq(
        sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', $OwnerId::uuid, now(), now())""",
        sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, ${created.source.id}, 0)""",
        sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
               VALUES ($stepId, $pid, 0, 'limit', '{"count":2000}', true, now(), now(), NULL, $pid)"""
      )))
      seen.clear()
      val result = await(runService.submit(PipelineId(pid), isDry = false, owner)).fold(e => fail(s"the run was refused: $e"), identity)
      result.rows shouldBe Vector(
        JsObject("name" -> JsString("a"), "qty" -> JsNumber(1), "paid" -> JsBoolean(true)),
        JsObject("name" -> JsString("b"), "qty" -> JsNumber(2.5), "paid" -> JsNull),
        JsObject("name" -> JsString("c"), "qty" -> JsNumber(3), "paid" -> JsBoolean(false))
      )
      seen.asScala.map(_.authorization).toSet shouldBe Set(Some(s"Bearer ${StubGoogleTokenClient.AccessToken1}"))
    }

    // HEL-2285. Five columns: a map of up to four keys keeps the order it was filled in, which would hide a missing sort.
    "have the columns its preview and schema have, the preview in the schema's order, not the sheet's" in {
      val created = create(ownerConnector, owner, id = "mixed", name = "Mixed columns").toOption.get
      val schema  = created.inferredSchema.get.fields.map(_.name).toVector
      schema shouldBe Vector("Zip", "a10", "a2", "name", "qty")

      val shown = await(sourceService.preview(DataSourceId(created.source.id), owner)).fold(e => fail(s"preview failed: $e"), _.rows.map(_.asJsObject))
      shown.map(_.fields.keys.toVector) shouldBe Vector.fill(2)(schema)
      // A cell left blank in the middle of a row, and one Google trimmed off its end.
      shown.map(r => (r.fields("a10"), r.fields("Zip"))) shouldBe Vector((JsNull, JsString("z")), (JsString("y"), JsNull))

      val run = await(runService.submit(PipelineId(pipelineOver(created.source.id)), isDry = false, owner)).fold(e => fail(s"the run was refused: $e"), identity)
      run.rows.flatMap(_.asJsObject.fields.keySet).toSet shouldBe schema.toSet
    }
  }

  private def pipelineOver(sourceId: String): String = {
    import PostgresProfile.api._
    val pid    = UUID.randomUUID().toString
    val stepId = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', $OwnerId::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $sourceId, 0)""",
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
             VALUES ($stepId, $pid, 0, 'limit', '{"count":2000}', true, now(), now(), NULL, $pid)"""
    )))
    pid
  }

  "a sheet over a header-row bound" should {
    def check(sheetId: String, limit: String): Unit = {
      val created = create(ownerConnector, owner, id = sheetId, name = s"Over $sheetId").toOption.get
      created.fetchError.get should include(limit)
      created.inferredSchema shouldBe None
      val source = DataSourceId(created.source.id)

      val refreshed = await(sourceService.refresh(source, owner))
      refreshed.left.toOption.get shouldBe a[ServiceError.UnprocessableEntity]
      refreshed.left.toOption.get.message should include(limit)

      val previewed = await(sourceService.preview(source, owner))
      previewed.left.toOption.get shouldBe a[ServiceError.UnprocessableEntity]

      val run = await(runService.submit(PipelineId(pipelineOver(created.source.id)), isDry = false, owner))
      run.left.toOption.get shouldBe a[ServiceError.UnprocessableEntity]
      run.left.toOption.get.message should include(s"""Source "Over $sheetId"""")

      val config = RestApiConfig(connectorId = ownerConnector.id.value, endpoint = s"/spreadsheets/$sheetId/values/A1", rootSelector = Some("values"), rowShape = Some(RowShape.HeaderRow))
      val tested = await(driver.testConnection(config, ConnectorResolveContext.Owned(owner)))
      tested shouldBe Right(())
      Seq(created.fetchError.get, refreshed.left.toOption.get.message).foreach { text =>
        text should not include "col1"
        text should not include "col2"
      }
    }

    "answer the limit on create, refresh, preview and run, and leave the connection test alone: more columns than allowed" in { check("wide", "1000 columns") }

    "answer the limit on create, refresh, preview and run, and leave the connection test alone: more cells than allowed" in { check("heavy", "750000 cells") }
  }

  private val noSessions: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] = Future.successful(None)
  }

  "the token wiring" should {
    "share one provider between the driver's token source and the grant routes" in {
      wiring.tokenSource.provider should be theSameInstanceAs wiring.provider
      val dsRepo = new DataSourceRepository(ctx)
      val routes = new ApiRoutes(
        new DashboardRepository(ctx), new PanelRepository(ctx), dsRepo,
        new ResourcePermissionRepository(ctx), new LocalFileSystem(Paths.get("/")), driver,
        new UserRepository(db), noSessions, new UserPreferenceRepository(db),
        new PipelineRepository(ctx, dsRepo), new PipelineStepRepository(ctx), new PipelineRunCache(),
        apiTokenRepo = new ApiTokenRepository(ctx),
        auditEventRepo = new AuditEventRepository(ctx),
        dbContext = ctx,
        googleSheets = GoogleSheetsSettings(tokenClient = Some(stub), clock = clock, tokenProvider = Some(wiring.provider), apiBaseUrl = sheetsBase)
      )
      routes.googleSheetsTokenProvider should be theSameInstanceAs wiring.provider
    }
  }
}
