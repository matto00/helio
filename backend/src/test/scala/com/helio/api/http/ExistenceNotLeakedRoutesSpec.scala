package com.helio.api.http

import com.helio.api.{ApiRoutes, JsonProtocols}
import com.helio.domain.connectors.RestApiConnectorDriver
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.{ResourcePermissionRepository, UserPreferenceRepository, UserRepository, UserSessionRepository}
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository, PipelineRunRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.spark.{PipelineRunCache, RunStatus, SparkJobSubmitter}
import com.helio.testkit.HelioRouteTest
import com.helio.testkit.TempDirectorySupport
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, HttpMethods, HttpRequest, StatusCodes}
import org.apache.pekko.http.scaladsl.model.headers.{Cookie, RawHeader}
import org.apache.pekko.http.scaladsl.server.Directives.mapRequest
import org.apache.pekko.http.scaladsl.server.Route
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}
import scala.jdk.CollectionConverters._

/** HEL-1002: an authenticated caller must not be able to tell a real-but-foreign resource from a
 *  nonexistent one on ANY route that gates on ownership/grants. For every row of [[rows]] the
 *  same request is sent twice as a stranger -- once at an id that exists under another tenant
 *  (no grant), once at a random nonexistent id -- and the (status, content-type, serialized body)
 *  must be identical. The only normalisation is replacing the probed id with `<ID>`, because a
 *  few existing messages legitimately echo the id the CALLER supplied (`Panel '<id>' not found`).
 *
 *  Anti-vacuity: the foreign arm must be exactly `404`, and where the row is flagged
 *  `ownerControl` the OWNER's request against the real resource must NOT be 404/403 (so the row
 *  genuinely reaches the guarded code rather than failing earlier on a bad path/body).
 *
 *  Completeness guards (also failable): every source file calling one of the four shared access
 *  helpers must be named by at least one row's `sites`, and the per-file count of
 *  `ServiceError.Forbidden(` producers is pinned, so a new producer cannot ship unclassified (see
 *  openspec/changes/archive/2026-10-02-collapse-owner-only-existence-leak/forbidden-classification.md). */
class ExistenceNotLeakedRoutesSpec
    extends AnyWordSpec
    with Matchers
    with HelioRouteTest
    with JsonProtocols
    with BeforeAndAfterAll
    with TempDirectorySupport {

  import ExistenceNotLeakedRows._

  private implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  private def routeEc: ExecutionContext                   = typedSystem.executionContext

  private var embeddedPostgres: EmbeddedPostgres           = _
  private var db: JdbcBackend.Database                     = _
  private var ctx: DbContext                               = _
  private var dashboardRepo: DashboardRepository           = _
  private var panelRepo: PanelRepository                   = _
  private var dataSourceRepo: DataSourceRepository         = _
  private var permissionRepo: ResourcePermissionRepository = _
  private var userRepo: UserRepository                     = _
  private var userPrefRepo: UserPreferenceRepository       = _

  private val ownerId    = UUID.randomUUID().toString
  private val strangerId = UUID.randomUUID().toString
  private val viewerId   = UUID.randomUUID().toString
  private val owner      = AuthenticatedUser(UserId(ownerId))
  private val stranger   = AuthenticatedUser(UserId(strangerId))
  private val viewer     = AuthenticatedUser(UserId(viewerId))

  private val stubSessionRepo: UserSessionRepository = new UserSessionRepository {
    override def findValidSession(token: String): Future[Option[AuthenticatedUser]] =
      Future.successful(token match {
        case "tok-owner"    => Some(owner)
        case "tok-stranger" => Some(stranger)
        case "tok-viewer"   => Some(viewer)
        case _              => None
      })
  }

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db             = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx            = new DbContext(db, db)(routeEc)
    dashboardRepo  = new DashboardRepository(ctx)(routeEc)
    panelRepo      = new PanelRepository(ctx)(routeEc)
    dataSourceRepo = new DataSourceRepository(ctx)(routeEc)
    permissionRepo = new ResourcePermissionRepository(ctx)(routeEc)
    userRepo       = new UserRepository(db)(routeEc)
    userPrefRepo   = new UserPreferenceRepository(db)(routeEc)
    import PostgresProfile.api._
    Seq(ownerId, strangerId, viewerId).foreach { id =>
      await(db.run(sqlu"""INSERT INTO users (id, email, created_at) VALUES ($id::uuid, ${s"$id@helio.test"}, now())"""))
    }
  }

  override def afterAll(): Unit = { db.close(); embeddedPostgres.close(); super.afterAll() }

  private def await[T](f: Future[T]): T = Await.result(f, 20.seconds)

  // ---- seeding (fresh resources per row so a destructive row cannot affect another) ----

  private case class Seeded(dashboardId: String, panelId: String, pipelineId: String, stepId: String, outputId: String, outputPanelId: String)

  private def seedOwned(): Seeded = {
    import PostgresProfile.api._
    val dash = UUID.randomUUID().toString
    val pnl  = UUID.randomUUID().toString
    val pip  = UUID.randomUUID().toString
    val ds   = UUID.randomUUID().toString
    val stp  = UUID.randomUUID().toString
    val cfg  = """{"columns":[],"rows":[]}"""
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($dash, 'Leak Test', $ownerId, now(), now(),
                       '{"background":"transparent","gridBackground":"transparent"}',
                       '{"lg":[],"md":[],"sm":[],"xs":[]}', ${ownerId}::uuid)""",
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id)
               VALUES ($pnl, $dash, 'Leak Panel', $ownerId, now(), now(),
                       '{"background":"transparent","color":"inherit","transparency":0.0}',
                       'text', ${ownerId}::uuid)""",
      sqlu"""INSERT INTO data_sources (id, name, source_type, config, owner_id, created_at, updated_at)
               VALUES ($ds, 'ds', 'dataset', $cfg, ${ownerId}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipelines (id, name, owner_id, created_at, updated_at)
               VALUES ($pip, 'pipe', ${ownerId}::uuid, now(), now())""",
      sqlu"""INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($pip, $pip, $ds, 0)""",
      sqlu"""INSERT INTO pipeline_steps (id, pipeline_id, position, op, config, created_at, updated_at, root_id)
               VALUES ($stp, $pip, 0, 'upsertsource',
                       ${s"""{"target":{"kind":"existingSource","dataSourceId":"$ds"},"mode":"append"}"""}::text,
                       now(), now(), $pip)"""
    )))
    // HEL-1239: an owner-scoped Output on the seeded pipeline (source-attached, so no step needed).
    val out = await(new OutputRepository(ctx).insertInternal(
      PipelineId(pip), None, UserId(ownerId), "Leak Output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(UserId(ownerId))
    ))
    // HEL-2052: an Output panel bound to the live Output (after the Output exists), so the panel ask route's dashboard
    // access check is the only thing between a stranger and a resolved panel.
    val opnl = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, owner_id, output_id)
               VALUES ($opnl, $dash, 'Leak Output Panel', $ownerId, now(), now(),
                       '{"background":"transparent","color":"inherit","transparency":0.0}',
                       'output', ${ownerId}::uuid, ${out.id.value})"""
    ))
    Seeded(dash, pnl, pip, stp, out.id.value, opnl)
  }

  private def grantViewer(dashId: String): Unit = {
    import PostgresProfile.api._
    await(db.run(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('dashboard', $dashId, ${viewerId}::uuid, 'viewer', now())"""
    ))
  }

  // ---- routes ----

  private def buildApi(cache: PipelineRunCache = new PipelineRunCache()): ApiRoutes = {
    val pipelineRepo = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    new ApiRoutes(
      dashboardRepo, panelRepo, dataSourceRepo, permissionRepo,
      new LocalFileSystem(newTempDir("helio-existence-leak-spec")),
      new RestApiConnectorDriver(Some(_ => Future.successful(Left("no HTTP in tests")))),
      userRepo, stubSessionRepo, userPrefRepo,
      pipelineRepo, new PipelineStepRepository(ctx)(routeEc),
      cache,
      new SparkJobSubmitter("local", dataSourceRepo, pipelineRepo)(routeEc),
      pipelineRunRepo = new PipelineRunRepository(ctx)(routeEc),
      dbContext       = ctx,
      // HEL-2052: hermetic -- an admitted ask is always the 503 after the access gate, whatever the ambient env holds.
      claudeConfigProvider = () => Left("no model client in tests")
    )
  }

  private def asUser(api: ApiRoutes, token: String): Route =
    mapRequest { req =>
      val withCookie = req.withHeaders(req.headers :+ Cookie(SessionCookies.Name -> token))
      withCookie.withHeaders(withCookie.headers :+ RawHeader(AuthDirectives.CsrfHeaderName, AuthDirectives.CsrfHeaderValue))
    } { api.routes }

  private def request(row: Row, id: String, seeded: Seeded): HttpRequest = {
    def sub(s: String) = s.replace("{id}", id).replace("{dash}", seeded.dashboardId).replace("{opanel}", seeded.outputPanelId)
    val base = HttpRequest(method = row.method, uri = sub(row.path))
    row.body match {
      case None    => base
      case Some(b) => base.withEntity(HttpEntity(ContentTypes.`application/json`, sub(b)))
    }
  }

  private case class Outcome(status: Int, contentType: String, body: String)

  private def run(route: Route, req: HttpRequest, id: String): Outcome = {
    var out: Outcome = null
    req ~> route ~> check {
      val raw = responseAs[String]
      out = Outcome(status.intValue, contentType.toString, raw.replace(id, "<ID>"))
    }
    out
  }

  private def targetIdOf(row: Row, seeded: Seeded): String = row.target match {
    case Dashboard => seeded.dashboardId
    case Panel     => seeded.panelId
    case Pipeline  => seeded.pipelineId
    case Step      => seeded.stepId
    case OutputT   => seeded.outputId
    case OutputPanelT => seeded.outputPanelId
  }

  "a stranger probing an owner-only route" should {
    rows.foreach { row =>
      s"get an identical 404 for a foreign and a nonexistent id: ${row.name}" in {
        val seeded      = seedOwned()
        val realId      = targetIdOf(row, seeded)
        val missingId   = UUID.randomUUID().toString
        val cache       = new PipelineRunCache()
        if (row.seedRun) seedRun(cache, seeded.pipelineId)
        val api         = buildApi(cache)
        val asStranger  = asUser(api, "tok-stranger")

        val foreign     = run(asStranger, request(row, realId, seeded), realId)
        // The "nonexistent" request uses a random id for the probed segment only; a dashboard-scoped
        // body field ({dash}) stays the real dashboard when the probed target is a panel.
        val nonexistent = run(asStranger, request(row, missingId, seeded), missingId)

        withClue(s"foreign=$foreign nonexistent=$nonexistent: ") {
          foreign.status shouldBe StatusCodes.NotFound.intValue
          nonexistent.status shouldBe StatusCodes.NotFound.intValue
          foreign shouldBe nonexistent
        }

        if (row.ownerControl) {
          val control = run(asUser(api, "tok-owner"), request(row, realId, seeded), realId)
          withClue(s"owner control reached the guarded code (got $control): ") {
            control.status should not be StatusCodes.NotFound.intValue
            control.status should not be StatusCodes.Forbidden.intValue
          }
        }
      }
    }
  }

  // HEL-1249: GET /pipelines/:id/runs/:runId reaches the cache arms (absent run, wrong pipeline)
  // that the foreign-vs-nonexistent PIPELINE row above never gets to.
  private def seedRun(cache: PipelineRunCache, pipelineId: String): Unit = {
    cache.put(SeededRunId, pipelineId, RunStatus.Queued)
    cache.update(SeededRunId, RunStatus.Succeeded, rows = Some(Seq(Map[String, Any]("secret" -> "owner-row"))))
  }

  private def runStatusRequest(pipelineId: String, runId: String): HttpRequest =
    HttpRequest(HttpMethods.GET, s"/api/pipelines/$pipelineId/runs/$runId")

  "GET /api/pipelines/:id/runs/:runId" should {
    "return a byte-identical 404 for foreign pipeline, absent pipeline, absent run, and a run of another pipeline" in {
      val a     = seedOwned()
      val b     = seedOwned()
      val cache = new PipelineRunCache()
      seedRun(cache, a.pipelineId)
      val api = buildApi(cache)
      val asStranger = asUser(api, "tok-stranger")
      val asOwner    = asUser(api, "tok-owner")
      val missing    = UUID.randomUUID().toString
      val missingRun = UUID.randomUUID().toString

      // run() normalises the probed segment; the run id is normalised too via a second pass.
      def norm(o: Outcome) = o.copy(body = o.body.replace(SeededRunId, "<RUN>").replace(missingRun, "<RUN>"))
      val foreignPipeline = norm(run(asStranger, runStatusRequest(a.pipelineId, SeededRunId), a.pipelineId))
      val absentPipeline  = norm(run(asStranger, runStatusRequest(missing, SeededRunId), missing))
      val absentRun       = norm(run(asOwner, runStatusRequest(a.pipelineId, missingRun), a.pipelineId))
      val wrongPipeline   = norm(run(asOwner, runStatusRequest(b.pipelineId, SeededRunId), b.pipelineId))

      withClue(s"foreign=$foreignPipeline absentPipeline=$absentPipeline absentRun=$absentRun wrongPipeline=$wrongPipeline: ") {
        foreignPipeline.status shouldBe StatusCodes.NotFound.intValue
        absentPipeline  shouldBe foreignPipeline
        absentRun       shouldBe foreignPipeline
        wrongPipeline   shouldBe foreignPipeline
      }
    }

    "still serve the run to the owner and to a pipeline grantee" in {
      val a     = seedOwned()
      val cache = new PipelineRunCache()
      seedRun(cache, a.pipelineId)
      val api = buildApi(cache)
      import PostgresProfile.api._
      await(db.run(
        sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
                 VALUES ('pipeline', ${a.pipelineId}, ${viewerId}::uuid, 'viewer', now())"""
      ))
      run(asUser(api, "tok-owner"), runStatusRequest(a.pipelineId, SeededRunId), a.pipelineId).status shouldBe 200
      run(asUser(api, "tok-viewer"), runStatusRequest(a.pipelineId, SeededRunId), a.pipelineId).status shouldBe 200
    }
  }

  "a grantee who can already see the resource" should {
    "still get 403 (not 404) for an operation their grant does not allow" in {
      val seeded = seedOwned()
      grantViewer(seeded.dashboardId)
      val api = buildApi()
      val asViewer = asUser(api, "tok-viewer")
      def statusOf(req: HttpRequest) = run(asViewer, req, seeded.dashboardId).status

      statusOf(HttpRequest(HttpMethods.GET, s"/api/dashboards/${seeded.dashboardId}/permissions")) shouldBe 403
      statusOf(HttpRequest(HttpMethods.GET, s"/api/dashboards/${seeded.dashboardId}/share-tokens")) shouldBe 403
      statusOf(HttpRequest(HttpMethods.POST, s"/api/dashboards/${seeded.dashboardId}/duplicate")) shouldBe 403
      statusOf(
        HttpRequest(HttpMethods.POST, "/api/panels")
          .withEntity(HttpEntity(ContentTypes.`application/json`, s"""{"dashboardId":"${seeded.dashboardId}","title":"x","type":"text"}"""))
      ) shouldBe 403
    }
  }

  "the completeness guards" should {
    "name every source file that calls a shared access helper in at least one table row" in {
      val covered = rows.flatMap(_.sites).toSet
      val missing = filesCallingAccessHelpers() -- covered
      withClue(s"files calling requireOwnerOnly/requireAccess/authorizeResource[WithSharing] but not covered by any row: ") {
        missing shouldBe empty
      }
    }

    "cover every (kind, op) the patch-set resolvers dispatch, or exempt it with a recorded reason" in {
      val dispatched = patchSetDispatchPairs()
      val covered    = rows.flatMap(_.patchKinds).toSet
      val unaccounted = dispatched -- covered -- patchKindExemptions.keySet
      withClue("add a row (patchKinds) or an exemption with a reason for: ") { unaccounted shouldBe empty }
      withClue("stale exemption/coverage entries no longer dispatched: ") {
        ((covered ++ patchKindExemptions.keySet) -- dispatched) shouldBe empty
      }
    }

    "pin the per-file count of ServiceError.Forbidden producers so none ships unclassified" in {
      val actual = forbiddenProducerCounts()
      withClue("update expectedForbiddenProducers AND forbidden-classification.md together: ") {
        actual shouldBe expectedForbiddenProducers
      }
    }
  }
}
