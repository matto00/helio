package com.helio.api.routes.sources

import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.api._
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives._
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.domain.connectors.RestApiConnectorDriver
import org.apache.pekko.util.ByteString
import com.helio.infrastructure.persistence.{Database, DbContext}
import com.helio.domain.engine.SchemaField
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialRepository, ResourcePermissionRepository}
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.sources.ContentSourceSupport
import com.helio.testsupport.PdfFixtures
import scala.concurrent.Future
import com.helio.testsupport.JsonSchemaValidation
import spray.json._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.nio.file.Files
import java.sql.Timestamp
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import javax.imageio.ImageIO
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt

/** HEL-1977: shared lifecycle, fixtures and helpers of [[DataSourceRoutesSpec]] (lifecycle: embedded Postgres, local test server, repositories, test user), moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait DataSourceRoutesLifecycle extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres            = _
  protected var db: JdbcBackend.Database                      = _
  protected var dataSourceRepo: DataSourceRepository          = _
  protected var permissionRepo: ResourcePermissionRepository  = _
  protected var fileSystem: LocalFileSystem                   = _
  protected var connectorRepo: ConnectorRepository            = _

  // Local test server for text-source URL-ingestion route tests (HEL-215).
  protected var testServerBinding: Http.ServerBinding = _
  protected var testServerPort: Int                   = _
  protected def textUrlFor(path: String): String = s"http://localhost:$testServerPort/$path"
  // HEL-214: PDF connector URL-ingestion route tests share the same test
  // server / port as the text-connector routes above.
  protected def pdfUrlFor(path: String): String = s"http://localhost:$testServerPort/$path"

  /** Encode a real in-memory PNG via `ImageIO` (JDK-standard) so image route
   *  tests exercise the actual decode path. */
  protected def validPngBytes(width: Int = 4, height: Int = 3): Array[Byte] = {
    val image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    val out    = new ByteArrayOutputStream()
    ImageIO.write(image, "png", out)
    out.toByteArray
  }

  // SSRF guard (HEL-215 cycle-2 fix, DNS-rebinding TOCTOU closed in cycle 3):
  // see the identical override in `DataSourceServiceSupport` for the full
  // rationale — admits only the literal "localhost" host string this suite's
  // own test server uses, past the (hostname-keyed) `isBlocked` denylist
  // check; real DNS (`defaultResolveHost`, unmodified) already resolves it
  // correctly, so no resolver override is needed. Every other host —
  // including literal blocked addresses a test supplies directly — still
  // goes through the real, unmodified `ContentSourceSupport.isBlockedAddress`.
  protected def testIsBlocked(host: String, addr: InetAddress): Boolean =
    if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))

    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()

    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))

    val ec  = typedSystem.executionContext
    val ctx = new DbContext(db, db)(ec)
    dataSourceRepo  = new DataSourceRepository(ctx)(ec)
    permissionRepo  = new ResourcePermissionRepository(ctx)(ec)
    connectorRepo   = new ConnectorRepository(ctx, new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider()))(ec))(ec)

    val tmpDir = newTempDir("helio-csv-test")
    fileSystem = new LocalFileSystem(tmpDir)(ec)

    // HEL-822: SourceService.createRest's bare-url dual-support path writes a real
    // `connectors`/`connector_credentials` row FK'd to `users` — seed one for `testUserId`
    // (this spec never needed a real `users` row before HEL-822; `data_sources.owner_id`
    // carries no such FK).
    {
      import slick.jdbc.PostgresProfile.api._
      Await.result(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($testUserId::uuid, 'ds-routes-spec@test.local', now())"""), 5.seconds)
    }

    val testRoutes =
      concat(
        path("notes.txt") {
          get { complete(HttpEntity(ContentTypes.`text/plain(UTF-8)`, "Hello from URL")) }
        },
        path("missing.txt") {
          get { complete(StatusCodes.NotFound) }
        },
        // HEL-214: PDF connector URL-ingestion route tests.
        path("report.pdf") {
          get {
            val bytes = PdfFixtures.multiPagePdf(Seq("Hello from URL"))
            complete(HttpEntity(ContentType(MediaTypes.`application/pdf`), bytes))
          }
        },
        path("missing.pdf") {
          get { complete(StatusCodes.NotFound) }
        },
        path("photo.png") {
          get { complete(HttpEntity(ContentTypes.`application/octet-stream`, validPngBytes())) }
        },
        path("missing.png") {
          get { complete(StatusCodes.NotFound) }
        },
        // HEL-480: connection-test route tests — a 2xx target with a
        // deliberately non-JSON body (testConnection must not parse it) and a
        // non-2xx target to exercise the failure branch.
        path("test-ok") {
          get { complete(HttpEntity(ContentTypes.`text/plain(UTF-8)`, "not json, just a health check")) }
        },
        path("test-fail") {
          get { complete(StatusCodes.ServiceUnavailable -> "down for maintenance") }
        }
      )
    testServerBinding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(testRoutes), 10.seconds)
    testServerPort = testServerBinding.localAddress.getPort
  }

  override def afterAll(): Unit = {
    Await.ready(testServerBinding.unbind(), 10.seconds)
    db.close()
    embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"TRUNCATE TABLE data_sources RESTART IDENTITY CASCADE"))
  }
  protected val testToken   = "ds-spec-test-token"
  protected val testUserId  = "a0000000-0000-0000-0000-000000000001"
  protected val testUser    = AuthenticatedUser(UserId(testUserId))
}
