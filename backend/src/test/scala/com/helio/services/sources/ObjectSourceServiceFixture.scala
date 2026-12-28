package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceProtocol, GcsCreateSourceRequest, GcsInferRequest, InferredSchemaResponse, S3CreateSourceRequest, S3InferRequest, TestConnectionResponse}
import com.helio.domain.connectors.{GcsConnectorDriver, GcsMultiObjectHarness, MultiObjectHarness, PrincipalSlots, S3ConnectorDriver, S3MultiObjectHarness, SchemaSiblings, SchemaUnit, ServiceAccountKey, WeightedReadPool}
import com.helio.domain.engine.{InProcessPipelineEngine, SourceReadLimits}
import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.services.sources.formats.{ParquetChildProcess, ParquetTestSupport}
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.UserSeeding
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import java.security.SecureRandom
import java.util.{Base64, UUID}
import scala.concurrent.duration._
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.util.Success

/** HEL-587: a `gcs` or `s3` source through the real service and an embedded Postgres, over the vendor's fake bucket, with the stored key read back
 *  from the repository. The vendor halves are [[S3ObjectSourceFixture]] and [[GcsObjectSourceFixture]]. Requests are built from JSON, so a field the
 *  service does not know yet is simply ignored by it. */
trait ObjectSourceServiceFixture extends Matchers with DataSourceProtocol { this: AnyWordSpec with MultiObjectHarness =>

  protected implicit def fixtureEc: ExecutionContext

  protected var pg: EmbeddedPostgres           = _
  protected var db: JdbcBackend.Database       = _
  protected var sources: DataSourceRepository  = _
  protected var service: SourceService         = _
  protected var sampler: SourceSampleService   = _
  /** A run's engine over the same driver as [[service]]. */
  protected var engine: InProcessPipelineEngine = _

  protected val owner: UserId              = UserId(UUID.randomUUID().toString)
  protected val user: AuthenticatedUser    = AuthenticatedUser(owner)

  protected def buildServices(creds: ConnectorCredentialRepository, gate: FeatureGate): Unit

  protected def startFixture(): Unit = {
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx   = new DbContext(db, db)
    val bytes = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val keys  = new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel587-test"))
    val creds = new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(keys))
    sources = new DataSourceRepository(ctx)
    val gate = new FeatureGate(
      FeatureFlagResolver.build(FeatureFlags.all, Some("s3Source=owner;gcsSource=owner"), log = FeatureFlagLog.Silent), _ => Future.successful(Some(UserTier.Owner)))
    buildServices(creds, gate)
  }

  protected def stopFixture(): Unit = { db.close(); pg.close() }

  protected def await[A](f: Future[A]): A = Await.result(f, 60.seconds)

  protected def unit(): SchemaUnit = new SchemaUnit(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes), "u1", new PrincipalSlots(4), new SchemaSiblings)

  /** The create config on the wire. `vendorFields` are the vendor's own (keys included). */
  protected def vendorFields: Map[String, JsValue]

  protected def configJson(objectKey: String, objectMatch: Option[String], refreshMode: Option[String], rowCap: Option[Int]): JsObject =
    JsObject(vendorFields ++ Map("bucket" -> JsString("my-bucket"), "objectKey" -> JsString(objectKey)) ++
      objectMatch.map("objectMatch" -> JsString(_)) ++ refreshMode.map("refreshMode" -> JsString(_)) ++ rowCap.map("rowCap" -> JsNumber(_)))

  protected def createWith(config: JsObject, name: String): Either[ServiceError, CreateSourceResponse]
  protected def inferWith(config: JsObject): Either[ServiceError, InferredSchemaResponse]
  protected def testWith(config: JsObject): Either[ServiceError, TestConnectionResponse]

  protected def create(name: String, objectKey: String = "p/", objectMatch: Option[String] = Some("prefix"), refreshMode: Option[String] = None,
      rowCap: Option[Int] = None): Either[ServiceError, CreateSourceResponse] =
    createWith(configJson(objectKey, objectMatch, refreshMode, rowCap), name)

  protected def created(name: String, objectKey: String = "p/", objectMatch: Option[String] = Some("prefix"), refreshMode: Option[String] = None): DataSourceId = {
    val response = create(name, objectKey, objectMatch, refreshMode).fold(err => fail(s"create failed: ${err.message}"), identity)
    response.fetchError shouldBe None
    DataSourceId(response.source.id)
  }

  /** The stored schema's column names, read from the column itself (a row read does not load it, HEL-2239). */
  protected def schemaNames(id: DataSourceId): Set[String] = {
    val raw = await(db.run(sql"SELECT inferred_schema::text FROM data_sources WHERE id = ${id.value}".as[String].head))
    raw.parseJson.asInstanceOf[JsArray].elements.map(_.asJsObject.fields("name").asInstanceOf[JsString].value).toSet
  }
  protected def sourceCount(): Int = await(sources.findAll(owner, Page(0, 200), None)).items.size
}

trait S3ObjectSourceFixture extends ObjectSourceServiceFixture with S3MultiObjectHarness { this: AnyWordSpec =>

  protected implicit def fixtureEc: ExecutionContext = s3Ec

  protected def vendorFields: Map[String, JsValue] =
    Map("region" -> JsString("us-east-1"), "accessKeyId" -> JsString(testKeyId), "secretAccessKey" -> JsString(testSecret))

  protected def buildServices(creds: ConnectorCredentialRepository, gate: FeatureGate): Unit = {
    val reading = new S3ConnectorDriver(
      creds, _ => Future.successful(Some(true)), _ => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(s3System) {
      override protected def endpointBase: Option[String] = Some(stubOrigin)
      override protected def parquetChild: ParquetChildProcess.Settings = ParquetTestSupport.settings
    }
    service = new SourceService(sources, null, s3 = reading, featureGate = gate)(fixtureEc)
    sampler = new SourceSampleService(sources, new LocalFileSystem(Paths.get("/"))(s3Ec), null, s3System, ContentSourceSupport.defaultResolveHost,
      (_, _) => false, null, null, s3 = reading)(s3Ec)
    engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/"))(s3Ec), s3 = reading)(s3Ec)
  }

  private def request(config: JsObject, name: String): JsObject = JsObject("name" -> JsString(name), "type" -> JsString("s3"), "config" -> config)

  protected def createWith(config: JsObject, name: String): Either[ServiceError, CreateSourceResponse] =
    await(service.createS3(request(config, name).convertTo[S3CreateSourceRequest], user))
  protected def inferWith(config: JsObject): Either[ServiceError, InferredSchemaResponse] =
    await(service.inferS3(request(config, "x").convertTo[S3InferRequest], user))
  protected def testWith(config: JsObject): Either[ServiceError, TestConnectionResponse] =
    await(service.testS3(request(config, "x").convertTo[S3InferRequest], user))
}

trait GcsObjectSourceFixture extends ObjectSourceServiceFixture with GcsMultiObjectHarness { this: AnyWordSpec =>

  protected implicit def fixtureEc: ExecutionContext = gcsEc

  protected def vendorFields: Map[String, JsValue] = Map("serviceAccountKey" -> JsString(validKeyJson))

  protected def buildServices(creds: ConnectorCredentialRepository, gate: FeatureGate): Unit = {
    val reading = new GcsConnectorDriver(
      creds, _ => Future.successful(Some(true)), _ => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(gcsSystem) {
      override protected def storageBase: String = storageBaseUrl
      override protected def parquetChild: ParquetChildProcess.Settings = ParquetTestSupport.settings
      override protected def accessToken(key: ServiceAccountKey): Future[Either[String, String]] = Future.successful(Right("test-token"))
    }
    service = new SourceService(sources, null, gcs = reading, featureGate = gate)(fixtureEc)
    sampler = new SourceSampleService(sources, new LocalFileSystem(Paths.get("/"))(gcsEc), null, gcsSystem, ContentSourceSupport.defaultResolveHost,
      (_, _) => false, null, null, gcs = reading)(gcsEc)
    engine = new InProcessPipelineEngine(new LocalFileSystem(Paths.get("/"))(gcsEc), gcs = reading)(gcsEc)
  }

  private def request(config: JsObject, name: String): JsObject = JsObject("name" -> JsString(name), "type" -> JsString("gcs"), "config" -> config)

  protected def createWith(config: JsObject, name: String): Either[ServiceError, CreateSourceResponse] =
    await(service.createGcs(request(config, name).convertTo[GcsCreateSourceRequest], user))
  protected def inferWith(config: JsObject): Either[ServiceError, InferredSchemaResponse] =
    await(service.inferGcs(request(config, "x").convertTo[GcsInferRequest], user))
  protected def testWith(config: JsObject): Either[ServiceError, TestConnectionResponse] =
    await(service.testGcs(request(config, "x").convertTo[GcsInferRequest], user))
}
