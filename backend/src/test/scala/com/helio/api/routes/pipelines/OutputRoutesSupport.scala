package com.helio.api.routes.pipelines

import com.helio.testsupport.RlsTestRoleGrants
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import com.helio.testsupport.DatasetRowsTestSupport
import com.helio.api.JsonProtocols
import com.helio.api.ErrorResponse
import com.helio.api.http.{AccessCheckerImpl, ResourceType => AclResourceType, ResourceTypeRegistry}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.domain.steps.RenameConfig
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineRootRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.auth.AccessChecker
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.PanelService
import com.helio.services.pipelines.{OutputService, PipelineRunService}
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.PipelineRunCache
import com.helio.api.protocols.panels.CreatePanelRequest
import com.zaxxer.hikari.{HikariConfig, HikariDataSource}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import org.apache.pekko.http.scaladsl.server.Directives.concat
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.collection.concurrent.TrieMap
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1977: shared lifecycle, fixtures and helpers of [[OutputRoutesSpec]] and its siblings, moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait OutputRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with TempDirectorySupport =>

  /** Give-up bound only (C6): the poll ends the moment the backfilled rows are materialized. */
  protected val BackfillMaterializedStateWaitDeadline = 5.seconds

  /** Give-up bound only (HEL-1356): the await returns the moment the backfill Future completes. */
  protected val BackfillCompletionDeadline = 10.seconds

  /** HEL-1356: the Future `OutputService` hands to its `backfillObserver`, keyed by Output id. */
  protected val backfillFutures = new TrieMap[OutputId, Future[Unit]]()

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContext                   = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres           = _
  protected var db: JdbcBackend.Database                     = _
  protected var appDb: JdbcBackend.Database                  = _
  protected var dataSourceRepo: DataSourceRepository         = _
  protected var pipelineRepo: PipelineRepository             = _
  protected var pipelineRootRepo: PipelineRootRepository     = _
  protected var outputRepo: OutputRepository                 = _
  protected var nodeSnapshotRepo: NodeSnapshotRepository      = _
  protected var pipelineRunRepo: PipelineRunRepository       = _
  protected var pipelineStepRepo: PipelineStepRepository     = _
  protected var panelRepo: PanelRepository                   = _
  protected var dashboardRepo: DashboardRepository            = _
  protected var permissionRepo: ResourcePermissionRepository = _
  protected var accessChecker: AccessChecker                 = _
  protected var outputService: OutputService                 = _
  protected var sharedRunService: PipelineRunService          = _
  protected var dashboardService: DashboardService            = _
  protected var panelService: PanelService                    = _

  protected val ownerId   = UUID.randomUUID().toString
  protected val granteeId = UUID.randomUUID().toString
  protected val otherId   = UUID.randomUUID().toString
  protected val owner   = AuthenticatedUser(UserId(ownerId))
  protected val grantee = AuthenticatedUser(UserId(granteeId))
  protected val other   = AuthenticatedUser(UserId(otherId))

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))

    // Non-superuser app-pool role for the RLS-backed sharing/owner-only
    // checks this spec exercises (`outputs_select`/`outputs_update`/
    // `outputs_delete`, V94) -- a superuser connection would make every
    // `withUserContext` assertion below vacuous (RLS is bypassed entirely
    // for a superuser or `helio_privileged`/BYPASSRLS role). Mirrors
    // `V94OutputsMigrationFixture`'s role setup exactly.
    val superConn = embeddedPostgres.getPostgresDatabase.getConnection
    try {
      val stmt = superConn.createStatement()
      stmt.execute("CREATE ROLE helio_app_test_output_routes NOSUPERUSER NOCREATEDB NOCREATEROLE NOLOGIN")
      stmt.execute("GRANT helio_app_test_output_routes TO postgres")
      stmt.execute("GRANT USAGE ON SCHEMA public TO helio_app_test_output_routes")
      stmt.execute("GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO helio_app_test_output_routes")
      RlsTestRoleGrants.grantAndProve(stmt.getConnection, "helio_app_test_output_routes")
      stmt.close()
    } finally {
      superConn.close()
    }
    val appCfg = new HikariConfig()
    appCfg.setDataSource(embeddedPostgres.getPostgresDatabase)
    appCfg.setMaximumPoolSize(10)
    appCfg.setConnectionInitSql("SET ROLE helio_app_test_output_routes")
    appDb = JdbcBackend.Database.forDataSource(new HikariDataSource(appCfg), Some(10))

    val ctx = new DbContext(appDb, db)(routeEc)

    dataSourceRepo = new DataSourceRepository(ctx)(routeEc)
    pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    outputRepo     = new OutputRepository(ctx)(routeEc)
    nodeSnapshotRepo = new NodeSnapshotRepository(ctx)(routeEc)
    panelRepo      = new PanelRepository(ctx)(routeEc)
    dashboardRepo  = new DashboardRepository(ctx)(routeEc)
    permissionRepo = new ResourcePermissionRepository(ctx)(routeEc)

    val registry = new ResourceTypeRegistry(
      AclResourceType("dashboard",   id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("panel",       id => panelRepo.findByIdInternal(PanelId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("data-source", id => dataSourceRepo.findByIdInternal(DataSourceId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("pipeline",    id => pipelineRepo.findByIdInternal(PipelineId(id)).map(_.map(_.ownerId.value)))
    )
    accessChecker = new AccessCheckerImpl(permissionRepo, registry)
    pipelineRunRepo  = new PipelineRunRepository(ctx)(routeEc)
    pipelineStepRepo = new PipelineStepRepository(ctx)(routeEc)
    // HEL-947: shared across every `routesFor(user)` call below (a fresh `PipelineRunService`
    // per request would work too -- `backfillOutputNode` is stateless -- but one instance mirrors
    // how the real `ApiRoutes` wiring shares a single service instance across requests).
    sharedRunService = new PipelineRunService(
      pipelineRepo, pipelineStepRepo, dataSourceRepo, pipelineRunRepo,
      new PipelineRunCache(), null, new LocalFileSystem(newTempDir("output-routes-shared")),
      outputRepo = outputRepo, nodeSnapshotRepo = nodeSnapshotRepo
    )(routeEc)
    pipelineRootRepo = new PipelineRootRepository(ctx)(routeEc)
    outputService = new OutputService(
      outputRepo, panelRepo, accessChecker, auditService = null, pipelineRunRepo, nodeSnapshotRepo,
      pipelineRunService = sharedRunService, pipelineRootRepo = pipelineRootRepo,
      backfillObserver = (id, done) => backfillFutures.put(id, done)
    )(routeEc)
    dashboardService = new DashboardService(dashboardRepo, accessChecker, outputRepo = outputRepo)(routeEc)
    panelService      = new PanelService(panelRepo, accessChecker, dashboardRepo, null, outputRepo)(routeEc)

    seedUsers()
  }

  override def afterAll(): Unit = {
    appDb.close(); db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def seedUsers(): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"owner-$ownerId@helio.test"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($granteeId::uuid, ${s"grantee-$granteeId@helio.test"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($otherId::uuid, ${s"other-$otherId@helio.test"}, now())"""
    )))
  }

  protected def routesFor(user: AuthenticatedUser): Route = {
    concat(
      new OutputRoutes(outputService, user)(routeEc).routes,
      new PipelineRunStatusRoutes(sharedRunService, user)(routeEc).routes
    )
  }

  /** Real source -> pipeline chain, owned by `owner`, with an editor grant
   *  on the pipeline for `grantee` (mirrors V39's `helio_can_access_pipeline`
   *  sharing rule this whole test class exercises). */
  protected def newSharedPipeline(): PipelineId = {
    val now    = Instant.now()
    val source = DatasetSource(DataSourceId(UUID.randomUUID().toString), "src", owner.id, now, now)
    val createdSource = await(dataSourceRepo.insert(source, owner))
    val pipeline = await(pipelineRepo.create("pipe", Vector(createdSource.id), owner)).getOrElse(
      throw new IllegalStateException("newSharedPipeline fixture: pipeline create failed")
    )
    val pipelineId = PipelineId(pipeline.id)
    await(permissionRepo.insert(ResourcePermission("pipeline", pipelineId.value, Some(grantee.id), Role.Editor, now)))
    pipelineId
  }
  /** Raw INSERT into `data_sources` with an actual queryable `static` config -- mirrors
   *  `PipelineRunServiceSeedSupport.seedDsWithData`'s pattern. Needed because `newSharedPipeline`'s
   *  fixture `DatasetSource`s carry no rows at all (fine for the status-code/shape-only preview
   *  tests above, useless for asserting WHICH root's rows a preview actually returns). */
  protected def seedStaticSourceWithRows(name: String, value: String): DataSourceId = {
    import PostgresProfile.api._
    val dsId = UUID.randomUUID().toString
    val config = s"""{"columns":[{"name":"v","type":"string"}],"rows":[["$value"]]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
        VALUES ($dsId, $name, 'dataset', '{}', ${owner.id.value}::uuid, now(), now())""",
      DatasetRowsTestSupport.seedActionsFromRaw(dsId, config)
    )))
    DataSourceId(dsId)
  }

  /** A two-root pipeline, both roots bound to a REAL, content-distinguishable `static`
   *  DataSource (`seedStaticSourceWithRows`) -- root 0's rows are `"root0-row"`, root 1's are
   *  `"root1-row"`. Returns `(pipelineId, root0Id, root1Id)`. */
  protected def newTwoRootPipelineWithDistinctContent(): (PipelineId, PipelineRootId, PipelineRootId) = {
    val src0 = seedStaticSourceWithRows("src0", "root0-row")
    val pipeline = await(pipelineRepo.create("multi-root-preview", Vector(src0), owner)).getOrElse(
      throw new IllegalStateException("newTwoRootPipelineWithDistinctContent fixture: pipeline create failed")
    )
    val pipelineId = PipelineId(pipeline.id)
    val root0Id = await(pipelineRootRepo.list(pipelineId, owner)).head.id
    val src1 = seedStaticSourceWithRows("src1", "root1-row")
    val root1 = await(pipelineRootRepo.add(pipelineId, src1, owner))
    (pipelineId, root0Id, root1.id)
  }
  /** A bare `assert` step on `pipelineId`, no parent (trunk root) -- returns its `PipelineStepId`. */
  protected def pipelineStepRepoFor(pipelineId: PipelineId): Future[PipelineStepId] = {
    import com.helio.domain.AssertConfig
    pipelineStepRepo.insertInternal(pipelineId, "assert", AssertConfig(Vector.empty), explicitRootId = None).map(_.id)
  }

  /** Seeds one persisted (non-dry) run with a single error-severity assertion on `stepId`,
   *  `passing` controlling whether it's a real regression guard (both branches exercised). */
  protected def seedRunWithAssertions(pipelineId: PipelineId, stepId: PipelineStepId, passing: Boolean): Unit = {
    val runId = PipelineRunId(UUID.randomUUID().toString)
    await(pipelineRunRepo.insertRunInternal(runId, pipelineId, Instant.now()))
    await(pipelineRunRepo.updateRunTerminalInternal(runId, "succeeded", Instant.now(), Some(1), errorLog = None, truncatedReadsJson = Some(PipelineRunService.EmptyTruncationJson)))
    await(pipelineRunRepo.insertAssertions(runId, Seq(
      AssertionResult(stepId.value, "notNull", Some("amount"), "error", passed = passing, observed = None, message = None)
    )))
  }

  /** Seeds one DRY run (`insertDryRunInternal`, `status = "dry_run"`) with a single
   *  error-severity assertion on `stepId` -- mirrors `onDryRunSuccess`'s real sequencing
   *  (`insertDryRunInternal` before `insertAssertions`, so the FK parent exists). `startedAt`
   *  is always `Instant.now()` at CALL time, so calling this after `seedRunWithAssertions`
   *  gives it a strictly later `startedAt`. */
  protected def seedDryRunWithAssertions(pipelineId: PipelineId, stepId: PipelineStepId, passing: Boolean): Unit = {
    val runId = PipelineRunId(UUID.randomUUID().toString)
    await(pipelineRunRepo.insertDryRunInternal(runId, pipelineId, Instant.now(), rowCount = 1, truncatedReadsJson = PipelineRunService.EmptyTruncationJson))
    await(pipelineRunRepo.insertAssertions(runId, Seq(
      AssertionResult(stepId.value, "notNull", Some("amount"), "error", passed = passing, observed = None, message = None)
    )))
  }
}
