package com.helio.api.routes.sources

import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.{Logger => LogbackLogger}
import ch.qos.logback.core.read.ListAppender
import com.helio.api._
import com.helio.api.http.CsvUploadGate
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.sources.{ContentSourceSupport, DataSourceService}
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport, VerifiedEmbeddedPostgres}
import com.helio.testsupport.{SameHashNames, UserSeeding}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model._
import org.apache.pekko.http.scaladsl.server.Directives._
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.{ConnectionContext, Http}
import org.apache.pekko.util.ByteString
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.slf4j.LoggerFactory
import slick.jdbc.JdbcBackend
import spray.json._

import java.io.FileInputStream
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.security.cert.X509Certificate
import java.security.{KeyStore, SecureRandom}
import java.util.UUID
import javax.net.ssl.{KeyManagerFactory, SSLContext, TrustManager, X509TrustManager}
import scala.concurrent.Await
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._
import scala.sys.process._
import scala.util.Try

/** HEL-2212 D5 at the route layer: every CSV route that reads a header answers 413 with the clash text (and no header name) when more than 8 names share a hash
 *  code, stores nothing, and writes no name to the log. Eight such names are a guard (the route answers as before). */
class CsvSameHashRoutesSpec extends AnyWordSpec with Matchers with HelioRouteTest with BeforeAndAfterAll with TempDirectorySupport {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private var embeddedPostgres: EmbeddedPostgres    = _
  private var db: JdbcBackend.Database              = _
  private var repo: DataSourceRepository            = _
  private var fileSystem: LocalFileSystem           = _
  private var routes: Route                         = _
  private var serverBinding: Http.ServerBinding     = _
  private var keystoreDir: Path                     = _
  private var port: Int                             = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)

  private val names9                          = SameHashNames.sameHash(9)
  private def csvOf(n: Int): String           = { val h = SameHashNames.sameHash(n); h.mkString(",") + "\n" + h.map(_ => "1").mkString(",") }
  @volatile private var refreshableBody       = "a,b\n1,2"
  private def urlFor(path: String): String    = s"https://localhost:$port/$path"
  private def stored(): Int                   = Await.result(repo.findAll(owner, Page(0, 100), None), 30.seconds).total.toInt

  private def upload(content: String, name: Option[String] = None): Multipart.FormData = {
    val file = Multipart.FormData.BodyPart.Strict("file", HttpEntity(ContentTypes.`text/plain(UTF-8)`, ByteString(content.getBytes(StandardCharsets.UTF_8))))
    Multipart.FormData(name.toSeq.map(n => Multipart.FormData.BodyPart.Strict("name", HttpEntity(ContentTypes.`text/plain(UTF-8)`, n))) :+ file: _*)
  }

  private def json(body: String): RequestEntity = HttpEntity(ContentTypes.`application/json`, body)

  /** The refusal: 413, exactly the clash text, no header name anywhere in the body. */
  private def refusedBody(): Unit = {
    status shouldBe StatusCodes.RequestEntityTooLarge
    val body = responseAs[String]
    body.parseJson.asJsObject.fields("message") shouldBe JsString(SourceReadLimits.HeaderSameHashMessage)
    names9.foreach(n => body should not include n)
  }

  /** Runs `body` with a list appender on the root logger; afterwards asserts that no logged message, argument or throwable message holds a header name. */
  private def withoutNamesInLog[A](body: => A): A = {
    val root     = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).asInstanceOf[LogbackLogger]
    val appender = new ListAppender[ILoggingEvent]
    appender.start(); root.addAppender(appender)
    try {
      val result = body
      val logged = appender.list.asScala.toSeq.map(e => e.getFormattedMessage + " " + Option(e.getThrowableProxy).map(_.getMessage).getOrElse(""))
      names9.foreach(n => logged.filter(_.contains(n)) shouldBe empty)
      result
    } finally root.detachAppender(appender)
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    repo       = new DataSourceRepository(new DbContext(db, db))
    fileSystem = new LocalFileSystem(newTempDir("helio-csv-same-hash-routes"))
    val service = new DataSourceService(repo, fileSystem, isBlocked = (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr))
    val gate    = new CsvUploadGate(Int.MaxValue)(typedSystem.executionContext)
    routes = pathPrefix("api")(concat(
      new DataSourceRoutes(service, user, Some(gate))(typedSystem).routes,
      new DataSourcePreviewRoutes(service, user, uploadGate = Some(gate))(typedSystem).routes
    ))

    keystoreDir = Files.createTempDirectory("csv-same-hash-routes") // temp-dir-hygiene: reviewed — deleted recursively in afterAll below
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

    val upstream = concat(
      path("clash.csv")(get(complete(HttpEntity(ContentTypes.`text/csv(UTF-8)`, csvOf(9))))),
      path("eight.csv")(get(complete(HttpEntity(ContentTypes.`text/csv(UTF-8)`, csvOf(8))))),
      path("refreshable.csv")(get(complete(HttpEntity(ContentTypes.`text/csv(UTF-8)`, refreshableBody))))
    )
    serverBinding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).enableHttps(ConnectionContext.httpsServer(serverSsl)).bind(upstream), 15.seconds)
    port = serverBinding.localAddress.getPort
  }

  override def afterAll(): Unit = {
    Await.ready(serverBinding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close()
    Try(deleteRecursively(keystoreDir))
    super.afterAll()
  }

  private def deleteRecursively(p: Path): Unit = {
    if (Files.isDirectory(p)) Files.list(p).forEach(deleteRecursively)
    Files.deleteIfExists(p)
  }

  private def createdUrlSource(name: String, path: String): String =
    Post("/api/data-sources", json(s"""{"name":"$name","type":"csv","config":{"url":"${urlFor(path)}"}}""")) ~> routes ~> check {
      status shouldBe StatusCodes.Created
      idOf(responseAs[String])
    }

  private def idOf(body: String): String = body.parseJson.asJsObject.fields("id") match { case JsString(s) => s; case other => fail(s"no id: $other") }

  "The CSV routes, given a header of 9 names that share a hash code" should {
    "answer 413 for an upload create and store nothing" in withoutNamesInLog {
      val before = stored()
      Post("/api/data-sources", upload(csvOf(9), Some("clash-upload"))) ~> routes ~> check(refusedBody())
      stored() shouldBe before
    }

    "answer 413 for a URL create and store nothing" in withoutNamesInLog {
      val before = stored()
      Post("/api/data-sources", json(s"""{"name":"clash-url","type":"csv","config":{"url":"${urlFor("clash.csv")}"}}""")) ~> routes ~> check(refusedBody())
      stored() shouldBe before
    }

    "answer 413 for infer" in withoutNamesInLog {
      Post("/api/data-sources/infer", upload(csvOf(9))) ~> routes ~> check(refusedBody())
    }

    "answer 413 for a URL-backed refresh and keep the stored snapshot" in withoutNamesInLog {
      refreshableBody = "a,b\n1,2"
      val id = createdUrlSource("refresh-me", "refreshable.csv")
      refreshableBody = csvOf(9)
      Post(s"/api/data-sources/$id/refresh") ~> routes ~> check(refusedBody())
      Get(s"/api/data-sources/$id/preview") ~> routes ~> check {
        status shouldBe StatusCodes.OK
        responseAs[String] should include("\"a\"")
      }
    }

    "answer 413 for a preview and a refresh of a stored file that now holds the clashing header" in withoutNamesInLog {
      val id = Post("/api/data-sources", upload("a,b\n1,2", Some("shrunk-later"))) ~> routes ~> check {
        status shouldBe StatusCodes.Created
        idOf(responseAs[String])
      }
      val path = Await.result(repo.findByIdInternal(DataSourceId(id)), 30.seconds).collect { case c: CsvSource => c.config.path }.get
      Await.result(fileSystem.write(path, csvOf(9).getBytes(StandardCharsets.UTF_8)), 30.seconds)
      Get(s"/api/data-sources/$id/preview") ~> routes ~> check(refusedBody())
      Post(s"/api/data-sources/$id/refresh") ~> routes ~> check(refusedBody())
    }
  }

  "The same routes, given 8 names that share a hash code (guard)" should {
    "answer as before" in {
      Post("/api/data-sources/infer", upload(csvOf(8))) ~> routes ~> check(status shouldBe StatusCodes.OK)
      Post("/api/data-sources", upload(csvOf(8), Some("eight-upload"))) ~> routes ~> check(status shouldBe StatusCodes.Created)
      createdUrlSource("eight-url", "eight.csv") should not be empty
    }
  }
}
