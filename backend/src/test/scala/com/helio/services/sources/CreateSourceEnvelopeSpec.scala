package com.helio.services.sources

import com.helio.testsupport.{StoredColumns, UserSeeding}
import com.helio.services.sources.CreateSourceEnvelope
import com.helio.api.protocols.sources.DataSourceProtocol
import com.helio.domain.connectors.{ConnectorDriver, ConnectorMetadata, ConnectorResolveContext, ConnectorTransport, FetchOutcome, SyncMarker}
import com.helio.domain.model._
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.DbContext
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import spray.json.JsValue

import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import java.net.InetAddress
import scala.util.Try
import com.helio.services.sources.ContentSourceSupport
import scala.concurrent.{Await, ExecutionContext, Future}

/** Config for [[EnvelopeFixtureConnector]] — a fixture distinct from `NewConnectorInferenceSpec`'s
 *  `RowSupplyingConnector` (which only ever succeeds), built specifically to prove HEL-468's
 *  documented contract (`ConnectorDriver.scala`'s `'''Fetch-error envelope'''` doc block, spec.md's "A new
 *  connector gets the envelope by construction" requirement): any `ConnectorDriver[Config]` implementation
 *  — including one with no create-path-specific code of its own — gets a correct
 *  `CreateSourceResponse` (success and failure) for free via `CreateSourceEnvelope.build`, driven
 *  entirely off its `inferSchema` result. */
final case class EnvelopeFixtureConfig(result: Either[String, InferredSchema])

object EnvelopeFixtureConnector extends ConnectorDriver[EnvelopeFixtureConfig] {

  val metadata: ConnectorMetadata = ConnectorMetadata(
    kind = "envelope-fixture",
    displayName = "Envelope Fixture Connector",
    supportsIncremental = false,
    authKind = "none",
    transport = ConnectorTransport.Manual,
    billedPerRead = false
  )

  def testConnection(
      config: EnvelopeFixtureConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, Unit]] =
    Future.successful(Right(()))

  def fetch(
      config: EnvelopeFixtureConfig,
      maxRows: Int,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr),
      syncMarker: Option[SyncMarker] = None
  )(implicit ec: ExecutionContext): Future[Either[String, FetchOutcome]] =
    Future.successful(Right(FetchOutcome(Vector.empty, truncated = false, availableRowCount = None)))

  def inferSchema(
      config: EnvelopeFixtureConfig,
      resolveContext: ConnectorResolveContext,
      resolveHost: String => Try[Array[InetAddress]] = ContentSourceSupport.defaultResolveHost,
      isBlocked: (String, InetAddress) => Boolean = (_, addr) => ContentSourceSupport.isBlockedAddress(addr)
  )(implicit ec: ExecutionContext): Future[Either[String, InferredSchema]] =
    Future.successful(config.result)
}

/** Service-level coverage for HEL-468: `CreateSourceEnvelope.build` driven directly against a
 *  test-connector fixture, proving the envelope helper works for any `ConnectorDriver[Config]`
 *  implementation — not just `SqlConnectorDriver`/`RestApiConnectorDriver` — with no per-connector envelope
 *  code required. `SourceServiceSpec`'s `createSql`/`createRest` tests (unmodified by this ticket)
 *  are the byte-identical-output signal for the two existing call sites; this spec is the "new
 *  connector gets the envelope by construction" signal. */
class CreateSourceEnvelopeSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val ec: ExecutionContext = ExecutionContext.global

  private var embeddedPostgres: EmbeddedPostgres   = _
  private var db: JdbcBackend.Database             = _
  private var dataSourceRepo: DataSourceRepository = _

  private val owner = UserId(UUID.randomUUID().toString)
  private val user  = AuthenticatedUser(owner)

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
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close()
    super.afterAll()
  }

  private def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  private def cleanDb(): Unit = {
    import slick.jdbc.PostgresProfile.api._
    await(db.run(sqlu"TRUNCATE TABLE data_sources RESTART IDENTITY CASCADE"))
  }

  private def insertedSource(name: String): RestSource = {
    val now = Instant.now()
    val source = RestSource(
      id        = DataSourceId(UUID.randomUUID().toString),
      name      = name,
      ownerId   = user.id,
      createdAt = now,
      updatedAt = now,
      config    = RestApiConfig(connectorId = "conn-1", endpoint = "http://example.invalid/data", method = "GET")
    )
    await(dataSourceRepo.insert(source, user)).asInstanceOf[RestSource]
  }

  "CreateSourceEnvelope.build" should {

    "produce inferredSchema = None and fetchError = Some(err) verbatim when the connector's inferSchema fails" in {
      cleanDb()
      val inserted = insertedSource("Broken Fixture")
      val config   = EnvelopeFixtureConfig(Left("fixture unreachable"))

      val result = await(CreateSourceEnvelope.build(EnvelopeFixtureConnector, config, inserted, Instant.now(), dataSourceRepo, user))

      result.inferredSchema shouldBe None
      result.fetchError shouldBe Some("fixture unreachable")
    }

    "persist the inferred schema onto the source and return fetchError = None when the connector's inferSchema succeeds" in {
      cleanDb()
      val inserted = insertedSource("Working Fixture")
      val schema = InferredSchema(Seq(
        InferredField(name = "sku", displayName = "sku", dataType = DataFieldType.StringType, nullable = false),
        InferredField(name = "qty", displayName = "qty", dataType = DataFieldType.IntegerType, nullable = false)
      ))
      val config = EnvelopeFixtureConfig(Right(schema))

      val result = await(CreateSourceEnvelope.build(EnvelopeFixtureConnector, config, inserted, Instant.now(), dataSourceRepo, user))

      result.fetchError shouldBe None
      val fields = result.inferredSchema.getOrElse(fail("expected an inferred schema")).fields
      fields.map(_.name) should contain theSameElementsAs Seq("sku", "qty")
      fields.find(_.name == "sku").get.dataType shouldBe "string"
      fields.find(_.name == "qty").get.dataType shouldBe "integer"

      val persisted = await(dataSourceRepo.findByIdOwned(inserted.id, user))
      persisted.map(ds => await(StoredColumns.of(dataSourceRepo, ds.id)).map(_.name)) shouldBe Some(Vector("sku", "qty"))
    }

    // HEL-1013 D9: one wire field covers create and infer; None is omitted so every existing body is byte-identical.
    "carry pagingNotice on the create response's inferredSchema when inference saw a paged response, and omit it otherwise" in {
      import spray.json._
      val protocol = new DataSourceProtocol {}
      cleanDb()
      val fields = Seq(InferredField(name = "sku", displayName = "sku", dataType = DataFieldType.StringType, nullable = false))
      def wire(looksPaged: Boolean): JsObject = {
        val inserted = insertedSource(s"Paged $looksPaged")
        val result = await(CreateSourceEnvelope.build(EnvelopeFixtureConnector, EnvelopeFixtureConfig(Right(InferredSchema(fields, looksPaged = looksPaged))), inserted, Instant.now(), dataSourceRepo, user))
        protocol.createSourceResponseFormat.write(result).asJsObject.fields("inferredSchema").asJsObject
      }
      wire(looksPaged = true).fields.get("pagingNotice").collect { case JsString(v) => v }.exists(_.contains("first page")) shouldBe true
      wire(looksPaged = false).fields.keySet shouldBe Set("fields")
    }

    // HEL-861 (design D6, task 7.6a): the create-time advisory, composed generically from
    // whatever the connector's inferSchema measured -- content-asserted, not key-presence-asserted.

    "populates rowCapNotice naming both the observed count and the cap when inference observes more rows than the cap" in {
      cleanDb()
      val inserted = insertedSource("Over-Cap Fixture")
      val schema = InferredSchema(
        Seq(InferredField(name = "sku", displayName = "sku", dataType = DataFieldType.StringType, nullable = false)),
        observedRowCount = Some(3303L)
      )
      val config = EnvelopeFixtureConfig(Right(schema))

      val result = await(CreateSourceEnvelope.build(EnvelopeFixtureConnector, config, inserted, Instant.now(), dataSourceRepo, user))

      result.rowCapNotice shouldBe defined
      result.rowCapNotice.get should include("3303")
      result.rowCapNotice.get should include("1000")
    }

    "leaves rowCapNotice absent when inference observes fewer rows than the cap" in {
      cleanDb()
      val inserted = insertedSource("Under-Cap Fixture")
      val schema = InferredSchema(
        Seq(InferredField(name = "sku", displayName = "sku", dataType = DataFieldType.StringType, nullable = false)),
        observedRowCount = Some(42L)
      )
      val config = EnvelopeFixtureConfig(Right(schema))

      val result = await(CreateSourceEnvelope.build(EnvelopeFixtureConnector, config, inserted, Instant.now(), dataSourceRepo, user))

      result.rowCapNotice shouldBe None
    }

    "leaves rowCapNotice absent when the connector could not measure a total (e.g. SQL-shaped inference)" in {
      cleanDb()
      val inserted = insertedSource("Unknown-Total Fixture")
      val schema = InferredSchema(
        Seq(InferredField(name = "sku", displayName = "sku", dataType = DataFieldType.StringType, nullable = false)),
        observedRowCount = None
      )
      val config = EnvelopeFixtureConfig(Right(schema))

      val result = await(CreateSourceEnvelope.build(EnvelopeFixtureConnector, config, inserted, Instant.now(), dataSourceRepo, user))

      result.rowCapNotice shouldBe None
    }
  }
}
