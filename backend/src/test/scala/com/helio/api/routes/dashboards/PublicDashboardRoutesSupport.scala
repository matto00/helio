package com.helio.api.routes.dashboards

import com.helio.api.JsonProtocols
import com.helio.api.http.{AclDirective, ResourceType => AclResourceType, ResourceTypeRegistry}
import com.helio.api.protocols.panels.PanelResponse
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.testkit.HelioRouteTest
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.server.Route
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres
import com.helio.testkit.VerifiedEmbeddedPostgres
import org.flywaydb.core.Flyway
import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import slick.jdbc.{JdbcBackend, PostgresProfile}
import spray.json._
import java.net.URLEncoder
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** HEL-1976: shared lifecycle, fixtures and helpers of [[PublicDashboardRoutesSpec]], moved verbatim out of the spec's class body
 *  (`private` -> `protected`; nothing else changed). */
trait PublicDashboardRoutesSupport extends HelioRouteTest with BeforeAndAfterAll { this: AnyWordSpec with Matchers with HelioRouteTest with JsonProtocols =>

  protected implicit val typedSystem: ActorSystem[Nothing] = system.toTyped
  protected def routeEc: ExecutionContext                   = typedSystem.executionContext

  protected var embeddedPostgres: EmbeddedPostgres   = _
  protected var db: JdbcBackend.Database             = _
  protected var ctx: DbContext                       = _
  protected var dashboardRepo: DashboardRepository   = _
  protected var panelRepo: PanelRepository           = _
  protected var dataSourceRepo: DataSourceRepository = _
  protected var pipelineRepo: PipelineRepository     = _
  protected var outputRepo: OutputRepository         = _
  protected var nodeSnapshotRepo: NodeSnapshotRepository = _
  protected var permissionRepo: ResourcePermissionRepository = _
  protected var aclDirective: AclDirective           = _

  protected val ownerId = UUID.randomUUID().toString
  protected val owner   = AuthenticatedUser(UserId(ownerId))

  override def beforeAll(): Unit = {
    embeddedPostgres = VerifiedEmbeddedPostgres.start(EmbeddedPostgres.builder().setConnectConfig("stringtype", "unspecified"))
    Flyway.configure()
      .dataSource(embeddedPostgres.getJdbcUrl("postgres", "postgres"), "postgres", "postgres")
      .locations("classpath:db/migration")
      .load().migrate()
    db = JdbcBackend.Database.forDataSource(embeddedPostgres.getPostgresDatabase, Some(10))
    ctx = new DbContext(db, db)(routeEc)

    dashboardRepo  = new DashboardRepository(ctx)(routeEc)
    panelRepo      = new PanelRepository(ctx)(routeEc)
    dataSourceRepo = new DataSourceRepository(ctx)(routeEc)
    pipelineRepo   = new PipelineRepository(ctx, dataSourceRepo)(routeEc)
    outputRepo     = new OutputRepository(ctx)(routeEc)
    nodeSnapshotRepo = new NodeSnapshotRepository(ctx)(routeEc)
    permissionRepo = new ResourcePermissionRepository(ctx)(routeEc)

    val registry = new ResourceTypeRegistry(
      AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value)))
    )
    aclDirective = new AclDirective(permissionRepo, registry)(routeEc)

    await(db.run({
      import PostgresProfile.api._
      sqlu"""INSERT INTO users (id, email, created_at) VALUES ($ownerId::uuid, ${s"owner-$ownerId@helio.test"}, now())"""
    }))
  }

  override def afterAll(): Unit = {
    db.close(); embeddedPostgres.close(); super.afterAll()
  }

  protected def await[T](f: Future[T]): T = Await.result(f, 10.seconds)

  protected def routes(): Route =
    new PublicDashboardRoutes(panelRepo, aclDirective, userOpt = None, outputRepo, Some(pipelineRepo), Some(nodeSnapshotRepo))(typedSystem).routes

  protected def seedDashboardWithPublicGrant(): String = {
    import PostgresProfile.api._
    val id = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO dashboards (id, name, created_by, created_at, last_updated, appearance, layout, owner_id)
               VALUES ($id, 'Public Dashboard', $ownerId, now(), now(),
                       '{"background":"transparent","gridBackground":"transparent"}',
                       '{"lg":[],"md":[],"sm":[],"xs":[]}', ${ownerId}::uuid)"""
    ))
    await(db.run(
      sqlu"""INSERT INTO resource_permissions (resource_type, resource_id, grantee_id, role, created_at)
               VALUES ('dashboard', $id, NULL, 'viewer', now())"""
    ))
    id
  }

  /** Real source -> pipeline chain with a real, non-null `last_run_at` stamped directly
   *  (mirrors what `PipelineRunExecutor.onRunSuccess` would set on a real successful run,
   *  without needing to run the whole engine for this route-level test). */
  protected def newPipelineWithLastRunAt(lastRunAt: Instant): PipelineId = {
    val now    = Instant.now()
    val source = DatasetSource(DataSourceId(UUID.randomUUID().toString), "src", owner.id, now, now)
    val createdSource = await(dataSourceRepo.insert(source, owner))
    val pipeline = await(pipelineRepo.create("pipe", Vector(createdSource.id), owner)).getOrElse(
      throw new IllegalStateException("newPipelineWithLastRunAt fixture: pipeline create failed")
    )
    val pipelineId = PipelineId(pipeline.id)
    import PostgresProfile.api._
    await(db.run(sqlu"UPDATE pipelines SET last_run_at = ${Timestamp.from(lastRunAt)} WHERE id = ${pipelineId.value}"))
    pipelineId
  }

  protected def seedOutputPanel(dashId: String, pipelineId: PipelineId): String = {
    val output = await(outputRepo.insertInternal(pipelineId, None, owner.id, "Public Output", OutputKind.Table, explicitRootId = None, actor = AuthenticatedUser(owner.id)))
    import PostgresProfile.api._
    val panelId = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, owner_id)
               VALUES ($panelId, $dashId, 'Output Panel', $ownerId, now(), now(),
                       '{"background":"transparent","color":"inherit","transparency":0.0}',
                       'output', ${output.id.value}, ${ownerId}::uuid)"""
    ))
    panelId
  }

  /** HEL-1189 design.md D5 — an Output panel seeded WITH a `controls` list, bound to `column` on
   *  an Output whose declared `schema` starts as `[{column: TimestampType}]` (eligible for the
   *  seeded date-range control). Returns the Output's id so a test can drift its schema via
   *  `outputRepo.updateSchemaInternal` afterward. */
  protected def seedOutputPanelWithDateRangeControl(dashId: String, pipelineId: PipelineId, column: String): (String, OutputId) = {
    val output = await(outputRepo.insertInternal(
      pipelineId, None, owner.id, "Controls Output", OutputKind.Table,
      schema = Vector(SchemaField(column, "timestamp")),
      explicitRootId = None, actor = AuthenticatedUser(owner.id)
    ))
    import PostgresProfile.api._
    val panelId = UUID.randomUUID().toString
    val controlsJson = s"""[{"id":"c1","kind":"date-range","column":"$column","label":"Date"}]"""
    await(db.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, output_controls, owner_id)
               VALUES ($panelId, $dashId, 'Controls Panel', $ownerId, now(), now(),
                       '{"background":"transparent","color":"inherit","transparency":0.0}',
                       'output', ${output.id.value}, $controlsJson::jsonb, ${ownerId}::uuid)"""
    ))
    (panelId, output.id)
  }

  protected def firstControlOrphaned(items: Vector[PanelResponse]): Boolean =
    items.head.config.asJsObject.fields("controls").convertTo[Vector[JsObject]].head.fields("orphaned").convertTo[Boolean]

  /** HEL-1190 design.md D5/D6 (owner ruling C11) — a panel with exactly ONE configured control
   *  (`dropdown` bound to `region`), on an Output whose schema ALSO declares `amount` (integer) —
   *  eq/in AND gte/lte eligible on its own, low-cardinality, but deliberately NOT named by any
   *  control on this panel. Every test below that asserts a non-control-column rejection uses
   *  `amount` specifically so the rejection is proven against a column that would otherwise be
   *  served by the authenticated Output-scoped route family — never a column that's rejected for some
   *  OTHER reason (ineligible type, absent from schema). */
  protected def seedOutputPanelWithDropdownControl(dashId: String, pipelineId: PipelineId): (String, OutputId) = {
    val output = await(outputRepo.insertInternal(
      pipelineId, None, owner.id, "Dropdown Output", OutputKind.Table,
      schema = Vector(SchemaField("region", "string"), SchemaField("amount", "integer")),
      explicitRootId = None, actor = AuthenticatedUser(owner.id)
    ))
    import PostgresProfile.api._
    val panelId = UUID.randomUUID().toString
    await(db.run(
      sqlu"""INSERT INTO panels (id, dashboard_id, title, created_by, created_at, last_updated, appearance, kind, output_id, output_controls, owner_id)
               VALUES ($panelId, $dashId, 'Dropdown Panel', $ownerId, now(), now(),
                       '{"background":"transparent","color":"inherit","transparency":0.0}',
                       'output', ${output.id.value},
                       '[{"id":"c1","kind":"dropdown","column":"region","label":"Region"}]'::jsonb, ${ownerId}::uuid)"""
    ))
    (panelId, output.id)
  }

  protected def encodeFilter(json: String): String = URLEncoder.encode(json, "UTF-8")
}
