package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateConnectorRequest, CreateSourceRequest, CreateSourceResponse, RestApiConfigPayload, UpdateConnectorRequest}
import com.helio.api.routes.googlesheets.StubGoogleTokenClient
import com.helio.domain.connectors.{ConnectorResolveContext, RestApiConnectorDriver}
import com.helio.domain.features.FeatureFlagResolver
import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialRepository, UserRepository}
import com.helio.infrastructure.persistence.googlesheets.GoogleSheetsGrantRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.services.ServiceError
import com.helio.services.auth.{AuthRefusalKind, EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsTokenWiring}
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.FeatureFlagTestSupport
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
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.{Base64, UUID}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2216 D3/D4/D5/D10: every Sheets read decides on the CONNECTOR OWNER's tier, through the gate `GoogleSheetsTokenWiring.build` builds
 *  (a spec that wired its own fake token source would not count as coverage), and the caller's own writes (connector create, source create)
 *  are refused for the caller's tier. Real driver, real token provider with a stub Google client, a local stub playing the Sheets API.
 *  A refused read must reach neither the token provider nor Google. */
class FeatureFlagSheetsReadSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "feature-flag-sheets-read-spec")
  private implicit val ec: ExecutionContext              = typedSystem.executionContext

  private val googleCalls = new ConcurrentLinkedQueue[String]()
  private var binding: Http.ServerBinding = _
  private def sheetsBase: String          = s"http://localhost:${binding.localAddress.getPort}/v4"

  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var ctx: DbContext                     = _
  private var credentials: ConnectorCredentialRepository = _
  private var grants: GoogleSheetsGrantRepository = _
  private var connectorRepo: ConnectorRepository = _
  private var dataSourceRepo: DataSourceRepository = _
  private var userRepo: UserRepository = _

  private val clock = new Clock { override def now(): Instant = Instant.parse("2026-12-18T12:00:00Z") }
  private val stub  = new StubGoogleTokenClient("https://api.helio.test/cb")

  private val OwnerTierId = UUID.randomUUID().toString
  private val FreeId      = UUID.randomUUID().toString
  private val ownerTier   = AuthenticatedUser(UserId(OwnerTierId))
  private val free        = AuthenticatedUser(UserId(FreeId))

  /** One independently wired service set over the shared database, with `resolver` deciding. */
  private final class Rig(resolver: FeatureFlagResolver, tierLookup: UserId => Future[Option[UserTier]] = id => userRepo.findById(id).map(_.map(_.tier))) {
    val wiring: GoogleSheetsTokenWiring = GoogleSheetsTokenWiring.build(credentials, grants, stub, clock, resolver, tierLookup)
    val blocked = (host: String, addr: InetAddress) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    val driver = new RestApiConnectorDriver(
      connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = Some(credentials), isBlocked = blocked,
      tokenSource = Some(wiring.tokenSource), sheetsBaseUrl = sheetsBase
    )
    // Writes are gated on the CALLER's tier: this lookup is the same helper (one shared FeatureGate), a real user read.
    val gate: FeatureGate = new FeatureGate(resolver, id => userRepo.findById(id).map(_.map(_.tier)))
    val sourceService    = new SourceService(dataSourceRepo, driver, connectorRepo = connectorRepo, featureGate = gate)
    val connectorService = new ConnectorEntityService(connectorRepo, isBlocked = blocked, sheetsBaseUrl = sheetsBase, featureGate = gate)
  }

  private def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind { req =>
      googleCalls.add(req.uri.path.toString)
      Future.successful(HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, """{"range":"'T'!A1","values":[["name","qty"],["a",1],["b",2]]}""")))
    }, 10.seconds)
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db  = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx = new DbContext(db, db)
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(
      new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2216-key"))
    )
    credentials    = new ConnectorCredentialRepository(ctx, backend)
    connectorRepo  = new ConnectorRepository(ctx, credentials)
    dataSourceRepo = new DataSourceRepository(ctx)
    grants         = new GoogleSheetsGrantRepository(ctx, credentials)
    userRepo       = new UserRepository(db)
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at, tier) VALUES ($OwnerTierId::uuid, ${s"$OwnerTierId@hel2216.test"}, now(), 'owner')""",
      sqlu"""INSERT INTO users (id, email, created_at, tier) VALUES ($FreeId::uuid, ${s"$FreeId@hel2216.test"}, now(), 'free')"""
    )))
    List(ownerTier, free).foreach(u => await(grants.storeGrant(u.id, StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1, clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly)))
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
    super.afterAll()
  }

  // Lazy: a rig needs the Sheets stub's port and the database `beforeAll` starts.
  private lazy val on        = new Rig(FeatureFlagTestSupport.sheetsOn)
  private lazy val ownerOnly = new Rig(FeatureFlagTestSupport.sheetsOwnerOnly)
  private lazy val off       = new Rig(FeatureFlagTestSupport.sheetsOff)

  private def sheetsConnector(rig: Rig, user: AuthenticatedUser): Connector = {
    val config = JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))
    await(rig.connectorService.create(CreateConnectorRequest("Sheets", DataSourceKind.RestApi, sheetsBase, Some(config), ""), user)).toOption.get
  }

  private def createSource(rig: Rig, c: Connector, user: AuthenticatedUser, name: String): Either[ServiceError, CreateSourceResponse] = {
    val params = Map("spreadsheetId" -> "1AbC", "tab" -> "T", "range" -> "A1:B3")
    await(rig.sourceService.createRest(CreateSourceRequest(name, DataSourceKind.RestApi, RestApiConfigPayload(connectorId = Some(c.id.value), parameters = Some(params)), None), user))
  }

  private def sourceCount(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT COUNT(*) FROM data_sources".as[Int].head))
  }
  private def connectorCount(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT COUNT(*) FROM connectors".as[Int].head))
  }

  private def isFeatureOff(e: ServiceError): Boolean = e match {
    case ServiceError.AuthRefused(r) => r.code == "FEATURE_OFF" && r.kind == AuthRefusalKind.FeatureOff
    case _                           => false
  }

  private def noGoogleContact(): Unit = {
    googleCalls.size shouldBe 0
    stub.refreshCalls.size shouldBe 0
  }

  "with Sheets on for the owner tier only" should {
    "let an owner-tier user create the connector and a source, and read with that user's token" in {
      googleCalls.clear()
      val c       = sheetsConnector(ownerOnly, ownerTier)
      val created = createSource(ownerOnly, c, ownerTier, "Owner sheet").toOption.get
      created.fetchError shouldBe None
      googleCalls.size shouldBe 1
    }

    "refuse a free user's connector create with 403 FEATURE_OFF and store nothing (D4.3)" in {
      val before = connectorCount()
      val config = JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))
      val result = await(ownerOnly.connectorService.create(CreateConnectorRequest("Nope", DataSourceKind.RestApi, sheetsBase, Some(config), ""), free))
      isFeatureOff(result.left.toOption.get) shouldBe true
      connectorCount() shouldBe before
    }

    "refuse a connector create that only names the brand, for a free user" in {
      val before = connectorCount()
      val config = JsObject("authType" -> JsString("oauth2"), "brand" -> JsString("google_sheets"), "oauthProvider" -> JsString("google_sheets"))
      val result = await(ownerOnly.connectorService.create(CreateConnectorRequest("Nope", DataSourceKind.RestApi, sheetsBase, Some(config), ""), free))
      isFeatureOff(result.left.toOption.get) shouldBe true
      connectorCount() shouldBe before
    }

    "still create a connector that is not a Sheets one for a free user" in {
      val config = JsObject("authType" -> JsString("none"))
      await(ownerOnly.connectorService.create(CreateConnectorRequest("Plain", DataSourceKind.RestApi, "https://api.example.com", Some(config), ""), free)).isRight shouldBe true
    }

    "refuse a PATCH of a stored Sheets connector that changes its config, for a free user, and keep a name-only edit allowed" in {
      val c = sheetsConnector(on, free)
      val renamed = await(ownerOnly.connectorService.update(c.id, UpdateConnectorRequest(name = Some("Renamed"), baseUrl = None, config = None), free))
      renamed.isRight shouldBe true
      val config = JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"), "brand" -> JsString("google_sheets"))
      val changed = await(ownerOnly.connectorService.update(c.id, UpdateConnectorRequest(name = None, baseUrl = None, config = Some(config)), free))
      isFeatureOff(changed.left.toOption.get) shouldBe true
    }

    "refuse a source create on a Sheets connector for a free user before the row is written (D4.4)" in {
      val c      = sheetsConnector(on, free)
      val before = sourceCount()
      googleCalls.clear()
      isFeatureOff(createSource(ownerOnly, c, free, "Refused").left.toOption.get) shouldBe true
      sourceCount() shouldBe before
      googleCalls.size shouldBe 0
    }

    "decide a read on the CONNECTOR OWNER's tier, whoever is looking (D3): a free owner's connector is refused, an owner-tier owner's is read" in {
      val freeConnector  = sheetsConnector(on, free)
      val ownerConnector = sheetsConnector(on, ownerTier)
      def config(c: Connector) = RestApiConfig(connectorId = c.id.value, endpoint = "/spreadsheets/1AbC/values/'T'!A1:B3", rootSelector = Some("values"), rowShape = Some(RowShape.HeaderRow))

      googleCalls.clear(); stub.reset()
      val refused = await(ownerOnly.driver.inferSchema(config(freeConnector), ConnectorResolveContext.Internal))
      refused.left.toOption.get should include("turned off")
      noGoogleContact()

      val served = await(ownerOnly.driver.inferSchema(config(ownerConnector), ConnectorResolveContext.Internal))
      served.isRight shouldBe true
      googleCalls.size shouldBe 1
    }
  }

  "with Sheets off for everyone" should {
    "refuse a refresh of an existing Sheets source, keep its stored schema, and never reach Google or the token provider (D5)" in {
      val c       = sheetsConnector(on, ownerTier)
      val created = createSource(on, c, ownerTier, "Existing").toOption.get
      created.fetchError shouldBe None
      val id     = DataSourceId(created.source.id)
      val before = await(dataSourceRepo.findByIdInternal(id)).get.inferredSchema
      before should not be empty

      googleCalls.clear(); stub.reset()
      val refreshed = await(off.sourceService.refresh(id, ownerTier))
      refreshed.left.toOption.get.message should include("Google Sheets is turned off for this account. The source and its data are kept.")
      noGoogleContact()
      await(dataSourceRepo.findByIdInternal(id)).get.inferredSchema shouldBe before
    }

    "refuse a preview the same way" in {
      val c       = sheetsConnector(on, ownerTier)
      val created = createSource(on, c, ownerTier, "Previewed").toOption.get
      googleCalls.clear(); stub.reset()
      val previewed = await(off.sourceService.preview(DataSourceId(created.source.id), ownerTier))
      previewed.left.toOption.get.message should include("turned off")
      noGoogleContact()
    }

    "refuse a connector create and a source create for an owner-tier user (D4)" in {
      val config = JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))
      isFeatureOff(await(off.connectorService.create(CreateConnectorRequest("Off", DataSourceKind.RestApi, sheetsBase, Some(config), ""), ownerTier)).left.toOption.get) shouldBe true
      val c = sheetsConnector(on, ownerTier)
      isFeatureOff(createSource(off, c, ownerTier, "Off source").left.toOption.get) shouldBe true
    }

    "leave deleting a Sheets connector allowed" in {
      val c = sheetsConnector(on, ownerTier)
      await(off.connectorService.delete(c.id, ownerTier)).isRight shouldBe true
    }
  }

  "a tier lookup that fails" should {
    "fail the read closed with the curated message and never reach Google" in {
      val rig = new Rig(FeatureFlagTestSupport.sheetsOn, _ => Future.failed(new RuntimeException("users table is down")))
      val c   = sheetsConnector(on, ownerTier)
      val cfg = RestApiConfig(connectorId = c.id.value, endpoint = "/spreadsheets/1AbC/values/'T'!A1:B3", rootSelector = Some("values"), rowShape = Some(RowShape.HeaderRow))
      googleCalls.clear(); stub.reset()
      val result = await(rig.driver.inferSchema(cfg, ConnectorResolveContext.Internal))
      result.isLeft shouldBe true
      result.left.toOption.get should not include "users table is down"
      noGoogleContact()
    }

    "fail a missing user closed too" in {
      val rig = new Rig(FeatureFlagTestSupport.sheetsOn, _ => Future.successful(None))
      val c   = sheetsConnector(on, ownerTier)
      val cfg = RestApiConfig(connectorId = c.id.value, endpoint = "/spreadsheets/1AbC/values/'T'!A1:B3", rootSelector = Some("values"), rowShape = Some(RowShape.HeaderRow))
      googleCalls.clear(); stub.reset()
      await(rig.driver.inferSchema(cfg, ConnectorResolveContext.Internal)).isLeft shouldBe true
      noGoogleContact()
    }
  }
}
