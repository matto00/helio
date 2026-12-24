package com.helio.api.routes.pipelines

import com.helio.api.http.{AccessCheckerImpl, ResourceTypeRegistry, ResourceType => AclResourceType}
import com.helio.domain.connectors.SchemaUnits
import com.helio.domain.model.{DashboardId, PipelineId, PipelineRootId, PipelineStepId}
import com.helio.infrastructure.persistence.auth.ResourcePermissionRepository
import com.helio.infrastructure.persistence.dashboards.DashboardRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.storage.LocalFileSystem
import com.helio.services.dashboards.DashboardService
import com.helio.services.pipelines.PipelineService
import com.helio.services.sources.DataSourceService
import com.helio.services.workspace.{WorkspaceContextService, WorkspaceSearchService}
import com.helio.testkit.TempDirectorySupport
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import slick.jdbc.PostgresProfile.api._
import spray.json._

import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** HEL-2239: seeding for the wide-source specs, over `PipelineApplyProposalSpecBase`'s real route tree. A wide source is created by its real route and its
 *  stored column list is then replaced, in SQL, by a list whose names carry a marker of that source alone. */
trait WideSchemaReadFixture extends PipelineApplyProposalSpecBase with TempDirectorySupport {

  protected final case class Wide(id: String, marker: String, name: String)

  private val markers = new AtomicInteger(0)

  protected def widen(sourceId: String, marker: String, columns: Int): Unit = {
    await(systemDb.withSystemContext(
      sqlu"""UPDATE data_sources SET inferred_schema = (SELECT jsonb_agg(jsonb_build_object('name', $marker || '_' || i, 'type', 'integer', 'nullable', false) ORDER BY i)
                                                        FROM generate_series(1, $columns) AS g(i)) WHERE id = $sourceId"""
    ))
    ()
  }

  private def created(path: String, body: String): JsObject =
    Post(path, json(body)).addHeader(sessionCookie).addHeader(csrfHeader) ~> routes ~> check {
      withClue(responseAs[String])(status.isSuccess() shouldBe true)
      responseAs[String].parseJson.asJsObject
    }

  protected def wideDataset(columns: Int = 40, columnType: String = "string", cell: String = "\"a\""): Wide = {
    val marker = s"wmk${markers.incrementAndGet()}x"
    val name   = s"ds-$marker"
    val id = created("/api/data-sources",
      s"""{"name":"$name","type":"dataset","columns":[{"name":"${marker}_col","type":"$columnType"}],"rows":[[$cell],[$cell]]}""")
      .fields("id").convertTo[String]
    widen(id, marker, columns)
    Wide(id, marker, name)
  }

  protected def wideRest(columns: Int = 40): Wide = {
    val marker = s"wmk${markers.incrementAndGet()}x"
    val name   = s"rest-$marker"
    val connector = created("/api/connectors", s"""{"name":"c-$marker","kind":"rest_api","baseUrl":"https://rest.test","credential":"unused"}""")
      .fields("id").convertTo[String]
    val id = created("/api/sources", s"""{"name":"$name","type":"rest_api","config":{"connectorId":"$connector","endpoint":"/ok"}}""")
      .fields("source").asJsObject.fields("id").convertTo[String]
    widen(id, marker, columns)
    Wide(id, marker, name)
  }

  protected def tag(wide: Wide, tag: String): Unit = {
    await(systemDb.withSystemContext(sqlu"UPDATE data_sources SET tag = $tag WHERE id = ${wide.id}"))
    ()
  }

  /** A pipeline row with one root, inserted directly; returns (pipelineId, rootId). */
  protected def seedPipelineRow(owner: String, name: String, sourceId: String): (String, String) = {
    val id     = UUID.randomUUID().toString
    val rootId = UUID.randomUUID().toString
    await(systemDb.withSystemContext(DBIO.seq(
      sqlu"INSERT INTO pipelines (id, name, owner_id, created_at, updated_at) VALUES ($id, $name, $owner::uuid, now(), now())",
      sqlu"INSERT INTO pipeline_roots (id, pipeline_id, data_source_id, position) VALUES ($rootId, $id, $sourceId, 0)"
    )))
    (id, rootId)
  }

  /** A pipeline over one root with a chain of `(op, config)` steps, inserted directly; returns (pipelineId, stepIds in order). */
  protected def seedChain(owner: String, name: String, sourceId: String, steps: Vector[(String, Any)]): (String, Vector[String]) = {
    val (pipeline, root) = seedPipelineRow(owner, name, sourceId)
    val repo             = new PipelineStepRepository(systemDb)(system.dispatcher)
    val ids = steps.foldLeft(Vector.empty[PipelineStepId]) { case (acc, (kind, config)) =>
      val step = await(repo.insertInternal(PipelineId(pipeline), kind, config, enabled = true,
        parentStepId = acc.lastOption, explicitRootId = if (acc.isEmpty) Some(PipelineRootId(root)) else None, actingUserId = owner))
      acc :+ step.id
    }
    (pipeline, ids.map(_.value))
  }

  /** `pipelines.last_source_schema` set to `json`. */
  protected def setBaseline(pipelineId: String, json: String): Unit = {
    await(systemDb.withSystemContext(sqlu"UPDATE pipelines SET last_source_schema = $json::jsonb WHERE id = $pipelineId"))
    ()
  }

  protected final case class WorkspaceServices(search: WorkspaceSearchService, context: WorkspaceContextService)

  /** The services the assistant tools call, which have no route of their own. */
  protected def workspaceServices(units: SchemaUnits = SchemaUnits.production): WorkspaceServices = {
    import scala.concurrent.ExecutionContext.Implicits.global
    implicit val typed: ActorSystem[Nothing] = system.toTyped
    val dataSourceRepo  = new DataSourceRepository(systemDb)
    val pipelineRepo     = new PipelineRepository(systemDb, dataSourceRepo)
    val dashboardRepo    = new DashboardRepository(systemDb)
    val outputRepo       = new OutputRepository(systemDb)
    val dataSources      = new DataSourceService(dataSourceRepo, new LocalFileSystem(newTempDir("helio-wide-read")))
    val pipelines        = new PipelineService(pipelineRepo, new PipelineStepRepository(systemDb), dataSourceRepo, outputRepo = outputRepo)
    val registry         = new ResourceTypeRegistry(AclResourceType("dashboard", id => dashboardRepo.findByIdInternal(DashboardId(id)).map(_.map(_.ownerId.value))))
    val dashboards       = new DashboardService(dashboardRepo, new AccessCheckerImpl(new ResourcePermissionRepository(systemDb), registry), outputRepo = outputRepo)
    val context          = new WorkspaceContextService(dashboards, dataSources, outputRepo, pipelines, nodeSnapshotRepoOpt = Some(new NodeSnapshotRepository(systemDb)),
      schemaUnits = units)
    WorkspaceServices(new WorkspaceSearchService(dashboards, dataSources, outputRepo, pipelines, context), context)
  }
}
