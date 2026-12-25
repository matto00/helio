package com.helio.domain.connectors

import com.helio.domain.model.{ConnectorCredentialId, S3SourceConfig, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.testkit.{TempDirectorySupport, VerifiedEmbeddedPostgres}
import com.helio.testsupport.UserSeeding
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend

import java.net.InetAddress
import java.nio.file.{Files, Path, Paths}
import java.security.SecureRandom
import java.util.{Base64, UUID, Map => JMap}
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-568 owner ruling (C3, D8, P3): an `s3` read uses only the user's own keys. Ambient AWS credentials are made PRESENT and OBSERVABLE: the
 *  environment names a different key (`AWS_ACCESS_KEY_ID`...), a shared credentials file holds a third, and the container/EC2 metadata endpoints
 *  name the recording stub. There is no AWS SDK, so no code path honours any of them; this spec proves it with the REAL key-load path (a real
 *  `ConnectorCredentialRepository` over an embedded Postgres, real envelope decryption, real `S3AccessKey.parse`) and a stub that records every
 *  request. Each ambient leg has its own mutation (committed red) in the change's `red-run` directory.
 *
 *  There is deliberately no positive control (unlike GCS's ADC test): no code path that honours ambient AWS credentials exists to point at. */
class S3NoAmbientCredentialsSpec extends AnyWordSpec with Matchers with S3Stub with TempDirectorySupport {

  private val ambientId     = "AKIAAMBIENTENVIDENT"
  private val fileId        = "AKIAAMBIENTFILEIDNT"
  private val ambientSecret = "AMBIENT-ENV-SECRET-VALUE-0123456789"

  private var credentialsFile: Path = _
  private var pg: EmbeddedPostgres  = _
  private var db: JdbcBackend.Database = _
  private var creds: ConnectorCredentialRepository      = _
  private var otherCreds: ConnectorCredentialRepository = _
  private val owner = UserId(UUID.randomUUID().toString)

  private val ambientVars = Seq(
    "AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN", "AWS_SHARED_CREDENTIALS_FILE", "AWS_CONFIG_FILE",
    "AWS_EC2_METADATA_SERVICE_ENDPOINT", "AWS_CONTAINER_CREDENTIALS_FULL_URI"
  )

  private def withAmbient[A](block: => A): A = {
    val saved = ambientVars.map(k => k -> sys.env.get(k))
    setEnv("AWS_ACCESS_KEY_ID", ambientId)
    setEnv("AWS_SECRET_ACCESS_KEY", ambientSecret)
    setEnv("AWS_SESSION_TOKEN", "ambient-session-token")
    setEnv("AWS_SHARED_CREDENTIALS_FILE", credentialsFile.toString)
    setEnv("AWS_CONFIG_FILE", credentialsFile.toString)
    setEnv("AWS_EC2_METADATA_SERVICE_ENDPOINT", stubOrigin)
    setEnv("AWS_CONTAINER_CREDENTIALS_FULL_URI", s"$stubOrigin/creds")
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
    new EncryptedSecretBackend(new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel568-ambient")))
  }

  override def beforeAll(): Unit = {
    super.beforeAll()
    credentialsFile = newTempFile("aws-credentials", ".ini")
    Files.writeString(credentialsFile, s"[default]\naws_access_key_id = $fileId\naws_secret_access_key = FILE-SECRET-VALUE-0123456789\n")
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx = new DbContext(db, db)
    creds      = new ConnectorCredentialRepository(ctx, backend())
    otherCreds = new ConnectorCredentialRepository(ctx, backend()) // a different master key: what it stores, `creds` cannot decrypt
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  /** The driver under test: the REAL `loadKey` over the real repository; only the endpoint is redirected to the stub. */
  private class Driver
      extends S3ConnectorDriver(
        creds,
        _ => Future.successful(Some(true)),
        (_: String) => Success(Array(InetAddress.getByName("127.0.0.1"))),
        (_, _) => false,
        15.seconds
      )(s3System) {
    override protected def endpointBase: Option[String] = Some(stubOrigin)
  }

  private def await[A](f: Future[A]): A = Await.result(f, 60.seconds)

  private def storedConfig(repo: ConnectorCredentialRepository, plaintext: String): S3SourceConfig = {
    val meta = await(repo.create(owner, s"s3:${UUID.randomUUID()}", plaintext))
    cfg().copy(credentialId = ConnectorCredentialId(meta.id.value))
  }

  private def fetch(config: S3SourceConfig): Either[String, FetchOutcome] = await(new Driver().fetchInUnit(config, 10, owner, null))

  /** What the stub recorded, as (method, request target, credential id): an empty id is a request with no SigV4 signature. */
  private def recorded: List[(String, String, String)] = seenList.map(s => (s.method, s.rawTarget, s.credentialId)).toList

  "an s3 read with ambient AWS credentials present" should {
    "be refused by the real key-load path with no stored key, an undecryptable key or a malformed key, and the stub sees no request at all" in {
      withAmbient {
        reset(objectScript("a\n1\n"))
        val missing       = cfg().copy(credentialId = ConnectorCredentialId(UUID.randomUUID().toString)) // an id with no row
        val undecryptable = storedConfig(otherCreds, keyJson)
        val malformed     = storedConfig(creds, "{not a key")
        val results       = Seq(missing, undecryptable, malformed).map(fetch)
        // The request record first: a fallback to an ambient key shows here as the request the stub saw, with its credential id.
        withClue(s"the stub saw: $recorded: ")(seenList shouldBe empty)
        results.foreach(_ shouldBe a[Left[_, _]])
        results.head shouldBe Left(S3ConnectorDriver.KeyMissingMessage)
        results(1) shouldBe Left(S3ConnectorDriver.KeyUndecryptableMessage)
        results(2) shouldBe Left(S3AccessKey.Malformed)
      }
    }

    "sign every request with the stored key's id, never the environment's or the credentials file's" in {
      withAmbient {
        reset(objectScript("a\n1\n"))
        fetch(storedConfig(creds, keyJson)) shouldBe a[Right[_, _]]
        seenList should not be empty
        seenList.map(_.credentialId).distinct shouldBe List(testKeyId)
        seenList.forall(_.verified) shouldBe true
        seenList.map(_.rawTarget).foreach(t => t should not include "creds")
      }
    }

    "never ask the metadata endpoints for credentials" in {
      withAmbient {
        reset(objectScript("a\n1\n"))
        fetch(cfg().copy(credentialId = ConnectorCredentialId(UUID.randomUUID().toString)))
        fetch(storedConfig(creds, keyJson))
        val metadataAsks = recorded.filter { case (_, t, _) => t.startsWith("/creds") || t.contains("latest/meta-data") || t.contains("security-credentials") }
        withClue(s"the stub saw: $recorded: ")(metadataAsks shouldBe empty)
      }
    }
  }

  "the s3 source files" should {
    val root = Paths.get("src/main/scala/com/helio")
    val files = Seq(
      "domain/connectors/AwsSigV4.scala", "domain/connectors/S3AccessKey.scala", "domain/connectors/S3ObjectStoreClient.scala",
      "domain/connectors/S3ConnectorDriver.scala", "services/sources/SourceS3Ops.scala", "domain/connectors/ObjectStorageDriverCore.scala",
      "domain/connectors/GuardedObjectFetch.scala", "domain/connectors/ObjectStorageRead.scala",
      "domain/connectors/S3BucketSession.scala", "domain/connectors/S3ListingXml.scala", "domain/connectors/ObjectSelection.scala",
      "domain/connectors/ObjectUnionRead.scala"
    ).map(root.resolve)

    "name no ambient-credential API, no environment or home-directory read, and nothing from the uploads backend" in {
      val forbidden = Seq(
        "software.amazon", "awssdk", "AWS_ACCESS_KEY_ID", "AWS_SECRET_ACCESS_KEY", "AWS_SESSION_TOKEN", "AWS_SHARED_CREDENTIALS_FILE", "AWS_CONFIG_FILE",
        "AWS_CONTAINER_CREDENTIALS", "AWS_WEB_IDENTITY_TOKEN_FILE", "AWS_EC2_METADATA", "169.254.169.254", "sys.env", "System.getenv", "System.getProperty",
        "user.home", ".aws/", "infrastructure.storage"
      )
      files.foreach(f => withClue(s"$f: ")(Files.exists(f) shouldBe true))
      for (f <- files; name <- forbidden) withClue(s"$f names $name: ")(Files.readString(f) should not include name)
    }

    "keep the AWS SDK out of the build" in {
      val build = Files.readString(Paths.get("build.sbt"))
      build should not include "software.amazon"
      build should not include "awssdk"
    }

    "be on the GCS guard's scanned list too (the extracted helper joins it)" in {
      Files.readString(Paths.get("src/test/scala/com/helio/domain/connectors/GcsNoAmbientCredentialsSpec.scala")) should include("domain/connectors/ObjectStorageDriverCore.scala")
    }
  }
}
