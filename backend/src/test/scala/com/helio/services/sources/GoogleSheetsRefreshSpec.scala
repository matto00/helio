package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateConnectorRequest, CreateSourceRequest, CreateSourceResponse, RestApiConfigPayload}
import com.helio.api.routes.googlesheets.StubGoogleTokenClient
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.googlesheets.GoogleSheetsGrantRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsTokenWiring}
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.{FeatureFlagTestSupport, StoredColumns}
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
import java.util.concurrent.ConcurrentHashMap
import java.util.{Base64, UUID}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-518: refresh, empty range, tab and blank-cell behaviour of a Sheets source, end to end over embedded Postgres and a stub that plays the Sheets
 *  API (no Google account or network). The stub answers the body registered for the spreadsheet id, so a test can change what a refresh reads. */
class GoogleSheetsRefreshSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "google-sheets-refresh-spec")
  private implicit val ec: ExecutionContext              = typedSystem.executionContext

  private val replies = new ConcurrentHashMap[String, HttpResponse]()
  private def ok(json: String): HttpResponse     = HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, json))
  private def reply(id: String, json: String): Unit = replies.put(id, ok(json))

  private var binding: Http.ServerBinding = _
  private var sheetsBase: String          = _
  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var dataSourceRepo: DataSourceRepository = _
  private var sourceService: SourceService         = _
  private var connectorService: ConnectorEntityService = _

  private val clock   = new Clock { override def now(): Instant = Instant.parse("2026-12-18T12:00:00Z") }
  private val OwnerId = UUID.randomUUID().toString
  private val owner   = AuthenticatedUser(UserId(OwnerId))

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(req => Future.successful(Option(replies.get(req.uri.path.toString.split("/").lift(3).getOrElse(""))).getOrElse(ok("{}")))), 10.seconds)
    sheetsBase = s"http://localhost:${binding.localAddress.getPort}/v4"
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx   = new DbContext(db, db)
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(
      new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel518-key"))
    )
    val credentials   = new ConnectorCredentialRepository(ctx, backend)
    val connectorRepo = new ConnectorRepository(ctx, credentials)
    val grants        = new GoogleSheetsGrantRepository(ctx, credentials)
    dataSourceRepo = new DataSourceRepository(ctx)
    val stub    = new StubGoogleTokenClient("https://api.helio.test/cb")
    val wiring  = GoogleSheetsTokenWiring.build(credentials, grants, stub, clock, FeatureFlagTestSupport.sheetsOn, _ => Future.successful(Some(UserTier.Free)))
    val blocked = (host: String, addr: InetAddress) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    val driver = new RestApiConnectorDriver(
      connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = Some(credentials), isBlocked = blocked,
      tokenSource = Some(wiring.tokenSource), sheetsBaseUrl = sheetsBase
    )
    sourceService    = new SourceService(dataSourceRepo, driver, connectorRepo = connectorRepo, featureGate = FeatureFlagTestSupport.sheetsOnGate)
    connectorService = new ConnectorEntityService(connectorRepo, isBlocked = blocked, sheetsBaseUrl = sheetsBase, featureGate = FeatureFlagTestSupport.sheetsOnGate)
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($OwnerId::uuid, ${s"$OwnerId@hel518.test"}, now())"""))
    await(grants.storeGrant(owner.id, StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1, clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly))
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
    super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  private lazy val connector: Connector = {
    val config = JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))
    await(connectorService.create(CreateConnectorRequest("Sheets", DataSourceKind.RestApi, sheetsBase, Some(config), ""), owner)).toOption.get
  }

  private def create(id: String, params: Map[String, String] = Map("tab" -> "Tab", "range" -> "A1:C10")): Either[ServiceError, CreateSourceResponse] =
    await(sourceService.createRest(CreateSourceRequest(s"Sheet $id", DataSourceKind.RestApi, RestApiConfigPayload(connectorId = Some(connector.id.value), parameters = Some(params + ("spreadsheetId" -> id))), None), owner))

  private def stored(created: CreateSourceResponse): Vector[(String, String)] =
    await(StoredColumns.of(dataSourceRepo, DataSourceId(created.source.id))).map(f => f.name -> f.`type`)

  private def sourceCount(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT COUNT(*) FROM data_sources".as[Int].head))
  }

  private val Numbers = """{"range":"'Tab'!A1:B4","values":[["n","s"],[1,"x"],["","y"],[3,"z"]]}"""

  "a Sheets source with a blank cell inside a numeric column" should {
    "infer an integer column that is nullable, store it as an integer, and read the blank as null" in {
      reply("blank1", Numbers)
      val created = create("blank1").toOption.get
      created.fetchError shouldBe None
      created.inferredSchema.get.fields.map(f => (f.name, f.dataType, f.nullable)) shouldBe Vector(("n", "integer", true), ("s", "string", false))
      stored(created) shouldBe Vector("n" -> "integer", "s" -> "string")
      await(sourceService.refresh(DataSourceId(created.source.id), owner)).isRight shouldBe true
      stored(created) shouldBe Vector("n" -> "integer", "s" -> "string")
      await(sourceService.preview(DataSourceId(created.source.id), owner)).toOption.get.rows.map(_.asJsObject.fields("n")) shouldBe
        Vector(JsNumber(1), JsNull, JsNumber(3))
    }
  }

  "refreshing a Sheets source" should {
    "re-read and replace the stored schema in place, with no second source row" in {
      reply("grow1", """{"values":[["a"],[1]]}""")
      val created = create("grow1").toOption.get
      stored(created) shouldBe Vector("a" -> "integer")
      val before = sourceCount()
      reply("grow1", """{"values":[["a","b"],[1,"x"]]}""")
      await(sourceService.refresh(DataSourceId(created.source.id), owner)).isRight shouldBe true
      stored(created) shouldBe Vector("a" -> "integer", "b" -> "string")
      sourceCount() shouldBe before
    }

    "leave the prior schema intact and answer a curated error when the read fails" in {
      reply("fail1", """{"values":[["a"],[1]]}""")
      val created = create("fail1").toOption.get
      replies.put("fail1", HttpResponse(StatusCodes.InternalServerError, entity = HttpEntity(ContentTypes.`application/json`, """{"error":"boom-secret"}""")))
      val refreshed = await(sourceService.refresh(DataSourceId(created.source.id), owner))
      refreshed.isLeft shouldBe true
      // HEL-2331: a 5xx ends in the fixed text of an unavailable Google, a 503 at the route.
      refreshed.left.toOption.get shouldBe a[ServiceError.ServiceUnavailable]
      refreshed.left.toOption.get.message shouldBe "Google Sheets is unavailable right now; try again shortly"
      stored(created) shouldBe Vector("a" -> "integer")
    }

    "replace the stored schema with an empty one when the range comes back with no values" in {
      reply("gone1", """{"values":[["a"],[1]]}""")
      val created = create("gone1").toOption.get
      reply("gone1", """{"range":"'Tab'!A1:C3","majorDimension":"ROWS"}""")
      await(sourceService.refresh(DataSourceId(created.source.id), owner)).isRight shouldBe true
      stored(created) shouldBe Vector.empty
    }
  }

  "creating a Sheets source without a usable tab" should {
    "refuse an omitted tab and a blank tab with a 400 naming tab, and save nothing" in {
      val before = sourceCount()
      Seq(Map("range" -> "A1:C10"), Map("tab" -> "", "range" -> "A1:C10")).foreach { params =>
        val err = create("notab", params).left.toOption.get
        err shouldBe a[ServiceError.BadRequest]
        err.message should include("tab")
      }
      sourceCount() shouldBe before
    }
  }
}
