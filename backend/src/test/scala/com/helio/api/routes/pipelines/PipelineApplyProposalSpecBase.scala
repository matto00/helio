package com.helio.api.routes.pipelines

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.api._
import com.helio.api.http.AuthDirectives
import com.helio.api.http.SessionCookies
import com.helio.services.sources.ContentSourceSupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.domain.model.{AuthenticatedUser, UserId}
import com.helio.domain.connectors.{RestApiConnectorDriver, SchemaUnits}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository}
import com.helio.infrastructure.persistence.auth.ConnectorCredentialRepository
import com.helio.services.auth.{EncryptedSecretBackend, EnvMasterKeyProvider}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.storage.{FileSystem, ListPage}
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.auth.{ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.spark.{PipelineRunCache, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.JdbcBackend
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import scala.concurrent.{Await, Future}
import scala.concurrent.duration.DurationInt

/** Shared fixture for the `POST /api/pipelines/apply-proposal` route specs
 *  (HEL-383) under real RLS (non-BYPASSRLS app pool) — mirrors
 *  `ApplyProposalSpecBase`'s structure exactly.
 *
 *  Holds the embedded-Postgres + Flyway migration, the real-RLS
 *  `helio_app_test`/`helio_privileged` pools, a stub `RestApiConnectorDriver`
 *  configurable per-URL (so the same fixture exercises both a successful and
 *  a failing inline `rest_api` schema fetch), a pre-seeded static source
 *  owned by the caller (`existingSourceId`) and one owned by another user
 *  (`otherUserSourceId`), teardown, and the request/count helpers shared by
 *  every concrete apply-proposal spec. */
abstract class PipelineApplyProposalSpecBase
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll {

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped

  private var embeddedPostgres: EmbeddedPostgres = _
  private var appDb: JdbcBackend.Database        = _
  private var privilegedDb: JdbcBackend.Database = _
  private var ctx: DbContext                     = _
  protected var routes: Route                    = _
  protected var connectorRepo: ConnectorRepository = _

  protected val userId  = "00000000-0000-0000-0000-0000000000c1"
  protected val otherId = "00000000-0000-0000-0000-0000000000c2"
  protected val session = "valid-session"

  // Seeded via the privileged pool in beforeAll — see seedFixtures.
  protected var existingSourceId  = ""
  protected var otherUserSourceId = ""

  // Configurable inline REST fetch outcome, keyed on `config.url` — lets one
  // connector instance exercise both a successful schema fetch (task 4.4)
  // and a curated failure (task 4.6) without per-test wiring.
  protected val RestSuccessUrl = "https://rest.test/ok"
  protected val RestFailureUrl = "https://rest.test/fail"

  // HEL-758 task 4.4: a source whose FIRST fetch (schema inference, at inline
  // source creation) succeeds, and every SUBSEQUENT fetch (the pipeline's
  // actual run, reached moments later in the same apply-proposal call) fails
  // — simulates "the endpoint becomes unreachable between schema inference
  // and the run" (spec.md's "run-time fetch failure" scenario, distinct from
  // RestFailureUrl's fails-at-schema-inference-time scenario). Call-counted
  // rather than a second static URL because both call sites share the exact
  // same connector.fetch/inferSchema code path — there is no other way to
  // make schema inference and the run diverge deterministically.
  protected val RestRunFailUrl = "https://rest.test/run-fail"
  private val restRunFailCallCount = new AtomicInteger(0)

  // HEL-822: a bare-`url` create/inline-proposal source synthesizes a real (UUID-`id`d)
  // implicit Connector and splits the URL into baseUrl+endpoint — `connectorId` on the
  // resolved `RestApiConfig` is no longer the fixture's own URL constant. Match on
  // `config.endpoint` (the URL's path, preserved verbatim by the split/join round-trip)
  // instead, which stays stable across the synthesis.
  private val stubConnector = new RestApiConnectorDriver(Some { config =>
    if (config.endpoint == "/fail") Future.successful(Left("connector: endpoint unreachable"))
    else if (config.endpoint == "/run-fail") {
      // HEL-1638: apply's propose-time dry run fetches the schema once, then `createRest` again, so the run is the third call.
      if (restRunFailCallCount.getAndIncrement() < 2)
        Future.successful(Right(JsArray(JsObject("name" -> JsString("alice"), "score" -> JsNumber(1)))))
      else
        Future.successful(Left("connector: endpoint unreachable"))
    } else Future.successful(Right(JsArray(JsObject("name" -> JsString("alice"), "score" -> JsNumber(1)))))
  })

  /** HEL-1841: the REST driver `ApiRoutes` is built with. A subclass overrides this to run the REAL driver (for example
   *  against a local server); `connectorRepo` and the credential repo are the fixture's own, for the driver's
   *  connector-backed fetches. */
  protected def restDriver(connectorRepo: ConnectorRepository, credentialRepo: ConnectorCredentialRepository): RestApiConnectorDriver =
    stubConnector

  /** HEL-2215: the schema units the routes open; a subclass injects its own pool (production: the shared rows pool). */
  protected def schemaUnits: SchemaUnits = SchemaUnits.production

  private val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(if (token == session) Some(AuthenticatedUser(UserId(userId))) else None)
  }

  private val stubFileSystem: FileSystem = new FileSystem {
    def write(path: String, bytes: Array[Byte]): Future[Unit]                                        = Future.successful(())
    def read(path: String): Future[Array[Byte]]                                                      = Future.successful(Array.empty)
    def delete(path: String): Future[Unit]                                                           = Future.successful(())
    def exists(path: String): Future[Boolean]                                                        = Future.successful(false)
    def list(prefix: String, cursor: Option[String] = None, pageSize: Int = 1000): Future[ListPage] = Future.successful(ListPage(Seq.empty, None))
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    val superDs = embeddedPostgres.getPostgresDatabase
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration").load().migrate()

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
      // HEL-1498: panel writers call the SECURITY DEFINER lock function; production's app role is the migrating role (EXECUTE granted by V129), this fixture's is not.
      RlsTestRoleGrants.grantAndProve(stmt.getConnection, "helio_app_test")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_privileged")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE, TRUNCATE ON ALL TABLES IN SCHEMA public TO helio_privileged")
      stmt.execute("GRANT USAGE, SELECT, UPDATE ON ALL SEQUENCES IN SCHEMA public TO helio_privileged")
      stmt.close()
    } finally superConn.close()

    val privCfg = new HikariConfig()
    privCfg.setDataSource(superDs); privCfg.setMaximumPoolSize(5)
    privCfg.setConnectionInitSql("SET ROLE helio_privileged")
    privilegedDb = JdbcBackend.Database.forDataSource(new HikariDataSource(privCfg), Some(5))

    val appCfg = new HikariConfig()
    appCfg.setDataSource(superDs); appCfg.setMaximumPoolSize(5)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(5))

    ctx = new DbContext(appDb, privilegedDb)(typedSystem.executionContext)

    val routeEc          = typedSystem.executionContext
    val dashboardRepo    = new DashboardRepository(ctx)(routeEc)
    val panelRepo        = new PanelRepository(ctx)(routeEc)
    val dataSourceRepo   = new DataSourceRepository(ctx)(routeEc)
    val userRepo         = new UserRepository(appDb)(routeEc)
    val userPrefRepo     = new UserPreferenceRepository(appDb)(routeEc)
    val permissionRepo   = new ResourcePermissionRepository(ctx)(routeEc)
    val pipelineRepo     = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    val pipelineStepRepo = new PipelineStepRepository(ctx)(routeEc)
    val pipelineRunRepo  = new PipelineRunRepository(ctx)(routeEc)
    val credentialRepo   = new ConnectorCredentialRepository(ctx, new EncryptedSecretBackend(new EnvMasterKeyProvider()))(routeEc)
    connectorRepo        = new ConnectorRepository(ctx, credentialRepo)(routeEc)

    routes = new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo,
      stubFileSystem, restDriver(connectorRepo, credentialRepo),
      userRepo, stubSessionRepo, userPrefRepo, pipelineRepo, pipelineStepRepo,
      new PipelineRunCache(), new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(routeEc),
      pipelineRunRepo = pipelineRunRepo,
      // HEL-822: SourceService.createRest's bare-url dual-support path needs a real
      // ConnectorRepository (constructed by ApiRoutes when dbContext is present) to
      // synthesize an implicit Connector for this fixture's inline `{"url": ...}` sources.
      dbContext = ctx,
      // HEL-952 task 8.1b: admits this fixture's known-safe "localhost" SQL host past the
      // egress guard (real, unmodified isBlockedAddress for every other host) — repairs the
      // inline-sql-source create/run coverage in sibling specs sharing this base now that
      // createSql/connect enforce the guard.
      sqlUrlIsBlocked = (host, addr) => if (host == "localhost") false else ContentSourceSupport.isBlockedAddress(addr),
      schemaUnits = schemaUnits
    ).routes

    seedFixtures()
  }

  private def seedFixtures(): Unit = {
    val srcId      = UUID.randomUUID().toString
    val srcTypeId  = UUID.randomUUID().toString
    val otherSrcId = UUID.randomUUID().toString
    val otherTypeId = UUID.randomUUID().toString
    existingSourceId  = srcId
    otherUserSourceId = otherSrcId
    val staticPayload = """{"columns":[{"name":"name","type":"string"}],"rows":[["seed"]]}"""
    await(ctx.withSystemContext(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userId::uuid, 'c1@helio.test', now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($otherId::uuid, 'c2@helio.test', now())""",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($srcId::uuid, 'existing-static', 'dataset', $staticPayload::jsonb, $userId::uuid, now(), now())""",
      
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
             VALUES ($otherSrcId::uuid, 'other-static', 'dataset', $staticPayload::jsonb, $otherId::uuid, now(), now())"""
    )))
  }

  override def afterAll(): Unit = {
    appDb.close(); privilegedDb.close(); embeddedPostgres.close(); super.afterAll()
  }

  // HEL-758 task 4.4: exposes the embedded Postgres port (embeddedPostgres
  // itself stays private, set up in beforeAll) so a subclass can seed an
  // inline sql source config that's actually reachable, mirroring
  // SqlConnectorSpec's own `liveConfig` pattern.
  protected def sqlPort: Int = embeddedPostgres.getPort

  /** HEL-2238: the privileged context, for a spec that seeds or reads a stored column list. */
  protected def systemDb: DbContext = ctx

  /** HEL-2238: a dataset source owned by `owner` whose stored `inferred_schema` has `columns` entries (`sleeper_f0000001`, `nameLength` (at least 7) characters
   *  each, 16 by default, type `integer`, `nullable` false), built inside Postgres so a Sleeper-sized list is never one Scala string. Returns its id. */
  protected def seedStoredSchemaSource(name: String, columns: Int, owner: String = userId, nameLength: Int = 16): String = {
    val id            = UUID.randomUUID().toString
    val prefixLength  = nameLength - 7
    val staticPayload = """{"columns":[{"name":"name","type":"string"}],"rows":[["seed"]]}"""
    Await.result(
      ctx.withSystemContext(
        sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at, inferred_schema)
               VALUES ($id::uuid, $name, 'dataset', $staticPayload::jsonb, $owner::uuid, now(), now(),
                       (SELECT jsonb_agg(jsonb_build_object('name', left('sleeper_f' || repeat('x', 200), $prefixLength) || lpad(i::text, 7, '0'), 'type', 'integer', 'nullable', false) ORDER BY i)
                          FROM generate_series(1, $columns) AS g(i)))"""
      ),
      180.seconds
    )
    id
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)
  // HEL-287: session auth via a `helio_session` cookie; mutating requests also need the CSRF header.
  protected def sessionCookie = Cookie(SessionCookies.Name -> session)
  protected def csrfHeader    = RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue)
  protected def json(s: String) = HttpEntity(ContentTypes.`application/json`, s)

  protected def apply(body: String) =
    Post("/api/pipelines/apply-proposal", json(body)).addHeader(sessionCookie).addHeader(csrfHeader)

  protected def dataSourceCount(): Int  = countRows("data_sources")
  protected def pipelineCount(): Int    = countRows("pipelines")
  protected def pipelineStepCount(): Int = countRows("pipeline_steps")

  // HEL-904 task 2.10: `dataTypeCount()` removed outright -- `data_types` is
  // dropped, and no proposal apply path has created a DataType since task
  // 3.5/3.8 retired the DataType-minting create-path.
  private def countRows(table: String): Int = table match {
    case "data_sources"   => await(ctx.withSystemContext(sql"SELECT COUNT(*) FROM data_sources".as[Int].head))
    case "pipelines"      => await(ctx.withSystemContext(sql"SELECT COUNT(*) FROM pipelines".as[Int].head))
    case "pipeline_steps" => await(ctx.withSystemContext(sql"SELECT COUNT(*) FROM pipeline_steps".as[Int].head))
  }

  /** HEL-755 design.md D3: reads the most recent `pipeline_runs` row for
   *  `pipelineId` (status + errorLog), via the privileged pool, mirroring
   *  `countRows`'s existing use of `ctx.withSystemContext` for assertion-only
   *  DB reads. Used to prove a `blocked`/`recordUnrunnable` run was actually
   *  persisted, not only returned transiently in the apply response. */
  protected def latestPipelineRun(pipelineId: String): Option[(String, Option[String])] =
    await(ctx.withSystemContext(
      // pipeline_runs.pipeline_id is TEXT (V24), not UUID — no ::uuid cast.
      sql"""SELECT status, error_log FROM pipeline_runs
            WHERE pipeline_id = $pipelineId
            ORDER BY started_at DESC LIMIT 1""".as[(String, Option[String])].headOption
    ))

  /** HEL-904 task 3.5: `pipelineRepo.create` no longer mints a legacy
   *  DataType, so a proposal-created pipeline's row output is verifiable
   *  only via `node_snapshots` now (no `GET /api/outputs/:id/rows` route
   *  yet — P1.3/HEL-906's job) — a direct, privileged-pool row count,
   *  mirroring `countRows`'s existing convention. */
  protected def nodeSnapshotRowCount(pipelineId: String): Int =
    await(ctx.withSystemContext(
      sql"SELECT COUNT(*) FROM node_snapshots WHERE pipeline_id = $pipelineId".as[Int].head
    ))
}
