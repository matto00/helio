package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateSourceResponse, DataSourceProtocol, S3CreateSourceRequest, S3InferRequest, S3SourceConfigPayload}
import com.helio.domain.connectors.{FakeObject, MultiObjectMessages, PrincipalSlots, S3ConnectorDriver, S3MultiObjectHarness, SchemaSiblings, SchemaUnit, WeightedReadPool}
import com.helio.domain.engine.SourceReadLimits
import com.helio.domain.features.{FeatureFlagLog, FeatureFlagResolver, FeatureFlags}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.UserSeeding
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import java.security.SecureRandom
import java.util.{Base64, UUID}
import scala.concurrent.duration._
import scala.concurrent.{Await, Future}
import scala.util.Success

/** HEL-583 task 7.7: create, infer, test, preview and refresh of a prefix source through the real service and an embedded Postgres. */
class MultiObjectSourceServiceSpec extends AnyWordSpec with Matchers with S3MultiObjectHarness with DataSourceProtocol {

  private var pg: EmbeddedPostgres       = _
  private var db: JdbcBackend.Database   = _
  private var sources: DataSourceRepository = _
  private var service: SourceService     = _
  private var readDriver: S3ConnectorDriver = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)

  override def beforeAll(): Unit = {
    super.beforeAll()
    pg = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(pg.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db = JdbcBackend.Database.forDataSource(pg.getPostgresDatabase, Some(10))
    UserSeeding.seedUsers(db, owner)
    val ctx   = new DbContext(db, db)
    val bytes = new Array[Byte](32); new SecureRandom().nextBytes(bytes)
    val keys  = new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel583-test"))
    val creds = new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(keys))
    sources = new DataSourceRepository(ctx)
    val gate = new FeatureGate(
      FeatureFlagResolver.build(FeatureFlags.all, Some("s3Source=owner"), log = FeatureFlagLog.Silent), _ => Future.successful(Some(UserTier.Owner)))
    // The harness driver reads the stored key itself (no repository); the create path stores one through `creds`.
    readDriver = new StoringDriver(creds)
    service = new SourceService(sources, null, s3 = readDriver, featureGate = gate)
  }

  private final class StoringDriver(creds: ConnectorCredentialRepository) extends S3ConnectorDriver(
        creds, _ => Future.successful(Some(true)), _ => Success(Array(InetAddress.getByName("127.0.0.1"))), (_, _) => false)(s3System) {
    override protected def endpointBase: Option[String] = Some(stubOrigin)
  }

  override def afterAll(): Unit = { db.close(); pg.close(); super.afterAll() }

  private def await[A](f: Future[A]): A = Await.result(f, 60.seconds)

  private def payload(objectKey: String = "p/", objectMatch: Option[String] = Some("prefix"), rowCap: Option[Int] = None) =
    S3SourceConfigPayload(bucket = "my-bucket", objectKey = objectKey, region = "us-east-1", rowCap = rowCap.map(JsNumber(_)),
      accessKeyId = Some(testKeyId), secretAccessKey = Some(testSecret), objectMatch = objectMatch)

  private def create(p: S3SourceConfigPayload, name: String): Either[ServiceError, CreateSourceResponse] =
    await(service.createS3(S3CreateSourceRequest(name, "s3", p), user))

  private def oneRowObjects(n: Int) = (1 to n).map(i => FakeObject(f"p/$i%03d.csv", s"a\n$i\n"))

  private def unit(): SchemaUnit = new SchemaUnit(new WeightedReadPool(SourceReadLimits.SourceRowsPoolBytes), "u1", new PrincipalSlots(4), new SchemaSiblings)

  "creating a prefix source" should {
    "store objectMatch, infer over every object and say nothing when all were read" in {
      serve(Seq(FakeObject("p/a.json", """[{"id":1}]"""), FakeObject("p/b.json", """[{"other":"x"}]""")), 1000, _ => None, None)
      val created = create(payload(), "union").toOption.get
      created.fetchError shouldBe None
      created.rowCapNotice shouldBe None
      created.inferredSchema.get.fields.map(f => f.name -> f.nullable).toSet shouldBe Set("id" -> true, "other" -> true)
      created.source.toJson.compactPrint should include("\"objectMatch\":\"prefix\"")
      val stored = await(sources.findByIdOwned(DataSourceId(created.source.id), user)).get.asInstanceOf[S3Source]
      stored.config.objectMatch shouldBe Some("prefix")
    }

    "advise that objects may have been left out, with no total" in {
      serve(oneRowObjects(201), 1000, _ => None, None)
      val notice = create(payload(), "many").toOption.get.rowCapNotice.get
      notice shouldBe "Pipeline runs over this source read only the first matching 200 objects in name order, because one read covers at most " +
        "200 objects, 64 MiB and 10 pages of names, so other matching objects may have been left out."
    }

    "advise with the row-cap wording when the row cap cuts the read" in {
      serve(oneRowObjects(5), 1000, _ => None, None)
      create(payload(rowCap = Some(2)), "capped").toOption.get.rowCapNotice.get shouldBe
        "The matching objects hold more rows than the 2-row run cap. Pipeline runs over this source will read only the first 2 rows."
    }

    "answer a curated fetchError for a type clash and for an empty match" in {
      serve(Seq(FakeObject("p/a.json", """[{"id":1}]"""), FakeObject("p/b.json", """[{"id":"x"}]""")), 1000, _ => None, None)
      create(payload(), "clash").toOption.get.fetchError.get should startWith("Object 2 (in name order): column 1")
      serve(Seq.empty, 1000, _ => None, None)
      create(payload(), "none").toOption.get.fetchError.get shouldBe MultiObjectMessages.NoMatch
    }

    "refuse an unknown objectMatch with a 400 and no request" in {
      serve(oneRowObjects(1), 1000, _ => None, None)
      create(payload(objectMatch = Some("regex")), "bad").left.toOption.get shouldBe a[ServiceError.BadRequest]
      requestCount shouldBe 0
    }
  }

  "inferring a prefix source" should {
    "return the fields and a readNotice when something was left out, and omit it otherwise" in {
      serve(oneRowObjects(201), 1000, _ => None, None)
      val cut = await(service.inferS3(S3InferRequest("s3", payload()), user)).toOption.get
      cut.fields.map(_.name) shouldBe Vector("a")
      cut.readNotice.get should include("may have been left out")
      serve(oneRowObjects(2), 1000, _ => None, None)
      await(service.inferS3(S3InferRequest("s3", payload()), user)).toOption.get.readNotice shouldBe None
    }
  }

  "a stored prefix source" should {
    "test, preview its first 10 rows and refresh" in {
      serve(oneRowObjects(12), 1000, _ => None, None)
      await(service.testS3(S3InferRequest("s3", payload()), user)).toOption.get.ok shouldBe true
      val id = DataSourceId(create(payload(), "stored").toOption.get.source.id)
      await(service.preview(id, user)).toOption.get.rows.map(_.asJsObject.fields("a")) shouldBe (1 to 10).map(i => JsString(i.toString)).toVector
      await(service.refresh(id, user, unit())).isRight shouldBe true
    }

    "sample as truncated with no total when objects were left out" in {
      serve(oneRowObjects(201), 1000, _ => None, None)
      val id = DataSourceId(create(payload(), "sampled").toOption.get.source.id)
      val sampler = new SourceSampleService(sources, new LocalFileSystem(Paths.get("/"))(s3Ec), null, s3System, ContentSourceSupport.defaultResolveHost,
        (_, _) => false, null, null, s3 = readDriver)(s3Ec)
      val sample = await(sampler.sample(id, user)).toOption.get
      sample.rows should have size 200
      sample.truncated shouldBe true
      sample.sourceRowCount shouldBe None
    }

    "answer a preview over a clash with a curated 422" in {
      serve(Seq(FakeObject("p/a.json", """[{"id":1}]""")), 1000, _ => None, None)
      val id = DataSourceId(create(payload(), "later-clash").toOption.get.source.id)
      serve(Seq(FakeObject("p/a.json", """[{"id":1}]"""), FakeObject("p/b.json", """[{"id":"x"}]""")), 1000, _ => None, None)
      val err = await(service.preview(id, user)).left.toOption.get
      err shouldBe a[ServiceError.UnprocessableEntity]
      err.message should include("holds a different type")
    }
  }
}
