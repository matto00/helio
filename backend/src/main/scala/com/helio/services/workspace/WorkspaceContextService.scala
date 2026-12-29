package com.helio.services.workspace

import com.helio.services.agents.{AgentMemoryService, AgentPreferencesService}
import com.helio.services.dashboards.DashboardService
import com.helio.services.pipelines.{PipelineGraphs, PipelineService}
import com.helio.domain.connectors.SchemaUnits
import com.helio.services.sources.DataSourceService
import com.helio.api.protocols.agents.{AgentMemoryEntryResponse, AgentPreferencesResponse}
import com.helio.api.protocols.sources.ConnectorSummary
import com.helio.api.protocols.workspace.{WorkspaceContextAgentSection, WorkspaceContextCounts, WorkspaceContextResponse}
import com.helio.domain.model.{AgentMemoryEntry, AuthenticatedUser, Connector, DataSourceId, Page, PipelineId, PipelineRootId, PipelineStep, PipelineStepId}
import com.helio.infrastructure.persistence.panels.PanelRepository
import com.helio.infrastructure.persistence.pipelines.{NodeSnapshotRepository, OutputRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.ConnectorRepository
import com.helio.services.oauth.ConnectorSignInStatus

import java.time.Instant
import scala.concurrent.{ExecutionContext, Future}

/** Server-side port of `helio-mcp/src/context.ts`'s `buildWorkspaceContext`
 *  (HEL-371). Composes the caller's EXISTING owner-scoped
 *  services — `DashboardService`, `DataSourceService`, `OutputRepository` (via `outputRepo`,
 *  which replaced the retired `DataTypeService` — see task 3.12's note below),
 *  `PipelineService` — and performs no direct database access of its own
 *  (design.md D1), mirroring `DashboardProposalService`'s composition
 *  discipline. Every read therefore inherits the owner-scoping already
 *  proven by those methods' own tests; a scoped PAT is denied before this
 *  service is ever reached (`AuthDirectives.confineScopedToken`, design.md
 *  D6). Exception: `panelRepoOpt`'s panel-count read (beta UI-audit F-004,
 *  documented in full below) — no owner-scoped `PanelService` read exists
 *  that returns a bare count without an ACL/dashboard-detail round trip, so
 *  this one read goes straight to `PanelRepository`, sharing-aware via the
 *  same `Some(user)` predicate the D1-abiding services above use internally.
 *
 *  HEL-521 (420-C) design.md Decision 2: `agentPreferencesServiceOpt`/`agentMemoryServiceOpt` are
 *  `Option`-guarded, trailing, default-`None` constructor params -- mirrors
 *  `WorkspaceRoutes`'s existing `workspaceTeardownServiceOpt` nullability precedent, and the
 *  default keeps every existing 4-arg construction site (tests, `ApiRoutes`) compiling unchanged.
 *  When either is `None`, `assemble` produces an empty `agentContext` rather than failing.
 *
 *  Beta UI-audit F-004: `panelRepoOpt` is a NEW `Option`-guarded, trailing, default-`None`
 *  constructor param -- same precedent as the two above, so every existing 4- and 6-arg
 *  construction site (tests) keeps compiling unchanged. When `Some`, `toDashboardEntry`'s
 *  `panelCount` is a real `COUNT(*)` over the panels table instead of the pre-existing
 *  `distinctPanelCount(d.layout)` heuristic, which undercounts (down to 0) any panel the
 *  client's default auto-layout placed without ever being manually dragged/resized -- the
 *  debounce-gated trigger that persists `layout` (`PanelGrid`'s 250ms layout-change debounce).
 *  See `panelCountFor`'s own doc. `ApiRoutes` always supplies `Some(panelRepo)`; only fixtures
 *  built without a `PanelRepository` fall back to the legacy heuristic. */
final class WorkspaceContextService(
    dashboardService: DashboardService,
    dataSourceService: DataSourceService,
    // HEL-904 task 3.12: replaces `dataTypeService: DataTypeService` in the SAME positional
    // slot -- every existing test call site passing a literal `null` here (the majority of this
    // file's fixtures, which never exercise `toDataTypeEntry`/`assemble`'s Output-fetch path)
    // keeps compiling unchanged; only call sites passing a real `dataTypeService` instance need
    // updating to pass a real `outputRepo` instead.
    private[workspace] val outputRepo: OutputRepository,
    private[workspace] val pipelineService: PipelineService,
    agentPreferencesServiceOpt: Option[AgentPreferencesService] = None,
    agentMemoryServiceOpt: Option[AgentMemoryService] = None,
    private[workspace] val panelRepoOpt: Option[PanelRepository] = None,
    // HEL-828 design.md Decision 5: same Option-guarded, trailing, default-None precedent as
    // panelRepoOpt above -- every existing construction site keeps compiling unchanged. When
    // `None`, `connectors` degrades to an empty Vector rather than failing `assemble`.
    connectorRepoOpt: Option[ConnectorRepository] = None,
    // HEL-904 task 3.12: NEW trailing, Option-guarded, default-None param -- same precedent as
    // panelRepoOpt/connectorRepoOpt above, so every existing construction site (which predates
    // node_snapshots) keeps compiling unchanged. When `None`, `toDataTypeEntry`'s sample-row/
    // column-stats fetch degrades to empty (mirrors `toDataTypeEntry`'s existing
    // `dt.sourceId.isDefined` skip-the-query behavior for a resource with nothing to sample).
    private[workspace] val nodeSnapshotRepoOpt: Option[NodeSnapshotRepository] = None,
    // HEL-914 (performance fix, CI diagnosis): same trailing, Option-guarded, default-None
    // precedent as the params above -- every existing construction site keeps compiling
    // unchanged. Lets `buildPipeline` fetch this pipeline's steps ONCE (ownership already
    // established via the owner-scoped `listSummaries` call that produced its `summary`, the SAME
    // justification `outputsF`'s own `outputRepo.listByPipelineInternal` call already documents)
    // and feed them into `PipelineService.laneTreeGiven`, instead of `laneTree` re-deriving them
    // via a second, redundant `pipelineStepRepo.listByPipelineInternal` round trip. `None` (a
    // fixture predating this fix) degrades `laneTree` to `[]`.
    private[workspace] val pipelineStepRepoOpt: Option[PipelineStepRepository] = None,
    // HEL-2239 D4: where the batched pipeline read gets its schema unit (production: the shared rows pool); a spec injects its own.
    private[workspace] val schemaUnits: SchemaUnits = SchemaUnits.production,
    // HEL-2275: the sign-in status of the listed Connectors that have one.
    connectorSignIns: (AuthenticatedUser, Seq[Connector]) => Future[Map[String, ConnectorSignInStatus]] =
      (_, _) => Future.successful(Map.empty[String, ConnectorSignInStatus])
)(implicit private[workspace] val ec: ExecutionContext)
    extends WorkspaceContextComputations with WorkspaceContextPipelineOps with WorkspaceContextEntryOps {

  require(outputRepo != null, "WorkspaceContextService requires an OutputRepository")

  /** Shared fetch's row bound (HEL-373 design.md D1): raised from
   *  `SampleRowLimit` (5) to 500 — matches `DataSourceService.staticMaxRows`,
   *  the codebase's existing "reasonably-sized snapshot" constant. Both
   *  `sampleRows` and `columnStats` are derived from this ONE fetch; no
   *  second query. */
  private[workspace] val StatsRowLimit: Int = 500

  /** `agentContext.memory`'s surfaced-entry cap (HEL-521 / 420-C design.md Decision 3) -- a fifth
   *  of `AgentMemoryService`'s own 100-entry-per-user hard cap, keeping the section compact per
   *  the ticket's AC4 while still surfacing a meaningful slice. Independently mirrored (same
   *  value, separately defined -- design.md Risks) by `helio-mcp/src/context.ts`'s own top-N
   *  memory constant. Self-approved tunable, no existing codebase precedent. */
  private val AgentMemoryTopN: Int = 20

  /** Assembles one snapshot of the caller's workspace. `dataSources`/
   *  `dataTypes`/`dashboards` use `Page.Default` (200 — design.md D3, parity
   *  with the MCP's own unparameterized fan-out); `counts` always reports
   *  each list call's true `PagedResult.total`, so truncation past 200 items
   *  is detectable — HEL-377 makes it self-describing via
   *  `truncation.paginationTruncatedResources`, this ticket's carried finding.
   *
   *  `budgetBytes` (HEL-377 design.md D2/D7/D8): defaults to
   *  `WorkspaceContextBudget.DefaultBudgetBytes` (env-var overridable) so
   *  existing callers with a single argument are unaffected. The assembled
   *  response is built with `WorkspaceContextBudget.PlaceholderTruncation` —
   *  a value that is unconditionally overwritten by the final
   *  `WorkspaceContextBudget.apply` call below, never otherwise read (see
   *  that constant's doc) — and `WorkspaceContextBudget.apply` is the LAST
   *  step before returning, a pure in-memory pass over the already-bounded
   *  structure above (no new DB access, no new `Future` step). */
  def assemble(
      user: AuthenticatedUser,
      budgetBytes: Int = WorkspaceContextBudget.DefaultBudgetBytes
  ): Future[WorkspaceContextResponse] = {
    val sourcesF      = dataSourceService.findAll(user, Page.Default)
    val typesF        = outputRepo.findAllByOwner(user.id, Page.Default)
    val dashboardsF   = dashboardService.findAllVisible(user, Page.Default)
    val summariesF    = pipelineService.listSummaries(user)
    val agentContextF = buildAgentContext(user)
    val connectorsF   = buildConnectors(user)

    for {
      sourcesPage    <- sourcesF
      typesPage      <- typesF
      dashboardsPage <- dashboardsF
      summaries      <- summariesF
      // HEL-914 (production N+1 fix, HEL-865's field report -- 220,197-char response on a
      // 25-source/43-pipeline workspace): `buildPipeline`'s lane-tree lookup used to issue
      // `pipelineRepo.listRootDataSourceIdsInternal` + `pipelineStepRepo.rootIdsOf` ONE PIPELINE
      // AT A TIME inside this `Future.traverse` fan-out -- 2 round trips per pipeline, 2N per
      // request. Both are fetched ONCE here, for every id in `summaries` (already owner-scoped by
      // the `listSummaries` call above -- never a broader/unvalidated id set, mirroring the
      // single-id methods' own "no ownership check, caller must have already done one" contract),
      // and the per-pipeline slice is handed into `buildPipeline` below -- 2 queries for the WHOLE
      // request, not 2 per pipeline.
      pipelineIds     = summaries.map(s => PipelineId(s.id)).toSet
      rootDataSources <- pipelineStepRepoOpt match {
        case None    => Future.successful(Map.empty[PipelineId, Vector[(PipelineRootId, DataSourceId)]])
        case Some(_) => pipelineService.listRootDataSourceIdsInternalBatch(pipelineIds)
      }
      rootIdOfStepAll <- pipelineStepRepoOpt match {
        case None    => Future.successful(Map.empty[PipelineId, Map[PipelineStepId, PipelineRootId]])
        case Some(_) => pipelineService.rootIdsOfBatch(pipelineIds)
      }
      // HEL-914 follow-up (production N+1 fix, HEL-865's field report): the THIRD per-pipeline
      // query on this same lane-tree path -- `buildPipeline` was still calling
      // `pipelineStepRepo.listByPipelineInternal` ONE PIPELINE AT A TIME, on top of the two root
      // lookups already batched above. Fetched ONCE here for every id in `summaries` (same
      // owner-scoped basis as `rootDataSources`/`rootIdOfStepAll` above), sliced per-pipeline in
      // `buildPipeline`.
      stepsByPipeline <- pipelineStepRepoOpt match {
        case None    => Future.successful(Map.empty[PipelineId, Vector[PipelineStep]])
        case Some(_) => pipelineService.listByPipelineInternalBatch(pipelineIds)
      }
      // HEL-2239: every pipeline's steps from ONE batched read, each source's column list read once; the claim ends here, before the response is built.
      // Without a step repo there are no batched maps to hand on, and the read makes its own.
      graphs          = pipelineStepRepoOpt.map(_ => PipelineGraphs(stepsByPipeline, rootIdOfStepAll, rootDataSources))
      analyses       <- contextSteps(user, summaries.map(s => PipelineId(s.id)), graphs)
      pipelines      <- Future.traverse(summaries)(s =>
        buildPipeline(s, user, rootDataSources, rootIdOfStepAll, stepsByPipeline, analyses.get(PipelineId(s.id)))
      )
      dataTypes      <- Future.traverse(typesPage.items)(toDataTypeEntry(_, user))
      dashboards     <- Future.traverse(dashboardsPage.items) { case (d, role) => toDashboardEntry(d, user, role) }
      agentContext   <- agentContextF
      connectors     <- connectorsF
    } yield {
      val assembled = WorkspaceContextResponse(
        generatedAt = Instant.now().toString,
        counts = WorkspaceContextCounts(
          dataSources = sourcesPage.total,
          dataTypes   = typesPage.total,
          pipelines   = summaries.size,
          dashboards  = dashboardsPage.total
        ),
        dataSources = sourcesPage.items.map(toDataSourceEntry),
        dataTypes   = dataTypes,
        pipelines   = pipelines,
        dashboards  = dashboards,
        // HEL-374 design.md D2/D3: computed once, entirely in-memory, AFTER the
        // traverse above completes — `dataTypes` is the exact structure already
        // owner-scoped by `typesPage` (D3), no new DB access, no new Future step.
        joinHints    = computeJoinHints(dataTypes),
        truncation   = WorkspaceContextBudget.PlaceholderTruncation,
        agentContext = agentContext,
        connectors   = connectors
      )
      WorkspaceContextBudget.apply(assembled, budgetBytes, sourcesPage, typesPage, dashboardsPage)
    }
  }

  /** HEL-521 (420-C) design.md Decision 2/3: composes the caller's `AgentPreferences` + top-N
   *  most-recently-useful `AgentMemoryEntry` records into one `WorkspaceContextAgentSection`,
   *  touching every surfaced memory entry (design.md Decision 4 -- ONLY this path ever calls
   *  `AgentMemoryService.touch`, never the MCP read path). Produces
   *  `WorkspaceContextAgentSection.empty` when EITHER `agentPreferencesServiceOpt` or
   *  `agentMemoryServiceOpt` is `None` (tasks.md 2.2) -- a partially-wired environment degrades to
   *  fully empty, not a half-populated section. The wire response carries the pre-touch
   *  `lastUsedAt` values (design.md Decision 3's "re-sorted here, not re-fetched") -- `touch`'s
   *  effect is only ever observable on a LATER `list`/`assemble` call, never this same one.
   *
   *  HEL-531 (420-E) design.md Decision 4: when the already-fetched `preferences.memoryEnabled`
   *  is `false`, the `memoryService.list`/`touch` calls are skipped ENTIRELY -- `agentContext.memory`
   *  is empty, but `agentContext.preferences` still reflects the caller's stored preferences. No
   *  new dependency needed here -- `preferences` was already being fetched before this ticket. */
  private def buildAgentContext(user: AuthenticatedUser): Future[WorkspaceContextAgentSection] =
    (agentPreferencesServiceOpt, agentMemoryServiceOpt) match {
      case (Some(preferencesService), Some(memoryService)) =>
        preferencesService.get(user).flatMap { preferences =>
          if (preferences.memoryEnabled)
            for {
              entries  <- memoryService.list(user).map(_.getOrElse(Seq.empty))
              surfaced  = rankMemoryEntries(entries).take(AgentMemoryTopN)
              _        <- Future.traverse(surfaced)(entry => memoryService.touch(entry.id, user))
            } yield WorkspaceContextAgentSection(
              preferences = AgentPreferencesResponse.fromDomain(preferences),
              memory      = surfaced.map(AgentMemoryEntryResponse.fromDomain)
            )
          else
            Future.successful(
              WorkspaceContextAgentSection(
                preferences = AgentPreferencesResponse.fromDomain(preferences),
                memory      = Vector.empty
              )
            )
        }
      case _ => Future.successful(WorkspaceContextAgentSection.empty)
    }

  /** HEL-828 design.md Decision 5/6: the caller's Connectors, owner-scoped
   *  (`ConnectorRepository.findAll`, the same RLS-scoped query `GET /api/connectors` uses),
   *  projected through the slim, explicitly allow-listed `ConnectorSummary.fromDomain` --
   *  `config`/`defaultHeaders`/`authType` are never read. Degrades to an empty `Vector` when
   *  `connectorRepoOpt` is `None` (design.md Decision 5's "not currently wired" precedent),
   *  mirroring `buildAgentContext`'s own not-wired degrade. */
  private def buildConnectors(user: AuthenticatedUser): Future[Vector[ConnectorSummary]] =
    connectorRepoOpt match {
      case Some(repo) => repo.findAll(user).flatMap(found =>
          connectorSignIns(user, found).map(statuses => found.map(c => ConnectorSummary.fromDomain(c, statuses.get(c.id.value)))))
      case None       => Future.successful(Vector.empty)
    }

  /** Ranks `entries` most-recently-useful first: entries with a `lastUsedAt` sorted descending by
   *  that timestamp, followed by never-used (`lastUsedAt = None`) entries in their incoming order
   *  (design.md Decision 3 -- "nulls-last"; `AgentMemoryService.list` already returns
   *  newest-`createdAt`-first, so the never-used tail stays deterministic without a second sort
   *  key). Does NOT truncate to `AgentMemoryTopN` itself -- callers `.take()` separately, so this
   *  stays independently unit-testable against an unbounded input.
   *
   *  `private[services]` so `WorkspaceContextServiceSpec` can unit-test the ranking directly,
   *  mirroring `computeJoinHints`'s existing testability precedent. */
  private[services] def rankMemoryEntries(entries: Seq[AgentMemoryEntry]): Vector[AgentMemoryEntry] = {
    val (touched, neverUsed) = entries.partition(_.lastUsedAt.isDefined)
    val touchedDesc           = touched.sortBy(_.lastUsedAt.get.toEpochMilli)(Ordering.Long.reverse)
    (touchedDesc ++ neverUsed).toVector
  }

}
