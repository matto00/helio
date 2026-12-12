package com.helio.services.assistant

import com.helio.services.assistant.AssistantToolExecutor
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.dashboards.DashboardService
import com.helio.services.panels.PanelCapabilityService
import com.helio.services.patchsets.PatchSetPreviewService
import com.helio.services.pipelines.PipelineProposalService
import com.helio.services.proposals.{CombinedProposalService, DashboardProposalService}
import com.helio.services.sources.SourceService
import com.helio.services.workspace.{WorkspaceContextService, WorkspaceSearchService}
import com.helio.api.protocols.proposals.CombinedProposalProtocol
import com.helio.api.protocols.sources.{RestApiConfigPayload, SqlSourceConfigPayload, StaticColumnPayload, StaticDataPayload}
import com.helio.api.protocols.pipelines.{PipelineProposal, PipelineProposalSource, ProposalRestApiConfig}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model._
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import org.mockito.ArgumentMatchers.{any, eq => meq}
import org.mockito.Mockito.{mock, verify, when}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import spray.json._
import java.time.Instant
import java.util.UUID
import scala.concurrent.duration.DurationInt
import scala.concurrent.{Await, ExecutionContext, Future}

/** Shared fixtures and setup of [[AssistantToolExecutorSpec]] (HEL-1975: moved out of the spec's class body,
 *  verbatim apart from `private` -> `protected`). */
trait AssistantToolExecutorSupport { this: AnyWordSpec with Matchers =>

  protected implicit val ec: ExecutionContext = ExecutionContext.global

  protected def await[T](f: Future[T]): T = Await.result(f, 5.seconds)

  protected val now      = Instant.parse("2026-01-01T00:00:00Z")
  protected val ownerId  = UserId(UUID.randomUUID().toString)
  protected val user     = AuthenticatedUser(ownerId)
  protected val outputId = OutputId(UUID.randomUUID().toString)

  // HEL-904 task 3.8/3.9/4.1: a real Output, for tests exercising an "output"-kind proposal
  // panel's binding validation (against OutputRepository -- DataTypeRepository no longer exists).
  protected def pipelineOutput(id: OutputId): Output =
    Output(
      id, "Orders", ownerId, NodeRef(PipelineId(UUID.randomUUID().toString), None), OutputKind.Table, now, now,
      schema = Vector(SchemaField("amount", "float"))
    )

  /** Builds a real `AssistantToolExecutor`. `combinedProposalService`/
   *  `patchSetPreviewService` default to `null` — only the decode-before-dispatch tests below (which
   *  never reach either) rely on that; a test that DOES exercise one passes a real instance.
   *  `sourceService` defaults to a Mockito mock (HEL-756) — every `execute("test_connection", ...)`
   *  test below stubs its `testRest`/`testSql` directly; the mock default only needs to exist for
   *  every OTHER test's constructor call, never invoked by them.
   *  HEL-904 task 4.1: `dtRepo`/`rowRepo` params removed outright -- `DataTypeRepository`/
   *  `DataTypeRowRepository` no longer exist, and neither was ever used for anything beyond
   *  feeding the now also-removed `DashboardProposalService` constructor arg. */
  protected def newExecutor(
      combinedProposalService: CombinedProposalService = null,
      patchSetPreviewService: PatchSetPreviewService = null,
      sourceService: SourceService = mock(classOf[SourceService]),
      pipelineProposalServiceOverride: PipelineProposalService = null,
      outputRepo: OutputRepository = null,
      // HEL-1862: the typed hosts of the turn and the saved hosts the gate may admit; a lookup override drives failure cases.
      typedHosts: Set[HostKey] = ExampleHosts,
      savedHosts: SavedHosts = SavedHosts.Empty,
      savedLookup: Option[AuthenticatedUser => Future[SavedHosts]] = None,
      // HEL-2084: a real DashboardService (over mocked repositories) so a proposal's `appearance` reaches the shared check.
      dashboardService: DashboardService = null
  ): AssistantToolExecutor = {
    val hostLookup: SavedHostLookup = savedLookup match {
      case Some(f) => new SavedHostLookup { def load(u: AuthenticatedUser): Future[SavedHosts] = f(u) }
      case None    => SavedHostLookup.fixed(savedHosts)
    }
    // HEL-904 task 3.12/3.2: WorkspaceContextService/WorkspaceSearchService take the SAME
    // `outputRepo` param this helper already threads through to `dashboardProposalService` --
    // `dataTypeService` is no longer a collaborator of either.
    // HEL-1337: both services require a non-null `outputRepo`; a test that never reaches the repo
    // gets a typed double instead of null.
    val workspaceOutputRepo      = if (outputRepo != null) outputRepo else mock(classOf[OutputRepository])
    val workspaceContextService  = new WorkspaceContextService(null, null, workspaceOutputRepo, null)
    val workspaceSearchService   = new WorkspaceSearchService(null, null, workspaceOutputRepo, null, workspaceContextService)
    // HEL-904 task 3.11: rewired onto OutputRepository/NodeSnapshotRepository -- reuses the SAME
    // `outputRepo` this helper already threads to workspaceContextService/workspaceSearchService/
    // dashboardProposalService above. `null` NodeSnapshotRepository degrades to `rowCount = 0`; no
    // test in this file asserts on panel-capability row counts.
    val panelCapabilityService   = new PanelCapabilityService(outputRepo, null)
    // HEL-1295: DashboardProposalService requires a non-null repository.
    val dashboardProposalService = new DashboardProposalService(dashboardService, null, workspaceOutputRepo)
    // HEL-756 tasks.md 2.4/2.5/2.7 — the default is a REAL instance whose own collaborators are all
    // null, safe because `PipelineProposalService.validate`'s `validateSourceReference` never
    // touches `dataSourceRepo` for an inline (sourceId = None) source. A test that needs `validate`
    // to fully succeed for a `sourceId` source (which DOES touch `dataSourceRepo`) passes its own
    // working instance via `pipelineProposalServiceOverride`.
    val pipelineProposalService =
      if (pipelineProposalServiceOverride != null) pipelineProposalServiceOverride
      else new PipelineProposalService(sourceService, null, null, null, null, null, SourceFetchBudget.default())
    new AssistantToolExecutor(
      workspaceSearchService,
      panelCapabilityService,
      dashboardProposalService,
      pipelineProposalService,
      combinedProposalService,
      patchSetPreviewService,
      sourceService,
      user,
      typedHosts,
      hostLookup
    )
  }


  /** HEL-1862: the hosts `restConfig()` and `sqlConfig()` target, approved as if the user had typed them, so the specs that
   *  exercise `test_connection` dispatch (not the gate) reach the service. The gate's own specs name hosts outside this set. */
  protected val ExampleHosts: Set[HostKey] = Set(HostKey("api.example.com", 443), HostKey("db.example.com", 5432))

  protected def restConfig(url: String = "https://api.example.com/data"): RestApiConfigPayload =
    RestApiConfigPayload(url = Some(url), method = Some("GET"), auth = None, headers = None)

  protected def sqlConfig(database: String = "app"): SqlSourceConfigPayload =
    SqlSourceConfigPayload(dialect = "postgresql", host = "db.example.com", port = 5432, database = database, user = "readonly", password = "", query = "SELECT 1")

  // `restConfig()` above builds the `RestApiConfigPayload` fed to `test_connection` (its own
  // schema is unchanged); `PipelineProposalSource.restConfig` is now `ProposalRestApiConfig`
  // (task 1.1) — this converts the SAME shared fields so `requireVerifiedInlineSource`'s
  // `ProposalRestApiConfig.toRestApiConfigPayload` round-trips back to an equal `RestApiConfigPayload`.
  protected def inlineRestSource(config: RestApiConfigPayload): PipelineProposalSource =
    PipelineProposalSource(
      sourceId   = None,
      `type`     = Some("rest_api"),
      name       = Some("Inline REST"),
      csvConfig  = None,
      restConfig = Some(ProposalRestApiConfig(
        connectorId     = config.connectorId,
        url             = config.url,
        endpoint        = config.endpoint,
        method          = config.method,
        queryParams     = config.queryParams,
        headers         = config.headers,
        body            = config.body,
        bodyContentType = config.bodyContentType,
        rootSelector    = config.rootSelector,
        parameters      = config.parameters
      )),
      sqlConfig    = None,
      staticConfig = None
    )

  protected def inlineSqlSource(config: SqlSourceConfigPayload): PipelineProposalSource =
    PipelineProposalSource(sourceId = None, `type` = Some("sql"), name = Some("Inline SQL"), csvConfig = None, restConfig = None, sqlConfig = Some(config), staticConfig = None)

  protected def sourceIdSource(id: String = "src_existing"): PipelineProposalSource =
    PipelineProposalSource(sourceId = Some(id), `type` = None, name = None, csvConfig = None, restConfig = None, sqlConfig = None, staticConfig = None)

  protected def inlineDatasetSource(): PipelineProposalSource =
    PipelineProposalSource(
      sourceId = None, `type` = Some(DataSourceKind.Static), name = Some("Inline Static"), csvConfig = None, restConfig = None, sqlConfig = None,
      staticConfig = Some(StaticDataPayload(Vector(StaticColumnPayload("value", "string")), Vector(Vector(JsString("x")))))
    )

  protected def pipelineProposalWith(source: PipelineProposalSource, pipelineName: String = "New Pipeline"): PipelineProposal =
    PipelineProposal(pipelineName, Vector(source), steps = Vector.empty, outputs = Vector.empty)

  protected def asJsObjectVector(value: JsValue): Vector[JsObject] = value match {
    case JsArray(elements) => elements.map(_.asJsObject)
    case other              => fail(s"expected a JSON array, got $other")
  }

  protected val pagedJson = """{"style":"page","pageSize":2}"""

  protected def restConfigJson(pagination: Option[String]): JsObject = {
    val pg = pagination.fold("")(p => s""","pagination":$p""")
    s"""{"url":"https://api.example.com/data","method":"GET"$pg}""".parseJson.asJsObject
  }

  protected def pipelineJson(pagination: Option[String]): JsObject = {
    val pg = pagination.fold("")(p => s""","pagination":$p""")
    s"""{"pipelineName":"P","roots":[{"type":"rest_api","name":"Inline REST","config":{"url":"https://api.example.com/data","method":"GET"$pg}}],"steps":[],"outputs":[]}""".parseJson.asJsObject
  }

  protected def emittedPagination(pipelineJsonText: String): Option[JsValue] =
    pipelineJsonText.parseJson.asJsObject.fields("roots").asInstanceOf[JsArray].elements.head.asJsObject.fields("config").asJsObject.fields.get("pagination")

  // HEL-756: `CombinedProposalProtocol` already extends `PipelineProposalProtocol` (transitively
  // `DataSourceProtocol`) `with DashboardProposalProtocol` — one mixin now covers every wire format
  // the tests below need: `restApiConfigPayloadFormat`/`sqlSourceConfigPayloadFormat`/
  // `pipelineProposalFormat`/`combinedProposalFormat`/`dashboardProposalFormat`.
  protected object executorJson extends CombinedProposalProtocol
}
