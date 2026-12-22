package com.helio.services.sources

import com.helio.api.protocols.sources.{CreateConnectorRequest, CreateSourceRequest, CreateSourceResponse, RestApiConfigPayload}
import com.helio.api.routes.googlesheets.StubGoogleTokenClient
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.features.{FeatureFlagResolver, FeatureFlags}
import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ConnectorCredentialRepository, UserRepository}
import com.helio.infrastructure.persistence.googlesheets.GoogleSheetsGrantRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.ServiceError
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.services.features.FeatureGate
import com.helio.services.googlesheets.{GoogleSheetsScopes, GoogleSheetsTokenWiring}
import com.helio.services.pipelines.PipelineRunService
import com.helio.spark.PipelineRunCache
import com.helio.testkit.VerifiedEmbeddedPostgres
import com.helio.testsupport.FeatureFlagTestSupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.http.scaladsl.Http
import org.apache.pekko.http.scaladsl.model._
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._

import java.net.InetAddress
import java.nio.file.Paths
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.{Base64, UUID}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-2216 task 1.2 (D3, D5): the two read paths with no signed-in viewer, through the real `GoogleSheetsTokenWiring.build`. These are GUARDS (they
 *  pass against the implementation and fail when the gate inside `build` is dropped; the mutation is recorded in the change's evidence).
 *   - a pipeline run (the path the scheduler also takes, `PipelineRunService.submit`) over a Sheets source whose connector OWNER has the flag off
 *     fails with the turned-off message, makes no Google or token-provider call, and leaves the stored source untouched;
 *   - a grantee who runs a shared pipeline over a Sheets source is decided by the CONNECTOR OWNER's tier, whichever tier the grantee is. */
class FeatureFlagSheetsRunSpec extends AnyWordSpec with Matchers with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = ActorSystem(Behaviors.empty, "feature-flag-sheets-run-spec")
  private implicit val ec: ExecutionContext              = typedSystem.executionContext

  private val googleCalls                 = new ConcurrentLinkedQueue[String]()
  private var binding: Http.ServerBinding = _
  private def sheetsBase: String          = s"http://localhost:${binding.localAddress.getPort}/v4"

  private var embeddedPostgres: EmbeddedPostgres           = _
  private var db: JdbcBackend.Database                     = _
  private var ctx: DbContext                               = _
  private var credentials: ConnectorCredentialRepository   = _
  private var grants: GoogleSheetsGrantRepository          = _
  private var connectorRepo: ConnectorRepository           = _
  private var dataSourceRepo: DataSourceRepository         = _
  private var userRepo: UserRepository                     = _

  private val clock = new Clock { override def now(): Instant = Instant.parse("2026-12-18T12:00:00Z") }
  private val stub  = new StubGoogleTokenClient("https://api.helio.test/cb")

  private val OwnerTierId = UUID.randomUUID().toString
  private val FreeId      = UUID.randomUUID().toString
  private val ownerTier   = AuthenticatedUser(UserId(OwnerTierId))
  private val free        = AuthenticatedUser(UserId(FreeId))
  private val expectedRows = Vector(
    JsObject("name" -> JsString("a"), "qty" -> JsNumber(1)),
    JsObject("name" -> JsString("b"), "qty" -> JsNumber(2))
  )

  /** Services over the shared database for one resolver; the real wiring, the real driver, the real run service. */
  private final class Rig(resolver: FeatureFlagResolver) {
    val wiring: GoogleSheetsTokenWiring = GoogleSheetsTokenWiring.build(credentials, grants, stub, clock, resolver, FeatureGate.tierLookup(userRepo))
    private val blocked = (host: String, addr: InetAddress) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr)
    val driver = new RestApiConnectorDriver(
      connectorRepoOpt = Some(connectorRepo), credentialRepoOpt = Some(credentials), isBlocked = blocked,
      tokenSource = Some(wiring.tokenSource), sheetsBaseUrl = sheetsBase
    )
    val gate          = FeatureFlagTestSupport.sheetsOnGate
    val sourceService = new SourceService(dataSourceRepo, driver, connectorRepo = connectorRepo, featureGate = gate)
    val connectors    = new ConnectorEntityService(connectorRepo, isBlocked = blocked, sheetsBaseUrl = sheetsBase, featureGate = gate)
    val runService = new PipelineRunService(
      new PipelineRepository(ctx, dataSourceRepo), new PipelineStepRepository(ctx), dataSourceRepo, new PipelineRunRepository(ctx),
      new PipelineRunCache(), registry = null, new LocalFileSystem(Paths.get("/")), connector = driver,
      isBlocked = blocked, outputRepo = new OutputRepository(ctx), nodeSnapshotRepo = new NodeSnapshotRepository(ctx)
    )
  }

  private def await[T](f: Future[T]): T = Await.result(f, 60.seconds)

  override def beforeAll(): Unit = {
    super.beforeAll()
    binding = Await.result(Http(typedSystem.classicSystem).newServerAt("localhost", 0).bind { req =>
      googleCalls.add(req.uri.path.toString)
      Future.successful(HttpResponse(entity = HttpEntity(ContentTypes.`application/json`, """{"range":"'T'!A1","values":[["name","qty"],["a",1],["b",2]]}""")))
    }, 10.seconds)
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    db  = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx = new DbContext(db, db)
    val bytes = new Array[Byte](32)
    new SecureRandom().nextBytes(bytes)
    val backend = new EncryptedSecretBackend(
      new EnvMasterKeyProvider(Map("CONNECTOR_MASTER_KEY" -> Base64.getEncoder.encodeToString(bytes), "CONNECTOR_MASTER_KEY_ID" -> "hel2216-run-key"))
    )
    credentials    = new ConnectorCredentialRepository(ctx, backend)
    connectorRepo  = new ConnectorRepository(ctx, credentials)
    dataSourceRepo = new DataSourceRepository(ctx)
    grants         = new GoogleSheetsGrantRepository(ctx, credentials)
    userRepo       = new UserRepository(db)
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at, tier) VALUES ($OwnerTierId::uuid, ${s"$OwnerTierId@hel2216.test"}, now(), 'owner')""",
      sqlu"""INSERT INTO users (id, email, created_at, tier) VALUES ($FreeId::uuid, ${s"$FreeId@hel2216.test"}, now(), 'free')"""
    )))
    List(ownerTier, free).foreach(u => await(grants.storeGrant(u.id, StubGoogleTokenClient.RefreshToken1, StubGoogleTokenClient.AccessToken1, clock.now().plusSeconds(3600), GoogleSheetsScopes.Readonly)))
  }

  override def afterAll(): Unit = {
    Await.ready(binding.unbind(), 10.seconds)
    db.close(); embeddedPostgres.close(); typedSystem.terminate()
    super.afterAll()
  }

  // Lazy: a rig needs the Sheets stub's port and the database `beforeAll` starts.
  private lazy val on        = new Rig(FeatureFlagTestSupport.sheetsOn)
  private lazy val ownerOnly = new Rig(FeatureFlagTestSupport.sheetsOwnerOnly)
  private lazy val off       = new Rig(FeatureFlagTestSupport.sheetsOff)

  /** A Sheets connector and source owned by `user`, created through the Sheets-on rig so the read at create works. */
  private def sheetsSource(user: AuthenticatedUser): CreateSourceResponse = {
    val config = JsObject("authType" -> JsString("oauth2"), "oauthProvider" -> JsString("google_sheets"))
    val c      = await(on.connectors.create(CreateConnectorRequest("Sheets", DataSourceKind.RestApi, sheetsBase, Some(config), ""), user)).toOption.get
    val params = Map("spreadsheetId" -> "1AbC", "tab" -> "T", "range" -> "A1:B3")
    await(on.sourceService.createRest(CreateSourceRequest("Sheet", DataSourceKind.RestApi, RestApiConfigPayload(connectorId = Some(c.id.value), parameters = Some(params)), None), user)).toOption.get
  }

  private def pipelineOver(sourceId: String, pipelineOwner: UserId): String = {
    import PostgresProfile.api._
    val pid    = UUID.randomUUID().toString
    val stepId = UUID.randomUUID().toString
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($pid, 'pipe', ${pipelineOwner.value}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pid, $pid, $sourceId, 0)""",
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, enabled, created_at, updated_at, parent_step_id, root_id)
             VALUES ($stepId, $pid, 0, 'limit', '{"count":2000}', true, now(), now(), NULL, $pid)"""
    )))
    pid
  }

  private def grantEditor(pipelineId: String, grantee: UserId): Unit = {
    import PostgresProfile.api._
    await(db.run(sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                        VALUES ('pipeline', $pipelineId, ${grantee.value}::uuid, 'editor', now())"""))
  }

  private def storedSchema(id: String) = await(dataSourceRepo.findByIdInternal(DataSourceId(id))).get.inferredSchema

  private val OffText = FeatureFlags.GoogleSheetsOffMessage

  /** A refused run is the 422 (never the 503 "busy" mapping) that carries the turned-off message (HEL-1964 curated refusal), not the generic
   *  "Pipeline execution failed". Returns the message. */
  private def refusedRun(result: Either[ServiceError, _]): String = {
    val err = result.left.toOption.getOrElse(fail(s"the run was not refused: $result"))
    err shouldBe a[ServiceError.UnprocessableEntity]
    val message = err.asInstanceOf[ServiceError.UnprocessableEntity].message
    message should include(OffText)
    message
  }

  /** The `error_log` the run persisted for a pipeline's one failed run (the text run history shows). */
  private def persistedRunError(pipelineId: String): String = {
    import PostgresProfile.api._
    val rows = await(db.run(sql"""SELECT status, error_log FROM pipeline_runs WHERE pipeline_id = $pipelineId""".as[(String, Option[String])]))
    rows.map(_._1) shouldBe Vector("failed")
    rows.head._2.getOrElse(fail("the failed run persisted no error"))
  }

  "a pipeline run (the scheduled path) over a Sheets source" should {
    "fail when the connector owner has the flag off, with no Google or token-provider call, and keep the source" in {
      val created = sheetsSource(ownerTier)
      val pid     = pipelineOver(created.source.id, ownerTier.id)
      val before  = storedSchema(created.source.id)
      before should not be empty

      googleCalls.clear(); stub.reset()
      refusedRun(await(off.runService.submit(PipelineId(pid), isDry = false, ownerTier)))
      googleCalls.size shouldBe 0
      stub.refreshCalls.size shouldBe 0
      storedSchema(created.source.id) shouldBe before
      persistedRunError(pid) should include(OffText)
    }

    "still run for the connector owner when the flag is on for the owner's tier (the control)" in {
      val created = sheetsSource(ownerTier)
      val pid     = pipelineOver(created.source.id, ownerTier.id)
      googleCalls.clear()
      val result = await(ownerOnly.runService.submit(PipelineId(pid), isDry = false, ownerTier)).fold(e => fail(s"the run was refused: $e"), identity)
      result.rows shouldBe expectedRows
      googleCalls.size shouldBe 1
    }
  }

  "a grantee who runs a shared pipeline over a Sheets source" should {
    "read it when the connector OWNER's tier has the flag on, even if the grantee's tier does not" in {
      val created = sheetsSource(ownerTier)
      val pid     = pipelineOver(created.source.id, ownerTier.id)
      grantEditor(pid, free.id)
      googleCalls.clear()
      val result = await(ownerOnly.runService.submit(PipelineId(pid), isDry = false, free)).fold(e => fail(s"the grantee's run was refused: $e"), identity)
      result.rows shouldBe expectedRows
      googleCalls.size shouldBe 1
    }

    "be refused when the connector owner's tier has the flag off, even if the grantee's tier has it on, and reach no Google" in {
      val created = sheetsSource(free)
      val pid     = pipelineOver(created.source.id, free.id)
      grantEditor(pid, ownerTier.id)
      googleCalls.clear(); stub.reset()
      refusedRun(await(ownerOnly.runService.submit(PipelineId(pid), isDry = false, ownerTier)))
      googleCalls.size shouldBe 0
      stub.refreshCalls.size shouldBe 0
    }
  }
}
