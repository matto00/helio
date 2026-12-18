package com.helio.api.routes.sources

import com.helio.api.{ConnectorMeta, JsonProtocols}
import com.helio.domain.connectors.{ConnectorResolveContext, RestApiConnectorDriver}
import com.helio.domain.model.{AuthenticatedUser, DataSourceKind, RestApiConfig, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.sources.{ConnectorEntityService, ContentSourceSupport}
import com.helio.testkit.{HelioRouteTest, VerifiedEmbeddedPostgres}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, MediaTypes, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.net.InetAddress
import java.security.SecureRandom
import java.util.{Base64, UUID}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1717 task 4.6 (design D8): the owner's done-when against an in-process Linear-style stub. The connector is created through the
 *  REAL `/api/connectors` routes with `Content-Type: application/json` (or `apollo-require-preflight: true`) under `defaultHeaders`;
 *  a source on it is read with the real REST driver (the same call the source routes make). The stub answers `400` to a `/graphql`
 *  request that has neither the JSON content type (POST) nor the preflight header (GET), as Linear does.
 *
 *  THIS WHOLE SPEC IS A GUARD, GREEN ON MAIN: main already stored `defaultHeaders` unvalidated and already sent them, so no leg here
 *  is red before the change. In particular the POST `Content-Type` leg cannot tell the feature from its absence (a header-less JSON
 *  POST also gets data, see the last test), and the stub-400 test is only a control that the stub discriminates. The red tests of this
 *  change are `ConnectorHeadersSpec` and `ConnectorEntityRoutesHeadersSpec` (validation), `RestRequestComposerHeadersSpec` (D2a merge,
 *  D3 Content-Type precedence), `ConnectorAuthShapeSpec` (D4 lenient read) and the jest and Playwright specs (UI).
 *
 *  The source is read through `RestApiConnectorDriver.fetch`, not through a source route: every read path (`fetch`, `fetchInUnit`,
 *  paged reads, dry run, connection test) composes its request in `RestRequestComposer.composeRequest`.
 *
 *  Honest limits: the running app has no egress seam for localhost, so the driver is built on the test-only hostname-keyed seam
 *  (as `RestApiConnectorDriverBodySpec` does) and the guard is not weakened. No real Linear key or host is used; the real-Linear
 *  check is left to the owner. */
class ConnectorCustomHeadersDoneWhenSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres = _
  private var db: JdbcBackend.Database           = _
  private var connectorRepo: ConnectorRepository = _
  private var driver: RestApiConnectorDriver     = _
  private var binding: Http.ServerBinding        = _

  private val ownerId = UUID.randomUUID().toString
  private val user    = AuthenticatedUser(UserId(ownerId))

  private val admitLocalhost: (String, InetAddress) => Boolean =
    (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  private def randomKeyB64(): String = {
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    Base64.getEncoder.encodeToString(bytes)
  }

  private val linearData = """{"data":{"issues":{"nodes":[{"id":"ISS-1"},{"id":"ISS-2"}]}}}"""

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx     = new DbContext(db, db)(routeEc)
    val backend = new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> randomKeyB64(), "CONNECTOR_MASTER_KEY_ID" -> "done-when-key")))
    val credRepo = new ConnectorCredentialRepository(ctx, backend)(routeEc)
    connectorRepo = new ConnectorRepository(ctx, credRepo)(routeEc)
    driver        = new RestApiConnectorDriver(connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = Some(credRepo), isBlocked = admitLocalhost)
    import PostgresProfile.api._
    Await.result(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"d-$ownerId@helio.test"}, now())"""), 10.seconds)

    val linearStub: Route =
      path("graphql") {
        extractRequest { req =>
          def refuse = complete(StatusCodes.BadRequest, HttpEntity(ContentTypes.`application/json`, """{"errors":[{"message":"preflight required"}]}"""))
          def data   = complete(HttpEntity(ContentTypes.`application/json`, linearData))
          if (req.method.value == "POST") {
            if (req.entity.contentType.mediaType == MediaTypes.`application/json`) data else refuse
          } else {
            if (req.headers.exists(h => h.is("apollo-require-preflight") && h.value == "true")) data else refuse
          }
        }
      }
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(linearStub), 10.seconds)
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)
  private def stubUrl: String           = s"http://localhost:${binding.localAddress.getPort}"

  private def routes: Route = {
    implicit val ec: ExecutionContext = routeEc
    new ConnectorEntityRoutes(new ConnectorEntityService(connectorRepo, isBlocked = admitLocalhost), user)(typedSystem).routes
  }

  private def createConnector(name: String, defaultHeaders: JsObject): ConnectorMeta = {
    val body = JsObject(
      "name" -> JsString(name), "kind" -> JsString(DataSourceKind.RestApi), "baseUrl" -> JsString(stubUrl),
      "config" -> JsObject("authType" -> JsString("none"), "defaultHeaders" -> defaultHeaders), "credential" -> JsString("")
    )
    Post("/connectors", body) ~> routes ~> check { status shouldBe StatusCodes.Created; responseAs[ConnectorMeta] }
  }

  private val graphqlPost = """{"query":"{ issues { nodes { id } } }"}"""

  "A Linear-style connector with custom headers" should {
    "POST /graphql and return data when Content-Type: application/json is set under Advanced" in {
      val c      = createConnector("linear-ct", JsObject("Content-Type" -> JsString("application/json")))
      val config = RestApiConfig(connectorId = c.id, endpoint = "/graphql", method = "POST", body = Some(graphqlPost), rootSelector = Some("data.issues.nodes"))
      val Right(json) = await(driver.fetch(config, ConnectorResolveContext.Owned(user))): @unchecked
      json.compactPrint should include("ISS-1")
    }

    "GET /graphql and return data when apollo-require-preflight: true is set" in {
      val c      = createConnector("linear-pf", JsObject("apollo-require-preflight" -> JsString("true")))
      val config = RestApiConfig(connectorId = c.id, endpoint = "/graphql", method = "GET")
      val Right(json) = await(driver.fetch(config, ConnectorResolveContext.Owned(user))): @unchecked
      json.compactPrint should include("ISS-2")
    }

    "fail with the stub's 400 for the same GET source when the connector has no custom headers (control: the stub refuses a header-less GET)" in {
      val c      = createConnector("linear-none", JsObject.empty)
      val config = RestApiConfig(connectorId = c.id, endpoint = "/graphql", method = "GET")
      val result = await(driver.fetch(config, ConnectorResolveContext.Owned(user)))
      result.isLeft shouldBe true
      result.left.toOption.get should include("400")
    }

    "keep a connector with no defaultHeaders key at all reading as before (a POST with a body still sends application/json)" in {
      val body = JsObject(
        "name" -> JsString("linear-legacy"), "kind" -> JsString(DataSourceKind.RestApi), "baseUrl" -> JsString(stubUrl),
        "config" -> JsObject("authType" -> JsString("none")), "credential" -> JsString("")
      )
      val c = Post("/connectors", body) ~> routes ~> check { status shouldBe StatusCodes.Created; responseAs[ConnectorMeta] }
      val config = RestApiConfig(connectorId = c.id, endpoint = "/graphql", method = "POST", body = Some(graphqlPost))
      await(driver.fetch(config, ConnectorResolveContext.Owned(user))).isRight shouldBe true
    }
  }
}
