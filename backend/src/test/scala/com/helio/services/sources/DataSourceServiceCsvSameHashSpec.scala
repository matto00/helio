package com.helio.services.sources

import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport, VerifiedEmbeddedPostgres}
import com.helio.testsupport.{SameHashNames, UserSeeding}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity}
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.{ConnectionContext, Http}
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend

import java.io.FileInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.security.cert.X509Certificate
import java.security.{KeyStore, SecureRandom}
import java.util.UUID
import javax.net.ssl.{KeyManagerFactory, SSLContext, TrustManager, X509TrustManager}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, Future}
import scala.sys.process._
import scala.util.Try

/** HEL-2212 D5: a CSV whose header holds more than 8 names that share a hash code is refused (413, the header message, no name) when it is created from an
 *  upload or a URL, previewed, or refreshed, and nothing is stored or replaced. Eight such names are a guard: the file is added as before. */
class DataSourceServiceCsvSameHashSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with TempDirectorySupport {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private var embeddedPostgres: EmbeddedPostgres    = _
  private var db: JdbcBackend.Database              = _
  private var dataSourceRepo: DataSourceRepository  = _
  private var fileSystem: LocalFileSystem           = _
  private var service: DataSourceService            = _
  private var testServerBinding: Http.ServerBinding = _
  private var testServerPort: Int                   = _
  private var keystoreDir: Path                     = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)

  private def csvOf(n: Int): String   = { val h = SameHashNames.sameHash(n); h.mkString(",") + "\n" + h.map(_ => "1").mkString(",") }
  private def bytesOf(n: Int): Array[Byte] = csvOf(n).getBytes(StandardCharsets.UTF_8)
  private val Refusal = SourceReadLimits.HeaderSameHashMessage
  @volatile private var refreshableBody = "a,b\n1,2"

  private def urlFor(path: String): String = s"https://localhost:$testServerPort/$path"
  private def await[T](f: Future[T]): T    = Await.result(f, 30.seconds)
  private def count(): Int                 = await(dataSourceRepo.findAll(owner, Page(0, 100), None)).total.toInt

  private def refused(result: Either[ServiceError, _]): Unit = {
    result.swap.toOption.get shouldBe a[ServiceError.PayloadTooLarge]
    result.swap.toOption.get.message shouldBe Refusal
    SameHashNames.sameHash(9).foreach(n => result.swap.toOption.get.message should not include n)
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    dataSourceRepo = new DataSourceRepository(new DbContext(db, db))
    fileSystem     = new LocalFileSystem(newTempDir("helio-csv-same-hash"))
    service        = new DataSourceService(dataSourceRepo, fileSystem, isBlocked = (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr))

    keystoreDir = Files.createTempDirectory("csv-same-hash-spec") // temp-dir-hygiene: reviewed — deleted recursively in afterAll below
    val keystorePath = keystoreDir.resolve("test.p12")
    val exit = Seq("keytool", "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2", "-storetype", "PKCS12",
      "-keystore", keystorePath.toString, "-storepass", "changeit", "-dname", "CN=localhost", "-ext", "SAN=DNS:localhost,IP:127.0.0.1").!
    require(exit == 0, "keytool self-signed cert generation failed")
    val ks = KeyStore.getInstance("PKCS12")
    val in = new FileInputStream(keystorePath.toFile)
    try ks.load(in, "changeit".toCharArray) finally in.close()
    val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm)
    kmf.init(ks, "changeit".toCharArray)
    val serverSsl = SSLContext.getInstance("TLS")
    serverSsl.init(kmf.getKeyManagers, null, null)
    val trustAll: TrustManager = new X509TrustManager {
      def checkClientTrusted(chain: Array[X509Certificate], authType: String): Unit = ()
      def checkServerTrusted(chain: Array[X509Certificate], authType: String): Unit = ()
      def getAcceptedIssuers: Array[X509Certificate]                                = Array.empty
    }
    val clientSsl = SSLContext.getInstance("TLS")
    clientSsl.init(null, Array(trustAll), new SecureRandom())
    Http(typedSystem.classicSystem).setDefaultClientHttpsContext(ConnectionContext.httpsClient(clientSsl))

    val routes = concat(
      path("clash.csv")(get(complete(HttpEntity(ContentTypes.`text/csv(UTF-8)`, csvOf(9))))),
      path("eight.csv")(get(complete(HttpEntity(ContentTypes.`text/csv(UTF-8)`, csvOf(8))))),
      path("refreshable.csv")(get(complete(HttpEntity(ContentTypes.`text/csv(UTF-8)`, refreshableBody))))
    )
    testServerBinding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).enableHttps(ConnectionContext.httpsServer(serverSsl)).bind(routes), 15.seconds)
    testServerPort = testServerBinding.localAddress.getPort
  }

  override def afterAll(): Unit = {
    Await.ready(testServerBinding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close()
    Try(deleteRecursively(keystoreDir))
    super.afterAll()
  }

  private def deleteRecursively(p: Path): Unit = {
    if (Files.isDirectory(p)) Files.list(p).forEach(deleteRecursively)
    Files.deleteIfExists(p)
  }

  "Adding a CSV with clashing headers" should {
    "refuse an upload with the header message and store nothing" in {
      val before = count()
      refused(await(service.createCsv("Clash upload", bytesOf(9), Vector.empty, user)))
      count() shouldBe before
    }

    "refuse a URL import with the header message (not the size text) and store nothing" in {
      val before = count()
      refused(await(service.createCsvUrl("Clash URL", urlFor("clash.csv"), user)))
      count() shouldBe before
    }

    "refuse a URL-backed refresh and keep the stored snapshot" in {
      refreshableBody = "a,b\n1,2"
      val src = await(service.createCsvUrl("Clash refresh", urlFor("refreshable.csv"), user)).toOption.get.asInstanceOf[CsvSource]
      refreshableBody = csvOf(9)
      refused(await(service.refresh(src.id, None, user)))
      new String(await(fileSystem.read(src.config.path)), StandardCharsets.UTF_8) shouldBe "a,b\n1,2"
    }

    "refuse the preview and the refresh of a stored file whose header clashes" in {
      val src = await(service.createCsv("Shrunk later", "a,b\n1,2".getBytes(StandardCharsets.UTF_8), Vector.empty, user)).toOption.get.asInstanceOf[CsvSource]
      await(fileSystem.write(src.config.path, bytesOf(9)))
      refused(await(service.preview(src.id, 10, user)))
      refused(await(service.refresh(src.id, None, user)))
    }

    "add a file with exactly 8 clashing names as before (guard)" in {
      await(service.createCsv("Eight upload", bytesOf(8), Vector.empty, user)).isRight shouldBe true
      await(service.createCsvUrl("Eight URL", urlFor("eight.csv"), user)).isRight shouldBe true
    }
  }
}
