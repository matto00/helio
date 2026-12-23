package com.helio.api.routes.assistant

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.api._
import com.helio.api.http.{AuthDirectives, SessionCookies}
import com.helio.domain.connectors.{RestApiConnectorDriver, SchemaUnits}
import com.helio.domain.model.{AuthenticatedUser, Panel, UserId}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.services.panels.{PlacedLayouts, PlacementSizes}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.assistant.ProposalApplyHooks
import com.helio.services.pipelines.PipelineRunGuardConfig
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.{HelioRouteTest, TempDirectorySupport, VerifiedEmbeddedPostgres}
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpRequest}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.{AtomicBoolean, AtomicInteger}
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future, Promise}

/** HEL-2043: the shared fixture of the assistant proposal-outcome route specs. The WHOLE route tree (`ApiRoutes`) runs
 *  on an embedded Postgres under real RLS (a non-BYPASSRLS app role), so every kind is applied by the REAL services.
 *  Two seams stand in for faults and timing: [[FaultPanelRepository]] (a panel write fails on demand, after the
 *  dashboard or pipeline it belongs to exists) and [[GateHooks]] (a latch held between the claim and the write, so two
 *  applies genuinely overlap). */
abstract class AssistantProposalOutcomeSpecBase
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with TempDirectorySupport {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  protected var embeddedPostgres: EmbeddedPostgres = _
  protected var ctx: DbContext                     = _
  private var appDb: JdbcBackend.Database          = _
  private var privilegedDb: JdbcBackend.Database   = _
  protected var routes: Route                      = _

  protected val userId  = "00000000-0000-0000-0000-0000000000e1"
  protected val otherId = "00000000-0000-0000-0000-0000000000e2"
  protected val session = "valid-session"

  /** A panel write fails while `armed` (the `PanelService` create path: `insertPlaced` and `insertBatchPlaced`). */
  protected val panelFault = new AtomicBoolean(false)

  /** A panel write answers "no such dashboard" (a `Left` the services see and compensate for), while `armed`. */
  protected val panelRefuse = new AtomicBoolean(false)

  /** The latch: while `held`, an apply waits (after its claim) until `release()`; `entered` counts applies that got there. */
  protected object GateHooks extends ProposalApplyHooks {
    val entered      = new AtomicInteger(0) // applies that won the claim and reached the write
    val claimEntered = new AtomicInteger(0) // applies that passed the early read and reached the claim
    private var writeGate: Option[Promise[Unit]] = None // armed: only the FIRST entrant waits on it, so a mutant that lets a second apply through is not hung
    private var heldWrite: Option[Promise[Unit]] = None
    private var claimGate: Option[Promise[Unit]] = None // every entrant waits on it
    def hold(): Unit         = synchronized { writeGate = Some(Promise[Unit]()) }
    def release(): Unit      = synchronized { (heldWrite.toSeq ++ writeGate).foreach(_.trySuccess(())); heldWrite = None; writeGate = None }
    def holdClaim(): Unit    = synchronized { claimGate = Some(Promise[Unit]()) }
    def releaseClaim(): Unit = synchronized { claimGate.foreach(_.trySuccess(())); claimGate = None }
    override def beforeClaim(kind: String): Future[Unit] = {
      claimEntered.incrementAndGet()
      synchronized(claimGate).fold(Future.unit)(_.future)
    }
    override def beforeWrite(kind: String): Future[Unit] = {
      entered.incrementAndGet()
      val mine = synchronized { val p = writeGate; if (p.isDefined) { heldWrite = p; writeGate = None }; p }
      mine.fold(Future.unit)(_.future)
    }
  }

  protected class FaultPanelRepository(c: DbContext)(implicit e: ExecutionContext) extends PanelRepository(c) {
    override def insertPlaced(panel: Panel, sizes: PlacementSizes): Future[Option[PlacedLayouts]] =
      if (panelFault.get) Future.failed(new RuntimeException("injected panel write failure"))
      else if (panelRefuse.get) Future.successful(None)
      else super.insertPlaced(panel, sizes)
  }

  protected def guardConfig: PipelineRunGuardConfig = PipelineRunGuardConfig.fromEnv()

  private val stubConnector = new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP"))))

  /** HEL-2215: the REST driver and the schema units `ApiRoutes` is built with; a subclass proving a route's unit overrides them. */
  protected def restDriver: RestApiConnectorDriver = stubConnector
  protected def schemaUnits: SchemaUnits           = SchemaUnits.production
  private val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(if (token == session) Some(AuthenticatedUser(UserId(userId))) else None)
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val superDs = embeddedPostgres.getPostgresDatabase
    Flyway.configure().dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres").locations("classpath:db/migration").load().migrate()
    val superConn = superDs.getConnection
    try {
      val stmt = superConn.createStatement()
      stmt.execute(
        """DO $$ BEGIN
          |  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'helio_app_test') THEN
          |    CREATE ROLE helio_app_test NOSUPERUSER NOCREATEDB NOCREATEROLE NOLOGIN;
          |  END IF;
          |END $$""".stripMargin
      )
      stmt.execute("GRANT helio_app_test TO postgres")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_app_test")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_app_test")
      RlsTestRoleGrants.grantAndProve(stmt.getConnection, "helio_app_test")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_privileged")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public TO helio_privileged")
      stmt.execute("GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO helio_privileged")
      stmt.close()
    } finally superConn.close()

    val privCfg = new HikariConfig(); privCfg.setDataSource(superDs); privCfg.setMaximumPoolSize(5); privCfg.setConnectionInitSql("SET ROLE helio_privileged")
    privilegedDb = JdbcBackend.Database.forDataSource(new HikariDataSource(privCfg), Some(5))
    val appCfg = new HikariConfig(); appCfg.setDataSource(superDs); appCfg.setMaximumPoolSize(8); appCfg.setConnectionInitSql("SET ROLE helio_app_test")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(8))
    ctx = new DbContext(appDb, privilegedDb)(typedSystem.executionContext)

    val ec               = typedSystem.executionContext
    val dashboardRepo    = new DashboardRepository(ctx)(ec)
    val panelRepo        = new FaultPanelRepository(ctx)(ec)
    val dataSourceRepo   = new DataSourceRepository(ctx)(ec)
    val userRepo         = new UserRepository(appDb)(ec)
    val userPrefRepo     = new UserPreferenceRepository(appDb)(ec)
    val permissionRepo   = new ResourcePermissionRepository(ctx)(ec)
    val pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)(ec)
    val pipelineStepRepo = new PipelineStepRepository(ctx)(ec)
    val pipelineRunRepo  = new PipelineRunRepository(ctx)(ec)

    routes = new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo,
      new LocalFileSystem(newTempDir("assistant-proposal-outcome-spec")), restDriver,
      userRepo, stubSessionRepo, userPrefRepo, pipelineRepo, pipelineStepRepo,
      new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(ec),
      pipelineRunRepo = pipelineRunRepo,
      dbContext = ctx,
      pipelineRunGuardConfig = guardConfig,
      proposalApplyHooks = GateHooks,
      schemaUnits = schemaUnits
    ).routes

    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at, tier) VALUES ($userId::uuid, 'e1@helio.test', now(), 'owner')""",
      sqlu"""INSERT INTO users (id, email, created_at, tier) VALUES ($otherId::uuid, 'e2@helio.test', now(), 'owner')"""
    )))
  }

  override def afterAll(): Unit = { appDb.close(); privilegedDb.close(); embeddedPostgres.close(); super.afterAll() }

  protected def await[T](f: Future[T]): T = Await.result(f, 30.seconds)
  protected def sessionCookie = Cookie(SessionCookies.Name -> session)
  protected def csrfHeader    = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
  protected def json(s: String) = HttpEntity(ContentTypes.`application/json`, s)
  protected def authed(r: HttpRequest): HttpRequest = r.addHeader(sessionCookie).addHeader(csrfHeader)

  // ── transcript seeding (through the real append route; the transcript is user-writable by design) ──────────────

  protected def newConversation(): String = {
    var id = ""
    authed(Post("/api/assistant-conversations", json("""{"title":"c"}"""))) ~> routes ~> check { id = responseAs[String].parseJson.asJsObject.fields("id").convertTo[String] }
    id
  }

  private def toolUse(id: String, name: String, input: String) =
    s"""{"role":"assistant","content":[{"blockType":"tool_use","id":"$id","name":"$name","input":$input}]}"""
  private def toolResult(id: String, content: String, isError: Boolean = false) =
    s"""{"role":"user","content":[{"blockType":"tool_result","toolUseId":"$id","content":${JsString(content).compactPrint},"isError":$isError}]}"""

  /** Appends a proposing tool call and its successful result. */
  protected def seedProposal(conv: String, toolUseId: String, tool: String, input: String, result: String = """{"valid":true}"""): Unit =
    appendTurns(conv, Seq(toolUse(toolUseId, tool, input), toolResult(toolUseId, result)))

  protected def appendTurns(conv: String, turns: Seq[String]): Unit =
    authed(Post(s"/api/assistant-conversations/$conv/messages", json(s"""{"turns":[${turns.mkString(",")}]}"""))) ~> routes ~> check {
      status.intValue shouldBe 200
    }

  protected def appendRawResult(conv: String, toolUseId: String, content: String, isError: Boolean): Unit =
    appendTurns(conv, Seq(toolResult(toolUseId, content, isError)))

  protected def appendRawUse(conv: String, toolUseId: String, name: String, input: String): Unit = appendTurns(conv, Seq(toolUse(toolUseId, name, input)))

  // ── requests ─────────────────────────────────────────────────────────────────────────────────────────────────

  protected def applyReq(conv: String, toolUseId: String, body: String): HttpRequest =
    authed(Post(s"/api/assistant-conversations/$conv/proposals/$toolUseId/apply", json(body)))
  protected def rejectReq(conv: String, toolUseId: String): HttpRequest =
    authed(Post(s"/api/assistant-conversations/$conv/proposals/$toolUseId/reject"))

  protected def outcomesOf(conv: String): Vector[JsObject] = {
    var out = Vector.empty[JsObject]
    authed(Get(s"/api/assistant-conversations/$conv")) ~> routes ~> check {
      out = responseAs[String].parseJson.asJsObject.fields("proposalOutcomes").convertTo[Vector[JsObject]]
    }
    out
  }
  protected def outcomeOf(conv: String, toolUseId: String): Option[JsObject] = outcomesOf(conv).find(_.fields("toolUseId") == JsString(toolUseId))
  protected def outcomeRows(conv: String): Int =
    await(ctx.withSystemContext(sql"SELECT COUNT(*) FROM assistant_proposal_outcomes WHERE conversation_id = $conv".as[Int].head))

  /** Decides a stored outcome behind the service's back (as a second actor would), to prove a late finalize never overwrites it. */
  protected def forceOutcomeStatus(conv: String, toolUseId: String, status: String): Unit =
    await(ctx.withSystemContext(sqlu"UPDATE assistant_proposal_outcomes SET status = $status WHERE conversation_id = $conv AND tool_use_id = $toolUseId"))

  /** Moves a stored outcome's `updated_at` (an `applying` row older than 30 minutes reads as `interrupted`). */
  protected def ageOutcome(conv: String, toolUseId: String, to: Instant): Unit =
    await(ctx.withSystemContext(sqlu"UPDATE assistant_proposal_outcomes SET updated_at = ${Timestamp.from(to)} WHERE conversation_id = $conv AND tool_use_id = $toolUseId"))

  /** A `dataset` source owned by the test user, for a pipeline that needs an existing root. */
  protected def seedDatasetSource(): String = {
    val id = UUID.randomUUID().toString
    val schema = """[{"name":"quantity","type":"integer","required":true}]"""
    await(ctx.withSystemContext(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, dataset_schema)
             VALUES ($id::uuid, ${"ds-" + id}, 'dataset', '{}'::jsonb, $userId::uuid, now(), now(), $schema::jsonb)"""
    ))
    id
  }

  // ── counts ───────────────────────────────────────────────────────────────────────────────────────────────────

  protected def count(table: String): Int = table match {
    case "dashboards"     => await(ctx.withSystemContext(sql"SELECT COUNT(*) FROM dashboards".as[Int].head))
    case "panels"         => await(ctx.withSystemContext(sql"SELECT COUNT(*) FROM panels".as[Int].head))
    case "pipelines"      => await(ctx.withSystemContext(sql"SELECT COUNT(*) FROM pipelines".as[Int].head))
    case "data_sources"   => await(ctx.withSystemContext(sql"SELECT COUNT(*) FROM data_sources".as[Int].head))
  }
  protected def counts(): Map[String, Int] = Seq("dashboards", "panels", "pipelines", "data_sources").map(t => t -> count(t)).toMap

  // ── proposal bodies ──────────────────────────────────────────────────────────────────────────────────────────

  protected def dashboardProposal(name: String): String = s"""{"dashboardName":"$name","panels":[{"title":"Notes","type":"text"}]}"""
  protected def pipelineProposal(name: String): String =
    s"""{"pipelineName":"$name","roots":[{"type":"static","name":"$name Static","config":{"columns":[{"name":"name","type":"string"}],"rows":[["a"]]}}],"steps":[],"outputs":[{"kind":"table","name":"$name Output"}]}"""
  protected def combinedProposal(name: String): String =
    s"""{"pipeline":${pipelineProposal(name)},"dashboard":{"dashboardName":"$name Board","panels":[{"title":"Notes","type":"text"}]}}"""
}
