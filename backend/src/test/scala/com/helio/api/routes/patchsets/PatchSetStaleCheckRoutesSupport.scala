package com.helio.api.routes.patchsets

import com.helio.testkit.HelioRouteTest
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.testkit.TempDirectorySupport
import com.helio.api.routes.patchsets.PatchSetRoutes
import com.helio.api.protocols.dashboards.UpdateDashboardRequest
import com.helio.api.protocols.panels.CreatePanelRequest
import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, CreatePipelineStepRequest}
import com.helio.api.protocols.sources.{StaticColumnPayload, StaticDataSourceRequest}
import com.helio.testsupport.JsonSchemaValidation
import spray.json._
import java.time.Instant
import com.helio.services.auth.AccessChecker
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.PanelService
import com.helio.services.patchsets.{PatchSetApplyService, PatchSetPreviewService}
import com.helio.services.pipelines.PipelineService
import com.helio.services.sources.DataSourceService
import com.helio.infrastructure.persistence.patchsets.PatchSetApplicationRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{OutputRepository, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.{ContentTypes, HttpEntity, StatusCodes}
import org.apache.pekko.http.scaladsl.server.Route
import com.helio.api.http.{AccessCheckerImpl, ResourceType => AclResourceType, ResourceTypeRegistry}
import com.helio.api.JsonProtocols
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import java.nio.file.Files
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1976: shared lifecycle, fixtures and helpers of [[PatchSetStaleCheckRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait PatchSetStaleCheckRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols with TempDirectorySupport =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContext                   = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres           = _
  protected var db: JdbcBackend.Database                     = _
  protected var dashboardRepo: DashboardRepository           = _
  protected var panelRepo: PanelRepository                   = _
  protected var dataSourceRepo: DataSourceRepository         = _
  protected var permissionRepo: ResourcePermissionRepository = _
  protected var pipelineRepo: PipelineRepository             = _
  protected var pipelineStepRepo: PipelineStepRepository     = _

  protected var pipelineService: PipelineService       = _
  protected var outputRepo: OutputRepository          = _
  protected var dataSourceService: DataSourceService   = _
  protected var dashboardService: DashboardService     = _
  protected var panelService: PanelService             = _
  protected var patchSetApplyService: PatchSetApplyService     = _
  protected var patchSetPreviewService: PatchSetPreviewService = _

  protected val userAId = UUID.randomUUID().toString
  protected val userBId = UUID.randomUUID().toString
  protected val userA   = AuthenticatedUser(UserId(userAId))
  protected val userB   = AuthenticatedUser(UserId(userBId))

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db  = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    val ctx = new DbContext(db, db)(routeEc)
    outputRepo = new OutputRepository(ctx)

    dashboardRepo    = new DashboardRepository(ctx)(routeEc)
    panelRepo         = new PanelRepository(ctx)(routeEc)
    dataSourceRepo    = new DataSourceRepository(ctx)(routeEc)
    permissionRepo     = new ResourcePermissionRepository(ctx)(routeEc)
    pipelineRepo       = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    pipelineStepRepo   = new PipelineStepRepository(ctx)(routeEc)

    val registry = new ResourceTypeRegistry(
      AclResourceType("dashboard",   id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("panel",       id => panelRepo.findByIdInternal(PanelId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("data-source", id => dataSourceRepo.findByIdInternal(DataSourceId(id)).map(_.map(_.ownerId.value))),
      AclResourceType("pipeline",    id => pipelineRepo.findByIdInternal(PipelineId(id)).map(_.map(_.ownerId.value)))
    )
    val accessChecker: AccessChecker = new AccessCheckerImpl(permissionRepo, registry)
    val fileSystem = new LocalFileSystem(newTempDir("patch-set-routes-spec"))

    dashboardService = new DashboardService(dashboardRepo, accessChecker, outputRepo = outputRepo)
    panelService      = new PanelService(panelRepo, accessChecker, dashboardRepo, outputRepo = outputRepo)
    dataSourceService = new DataSourceService(dataSourceRepo, fileSystem)
    pipelineService   = new PipelineService(pipelineRepo, pipelineStepRepo, dataSourceRepo, outputRepo = outputRepo)

    val applicationRepo = new PatchSetApplicationRepository(ctx)(routeEc)
    patchSetApplyService = new PatchSetApplyService(
      panelService, dashboardService, dataSourceService, pipelineService,
      panelRepo, dashboardRepo, dataSourceRepo, pipelineRepo, pipelineStepRepo,
      accessChecker, applicationRepo, outputRepo
    )
    patchSetPreviewService = new PatchSetPreviewService(
      panelRepo, dashboardRepo, dataSourceRepo, pipelineRepo, pipelineStepRepo,
      accessChecker, outputRepo, null, SourceFetchBudget.default()
    )

    seedUsers()
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def seedUsers(): Unit = {
    import PostgresProfile.api._
    await(db.run(DBIO.seq(
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userAId::uuid, ${s"a-$userAId@helio.test"}, now())""",
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($userBId::uuid, ${s"b-$userBId@helio.test"}, now())"""
    )))
  }

  protected def routesFor(user: AuthenticatedUser): Route =
    new PatchSetRoutes(patchSetApplyService, patchSetPreviewService, user)(typedSystem).routes

  protected val staleSchema = JsonSchemaValidation.compile("shared/patch-set-stale-response.schema.json")

  protected def json(body: String): HttpEntity.Strict = HttpEntity(ContentTypes.`application/json`, body)

  protected def seedPanel(title: String): Panel = {
    val dashboard = await(dashboardService.create(DashboardService.CreateDashboardInput(Some("Dash " + UUID.randomUUID())), userA))._1
    await(panelService.create(CreatePanelRequest(Some(dashboard.id.value), Some(title), Some("divider"), None), userA)) match {
      case Right((p, _)) => p
      case Left(e)       => fail(s"panel seed failed: $e")
    }
  }

  protected def seedOutput(name: String): Output = {
    val ds = await(pipelineDataSource())
    val pipeline = await(pipelineService.create(CreatePipelineRequest("Pipe " + UUID.randomUUID(), Vector(CreatePipelineRootRequest(Some(ds.id.value)))), userA)) match {
      case Right(p) => p
      case Left(e)  => fail(s"pipeline seed failed: $e")
    }
    await(outputRepo.insertInternal(PipelineId(pipeline.id), None, userA.id, name, OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(userA.id)))
  }

  protected def seedPipelineWithStep(): (PipelineId, PipelineStepId) = {
    val ds = await(pipelineDataSource())
    val pipeline = await(pipelineService.create(CreatePipelineRequest("Pipe " + UUID.randomUUID(), Vector(CreatePipelineRootRequest(Some(ds.id.value)))), userA)) match {
      case Right(p) => p
      case Left(e)  => fail(s"pipeline seed failed: $e")
    }
    val step = await(pipelineService.addStep(PipelineId(pipeline.id), CreatePipelineStepRequest("limit", JsObject("count" -> JsNumber(10))), userA)) match {
      case Right(s) => s
      case Left(e)  => fail(s"step seed failed: $e")
    }
    (PipelineId(pipeline.id), PipelineStepId(step.id))
  }

  protected def pipelineDataSource() = {
    dataSourceService.createStatic(
      StaticDataSourceRequest("Src " + UUID.randomUUID(), "static", Vector(StaticColumnPayload("value", "integer")), Vector(Vector(JsNumber(1)))),
      userA
    ).map {
      case Right(d) => d
      case Left(e)  => fail(s"source seed failed: $e")
    }
  }

  protected def fingerprintsOf(previewBody: String): Vector[Option[String]] =
    Post("/patch-sets/preview", json(previewBody)) ~> routesFor(userA) ~> check {
      status shouldBe StatusCodes.OK
      responseAs[String].parseJson.asJsObject.fields("edits").convertTo[Vector[JsObject]]
        .map(_.fields.get("fingerprint").map(_.convertTo[String]))
    }

  protected def withFingerprint(body: String, fingerprints: Vector[Option[String]]): String = {
    val edits = body.parseJson.asJsObject.fields("edits").convertTo[Vector[JsObject]]
    val stamped = edits.zip(fingerprints).map { case (edit, fp) =>
      val target = edit.fields("target").asJsObject
      JsObject(edit.fields + ("target" -> JsObject(target.fields ++ fp.map("fingerprint" -> JsString(_)))))
    }
    JsObject("edits" -> JsArray(stamped)).compactPrint
  }

  protected def panelRename(panel: Panel, title: String): String =
    s"""{"edits":[{"target":{"kind":"panel","id":"${panel.id.value}"},"op":"update","patch":{"title":"$title"}}]}"""

  protected def stepDelete(stepId: PipelineStepId): String =
    s"""{"edits":[{"target":{"kind":"pipelineStep","id":"${stepId.value}"},"op":"delete"}]}"""

  protected def applicationCount(): Int = {
    import PostgresProfile.api._
    await(db.run(sql"SELECT count(*) FROM patch_set_applications WHERE owner_id = ${userAId}::uuid".as[Int])).head
  }
}
