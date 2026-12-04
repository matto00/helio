package com.helio.services.sources

import com.helio.testsupport.UserSeeding
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.services.sources.{ContentSourceSupport, DataSourceService}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model.{ContentType, ContentTypes, HttpEntity, MediaTypes, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.stream.{Materializer, SystemMaterializer}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.testsupport.PdfFixtures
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
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.imageio.ImageIO
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** Shared fixtures and setup of [[DataSourceServiceSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait DataSourceServiceSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected implicit val mat: Materializer                 = SystemMaterializer(typedSystem).materializer

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var db: JdbcBackend.Database           = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var fileSystem: LocalFileSystem        = _
  protected var service: DataSourceService         = _

  // Local test server for text-source URL-ingestion tests (HEL-215) — avoids
  // hitting real network while still exercising `ContentSourceSupport.fetchUrl`
  // end-to-end. `huge.txt` is one byte over the default 10 MB
  // `TEXT_MAX_FILE_SIZE_BYTES` limit, for the oversized-URL-fetch scenario.
  protected var testServerBinding: Http.ServerBinding = _
  protected var testServerPort: Int                   = _
  protected def urlFor(path: String): String = s"http://localhost:$testServerPort/$path"

  // SSRF guard (HEL-215 cycle-2 fix, DNS-rebinding TOCTOU closed in cycle 3):
  // `ContentSourceSupport.fetchUrl` rejects loopback addresses by default,
  // which `localhost` resolves to — so the real, unmodified guard would
  // block this suite's own test server. Since cycle 3, `fetchUrl` pins the
  // actual TCP connection to whatever `resolveHost` resolves, so a resolver
  // that *lies* about the resolved address (the pre-cycle-3 pattern here)
  // would break the real HTTP fetch instead of just faking past validation.
  // Real DNS (`defaultResolveHost`, used unmodified below) already resolves
  // "localhost" correctly, so the only override needed is admitting that one
  // known-safe hostname past the (hostname-keyed) `isBlocked` denylist check
  // — every other host, including any literal address a test supplies
  // directly, e.g. `127.0.0.1`/`169.254.169.254`, still goes through the
  // real, unmodified `ContentSourceSupport.isBlockedAddress`.
  protected def testIsBlocked(host: String, addr: InetAddress): Boolean =
    if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)

  /** Encode a real in-memory PNG via `ImageIO` (JDK-standard) so image
   *  tests exercise the actual decode path. */
  protected def validPngBytes(width: Int = 4, height: Int = 3): Array[Byte] = {
    val image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    val out    = new ByteArrayOutputStream()
    ImageIO.write(image, "png", out)
    out.toByteArray
  }

  protected val owner = UserId(UUID.randomUUID().toString)
  protected val user  = AuthenticatedUser(owner)

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway
      .configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load()
      .migrate()
    db             = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner) // HEL-1347: owner_id is a real FK to users
    val ctx        = new DbContext(db, db)
    dataSourceRepo = new DataSourceRepository(ctx)
    val tmpDir     = newTempDir("helio-data-source-service-spec")
    fileSystem     = new LocalFileSystem(tmpDir)
    service = new DataSourceService(
      dataSourceRepo, fileSystem,
      isBlocked = testIsBlocked
    )

    val testRoutes =
      concat(
        path("notes.txt") {
          get { complete(HttpEntity(ContentTypes.`text/plain(UTF-8)`, "Hello from URL")) }
        },
        path("huge.txt") {
          get {
            val bytes = Array.fill[Byte](10485761)(0x41.toByte)
            complete(HttpEntity(ContentTypes.`text/plain(UTF-8)`, bytes))
          }
        },
        path("missing.txt") {
          get { complete(StatusCodes.NotFound) }
        },
        path("report.pdf") {
          get {
            val bytes = PdfFixtures.multiPagePdf(Seq("Hello from URL"))
            complete(HttpEntity(ContentType(MediaTypes.`application/pdf`), bytes))
          }
        },
        path("huge.pdf") {
          get {
            val bytes = Array.fill[Byte](20971521)(0x41.toByte)
            complete(HttpEntity(ContentType(MediaTypes.`application/pdf`), bytes))
          }
        },
        path("missing.pdf") {
          get { complete(StatusCodes.NotFound) }
        },
        path("photo.png") {
          get { complete(HttpEntity(ContentTypes.`application/octet-stream`, validPngBytes())) }
        },
        path("huge.png") {
          get {
            val bytes = Array.fill[Byte](20971521)(0x41.toByte)
            complete(HttpEntity(ContentTypes.`application/octet-stream`, bytes))
          }
        },
        path("missing.png") {
          get { complete(StatusCodes.NotFound) }
        }
      )
    testServerBinding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind(testRoutes), 10.seconds)
    testServerPort = testServerBinding.localAddress.getPort
  }

  override def afterAll(): Unit = {
    Await.ready(testServerBinding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close()
    super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"TRUNCATE TABLE data_sources RESTART IDENTITY CASCADE"))
  }

  protected def createCsvSource(content: String, name: String = "Sales CSV"): DataSource = {
    val bytes = content.getBytes(StandardCharsets.UTF_8)
    await(service.createCsv(name, bytes, Vector.empty, user)) match {
      case Right(src) => src
      case Left(err)  => fail(s"createCsv failed: $err")
    }
  }

}
