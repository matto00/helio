package com.helio.domain.connectors

import com.google.api.client.testing.http.{MockHttpTransport, MockLowLevelHttpRequest, MockLowLevelHttpResponse}
import com.google.auth.http.HttpTransportFactory
import com.google.auth.oauth2.GoogleCredentials
import com.helio.domain.model.{ConnectorCredentialId, GcsSourceConfig, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.testkit.{TempDirectorySupport, VerifiedEmbeddedPostgres}
import com.helio.testsupport.UserSeeding
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.http.scaladsl.model._
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._

import java.net.{InetAddress, URLDecoder}
import java.nio.file.{Files, Path, Paths}
import java.security.SecureRandom
import java.util.{Base64, UUID, Map => JMap}
import java.util.concurrent.atomic.AtomicReference
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.{Success, Try}

/** HEL-564 owner ruling (C3): a `gcs` read uses only the user's own key. Ambient Google credentials are made PRESENT and OBSERVABLE: the process
 *  names a valid fake key file in `GOOGLE_APPLICATION_CREDENTIALS` whose `token_uri` is the loopback stub, and points the metadata host at the
 *  same stub. Any fallback to Application Default Credentials or the metadata server would land on the stub and be recorded.
 *
 *  The driver here runs its REAL key-load path (`loadKey`): a real `ConnectorCredentialRepository` over an embedded Postgres with the real Flyway
 *  chain, real envelope decryption, real `ServiceAccountKey.parse`. Nothing in that path is overridden; only the storage base URL and the token
 *  transport (both test seams of the real network edge) are. The first test is the positive control: it shows the redirect works, so a stub that
 *  saw nothing means nothing was attempted. The source scan (D4 b) keeps the forbidden names out of every file on the read path. */
class GcsNoAmbientCredentialsSpec extends AnyWordSpec with Matchers with GcsStub with TempDirectorySupport {

  private var ambientFile: Path = _
  private val ambientEmail      = "ambient-helio-identity@adc.iam.gserviceaccount.com"

  private var pg: EmbeddedPostgres                 = _
  private var db: JdbcBackend.Database             = _
  private var creds: ConnectorCredentialRepository = _
  private var otherCreds: ConnectorCredentialRepository = _
  private val owner = UserId(UUID.randomUUID().toString)

  private def withAmbient[A](block: => A): A = {
    val saved = Seq("GOOGLE_APPLICATION_CREDENTIALS", "GCE_METADATA_HOST").map(k => k -> sys.env.get(k))
    setEnv("GOOGLE_APPLICATION_CREDENTIALS", ambientFile.toString)
    setEnv("GCE_METADATA_HOST", s"127.0.0.1:$gcsPort")
    try block
    finally saved.foreach { case (k, prev) => prev.fold(unsetEnv(k))(setEnv(k, _)) }
  }

  @SuppressWarnings(Array("org.wartremover.warts.AsInstanceOf"))
  private def envMap(): JMap[String, String] = {
    val f = System.getenv().getClass.getDeclaredField("m")
    f.setAccessible(true)
    f.get(System.getenv()).asInstanceOf[JMap[String, String]]
  }
  private def setEnv(k: String, v: String): Unit = { envMap().put(k, v); () }
  private def unsetEnv(k: String): Unit          = { envMap().remove(k); () }

  private def backend(): EncryptedSecretBackend = {
    val bytes = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel564-ambient")))
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    ambientFile = newTempFile("ambient-key", ".json")
    Files.writeString(ambientFile, keyJson(ambientEmail, Map("client_id" -> JsString("ambient-client-id"), "token_uri" -> JsString(s"$stubOrigin/token"))))
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx = new DbContext(db, db)
    creds      = new ConnectorCredentialRepository(ctx, backend())
    otherCreds = new ConnectorCredentialRepository(ctx, backend()) // a different master key: what it stores, `creds` cannot decrypt
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  /** The driver under test: the REAL `loadKey` over the real repository; only the network edge is redirected. */
  private class Driver(transport: Option[HttpTransportFactory] = None)
      extends GcsConnectorDriver(
        creds,
        _ => Future.successful(Some(true)),
        (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))),
        (_, _) => false,
        15.seconds
      )(gcsSystem) {
    override protected def storageBase: String                          = storageBaseUrl
    override protected def tokenTransport: Option[HttpTransportFactory] = transport
  }

  private def await[A](f: Future[A]): A = Await.result(f, 60.seconds)

  private def storedConfig(repo: ConnectorCredentialRepository, plaintext: String): GcsSourceConfig = {
    val meta = await(repo.create(owner, s"gcs:${UUID.randomUUID()}", plaintext))
    cfg().copy(credentialId = ConnectorCredentialId(meta.id.value))
  }

  private def fetch(d: GcsConnectorDriver, config: GcsSourceConfig): Either[String, FetchOutcome] =
    await(d.fetchInUnit(config, 10, owner, null))

  private def jwtIssuer(form: String): String = {
    val assertion = form.split("&").collectFirst { case p if p.startsWith("assertion=") => URLDecoder.decode(p.stripPrefix("assertion="), "UTF-8") }.get
    new String(Base64.getUrlDecoder.decode(assertion.split("\\.")(1)), "UTF-8").parseJson.asJsObject.fields("iss").asInstanceOf[JsString].value
  }

  "ambient Google credentials" should {
    "be observable here: Application Default Credentials from the ambient env reach the stub (positive control)" in {
      withAmbient {
        reset(_ => HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, """{"access_token":"ambient-tok","expires_in":3600,"token_type":"Bearer"}""")))
        val attempt = Try(GoogleCredentials.getApplicationDefault().createScoped(GcsConnectorDriver.Scope).refreshAccessToken())
        withClue(s"ADC attempt: $attempt; stub saw ${seenList}: ")(seenList.exists(s => s.method == "POST" && s.path == "/token") shouldBe true)
      }
    }
  }

  "a gcs read with ambient Google credentials present" should {
    "be refused by the real key-load path with no stored key, an undecryptable key or a malformed key, and the stub sees no request at all" in {
      withAmbient {
        reset(objectScript("a\n1\n"))
        val missing      = cfg().copy(credentialId = ConnectorCredentialId(UUID.randomUUID().toString)) // an id with no row
        val undecryptable = storedConfig(otherCreds, validKeyJson)
        val malformed    = storedConfig(creds, "{not a key")
        val results = Seq(missing, undecryptable, malformed).map(c => fetch(new Driver(), c))
        results.foreach(_ shouldBe a[Left[_, _]])
        results.head shouldBe Left("The stored service-account key is missing; recreate the source")
        results(1) shouldBe Left("The stored service-account key could not be decrypted")
        seenList shouldBe empty
      }
    }

    "exchange the token with the stored key's identity, never the ambient one" in {
      withAmbient {
        reset(objectScript("a\n1\n"))
        val form = new AtomicReference[String]("")
        val transport: HttpTransportFactory = () =>
          new MockHttpTransport.Builder().setLowLevelHttpRequest(new MockLowLevelHttpRequest {
            override def execute(): MockLowLevelHttpResponse = {
              form.set(getContentAsString)
              new MockLowLevelHttpResponse().setStatusCode(200).setContentType("application/json").setContent("""{"access_token":"tok","expires_in":3600,"token_type":"Bearer"}""")
            }
          }).build()
        val out = fetch(new Driver(Some(transport)), storedConfig(creds, validKeyJson))
        out shouldBe a[Right[_, _]]
        jwtIssuer(form.get) shouldBe "sa@my-project.iam.gserviceaccount.com"
        seenList.map(_.path).exists(p => p.contains("token") || p.contains("computeMetadata")) shouldBe false
        seenList.foreach(_.authorization shouldBe Some("Bearer tok"))
      }
    }
  }

  "the new object-storage and gcs files" should {
    "name no ambient-credential API and nothing from the uploads backend" in {
      val forbidden = Seq("getApplicationDefault", "GoogleCredentials", "fromStream", "StorageOptions", "ComputeEngineCredentials", "infrastructure.storage", "GcsFileSystem")
      val root      = Paths.get("src/main/scala/com/helio")
      val files = Seq(
        "domain/connectors/GcsConnectorDriver.scala", "domain/connectors/GcsObjectStoreClient.scala", "domain/connectors/ObjectStoreClient.scala",
        "domain/connectors/ObjectStorageRead.scala", "domain/connectors/GuardedObjectFetch.scala", "services/sources/SourceGcsOps.scala",
        "domain/connectors/GoogleServiceAccountToken.scala", "domain/connectors/ObjectStorageDriverCore.scala",
        "domain/connectors/GcsBucketSession.scala", "domain/connectors/ObjectSelection.scala", "domain/connectors/ObjectUnionRead.scala"
      ).map(root.resolve)
      files.foreach(f => withClue(s"$f: ")(Files.exists(f) shouldBe true))
      for (f <- files; name <- forbidden) withClue(s"$f names $name: ")(Files.readString(f) should not include name)
    }
  }
}
