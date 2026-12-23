package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.sources.{DataSourceService, InlineSourceCleanup, SourceService}
import com.helio.api.protocols.pipelines.{PipelineProposal, PipelineProposalApplyResponse, ProposalRestApiConfig}
import com.helio.api.protocols.sources.{DataSourceResponse, RestApiConfigPayload}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind, PipelineId}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository

import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}

/** Applies a reviewed pipeline proposal (HEL-379's schema, HEL-383's apply path).
 *
 *  Turns a `PipelineProposal` (an optionally-new source + a tree of steps +
 *  zero-or-more Outputs — HEL-907 task 1.1) into real resources by composing
 *  the EXISTING services — `SourceService`/`DataSourceService` (source, if
 *  inline) and `PipelineService` (pipeline + steps + Outputs, ONE composed
 *  transactional call, reusing P1.3/HEL-906's `POST /api/pipelines` single-
 *  call create path verbatim rather than re-deriving step/output creation
 *  here), and `PipelineRunService` (the run). It holds no persistence logic
 *  of its own: every write runs under the caller's RLS context via the
 *  composed services, and every delete during rollback goes through
 *  `DataSourceService.delete` / `PipelineService.delete` — never a raw
 *  repository call.
 *
 *  Atomicity: structural validation (mutual-exclusivity, inline-source
 *  name/config presence, the SQL read-only guardrail, step/output shape)
 *  all run up front with no side effects, mirroring
 *  `DashboardProposalService.validateStructure`. If a later step still fails
 *  (pipeline/step/output creation, or the run itself), every resource this
 *  call created is rolled back before the error is returned. Deleting the
 *  pipeline row alone is sufficient to roll back its steps AND Outputs (and
 *  any Output's placements) — both cascade via `ON DELETE CASCADE`
 *  (`pipeline_steps.pipeline_id`, V23; `outputs.pipeline_id` and
 *  `panels.output_id`, V94) — so rollback here never issues a separate
 *  Output delete the way the pre-HEL-907 single-implicit-output version did.
 *  HEL-755 exception: an inline `rest_api`/`sql` schema-fetch failure (at
 *  source-creation time) does not trigger rollback — the source is kept and
 *  it's reported as a durably-persisted `blocked` run instead (see
 *  `createPipeline`, `handleInlineCreated`). Separately, a resolved source
 *  whose kind the execution engine can't run at all
 *  (`PipelineRunService.SparkUnsupportedKinds` — currently empty, since
 *  HEL-758 made `rest_api`/`sql` both execution-supported) gets the same
 *  blocked-run-without-rollback treatment; that guard stays wired as a
 *  forward-looking extension point for a future genuinely-unrunnable kind. */
final class PipelineProposalService(
    private[pipelines] val sourceService: SourceService,
    private[pipelines] val dataSourceService: DataSourceService,
    private[pipelines] val pipelineService: PipelineService,
    private[pipelines] val pipelineRunService: PipelineRunService,
    private[pipelines] val dataSourceRepo: DataSourceRepository,
    // HEL-907 task 1.1: used only to READ BACK the Outputs `pipelineService.create`'s
    // single transactional call already created (for the apply response / rollback
    // logging) -- never to write. Every Output write goes through `pipelineService.create`.
    private[pipelines] val outputRepo: OutputRepository,
    // HEL-1638 (C12): charged before every propose-time live fetch of an inline rest/sql root's schema.
    sourceFetchBudget: SourceFetchBudget
)(implicit private[pipelines] val ec: ExecutionContext) extends ProposalDryRunOps with ProposalStructureOps with ProposalResolveOps with ProposalCreateOps {

  import PipelineProposalService._

  private val log = LoggerFactory.getLogger(getClass)

  // Null only when no DataSourceService is wired, in which case no inline source can be created either.
  private val inlineSourceCleanup: InlineSourceCleanup =
    if (dataSourceService == null) null
    else new InlineSourceCleanup(dataSourceRepo, dataSourceService, if (sourceService == null) null else sourceService.connectorRepository)

  /** HEL-989: `DataSourceService.delete` now refuses (409) while ANY pipeline roots on the source.
   *  Every cleanup caller here deletes the pipeline FIRST (or runs before one exists), so a refusal
   *  means a source was left behind -- [[InlineSourceCleanup]] logs it rather than discarding the `Left`.
   *  HEL-1475: `implicitConnector` also removes the implicit Connector of a bare-`url` REST source this call made. */
  private[pipelines] def cleanupSource(id: DataSourceId, implicitConnector: Boolean, user: AuthenticatedUser): Future[Unit] =
    inlineSourceCleanup.deleteCallCreated(id, implicitConnector, user, "proposal cleanup").map(_ => ())

  /** Non-mutating structural + reference validation (HEL-662 design.md D3), required by that
   *  ticket's Hard Boundary — a `propose_pipeline` tool must never call [[apply]]. Runs the SAME
   *  [[validateStructure]] check `apply` uses, plus — ONLY for a reference to an *existing*
   *  `sourceId` — a read-only [[com.helio.infrastructure.DataSourceRepository.findByIdOwned]]
   *  existence/ownership check, mirroring `DashboardProposalService.validate`'s own "binding
   *  validation against real ids" shape. HEL-1638: it also runs [[dryRun]], apply's
   *  pre-write checks (inline csv rejection; static/sql/rest create checks and root schemas through [[PipelineRootDryRun]];
   *  preflight; cross-owner refs; Output `fieldMapping` column-at-node), writing nothing. An inline rest/sql root needs one
   *  live fetch for its schema, charged to the source-fetch budget here (a refusal is a 429); a fetch failure follows the
   *  same rule as apply (the source is kept with an empty schema, and only an Output with a `fieldMapping` then fails). */
  def validate(proposal: PipelineProposal, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, Unit]] =
    validateStructure(proposal) match {
      case Left(err) => Future.successful(Left(err))
      case Right(_)  =>
        validateAllSourceReferences(proposal.roots, user).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(_)  => dryRun(proposal, user, unit, chargeFetches = true)
        }
    }

  private[pipelines] val createDryRun = new PipelineCreateDryRun(dataSourceRepo)

  private[pipelines] val rootDryRun = new PipelineRootDryRun(dataSourceRepo, sourceService, sourceFetchBudget)

  private[pipelines] type DryRunRoot = PipelineRootDryRun.Root

  def apply(
      proposal: PipelineProposal,
      user: AuthenticatedUser,
      unit: SchemaUnit
  ): Future[Either[ServiceError, PipelineProposalApplyResponse]] =
    prewrite(proposal, user, unit).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(_)  => write(proposal, user, unit)
    }

  /** HEL-2043 D2a: everything `apply` checks BEFORE its first write: structure and the dry run (no side effects, so a refusal
   *  here is safe to retry). apply's own dry-run call does not charge the fetch budget (HEL-1638 C12): the propose that preceded it did. */
  def prewrite(proposal: PipelineProposal, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, Unit]] =
    validateStructure(proposal) match {
      case Left(err) => Future.successful(Left(err))
      // D3b: the dry run's schemas are discarded; its charges return to the pool when the phase ends, before the write phase's own.
      case Right(_)  => unit.releasingPhase(dryRun(proposal, user, unit, chargeFetches = false)).map(_.map(_ => ()))
    }

  /** HEL-2043 D2a: `apply` from its first write on: the inline sources, then the pipeline and its run (rolled back on a failure it saw). */
  private[services] def write(proposal: PipelineProposal, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, PipelineProposalApplyResponse]] =
    resolveAllRoots(proposal.roots, user, unit).flatMap {
      case Left(err)       => Future.successful(Left(err))
      case Right(resolved) => createPipeline(proposal, resolved, user, unit)
    }

  /** Undo an already-successful `apply` result FROM OUTSIDE this service —
   *  e.g. a combined proposal (HEL-387) whose later dashboard phase fails
   *  after this service's own `apply` already succeeded. `apply`'s own
   *  `rollbackAll`/`rollbackSourceOnly` are private and only fire on
   *  `apply`'s own internal failures; this is the new, additive entry point
   *  for "this already succeeded, undo it now."
   *
   *  Deleting the pipeline cascades its steps, its Outputs, AND every
   *  Output's placements (V23/V94 `ON DELETE CASCADE`, see this class's own
   *  scaladoc) — no separate Output delete is issued. Then every source in
   *  `response.sources` (the ones this proposal's own `apply` created inline)
   *  is deleted too. Composed entirely through
   *  `pipelineService.delete`/`dataSourceService.delete` — never a raw
   *  repository call.
   *
   *  The response cannot say whether a REST source's Connector was
   *  call-created, so no per-source Connector flag is passed below.
   *  `DataSourceService.delete` (HEL-1497) removes a deleted REST source's
   *  unadopted "Auto:" Connector itself; a Connector the user made
   *  explicitly is kept. */
  def rollback(response: PipelineProposalApplyResponse, user: AuthenticatedUser): Future[Unit] =
    pipelineService.delete(PipelineId(response.pipeline.id), user).flatMap { _ =>
      // false: the response cannot carry the flag; DataSourceService.delete removes the Auto Connector anyway (HEL-1497).
      Future.sequence(response.sources.map(source => cleanupSource(DataSourceId(source.id), implicitConnector = false, user))).map(_ => ())
    }

}

object PipelineProposalService {

  /** HEL-1900: direct REST source create's pagination rules and message, behind the root's address. */
  private[services] def paginationProblem(cfg: ProposalRestApiConfig, address: String): Option[ServiceError] = {
    // HEL-2221: the headers/parameters name check shares this hook, so validate, analyze and apply all run it for an inline REST source.
    val payload = ProposalRestApiConfig.toRestApiConfigPayload(cfg)
    RestApiConfigPayload.namesProblem(payload).toLeft(()).flatMap(_ => RestApiConfigPayload.validatePagination(payload)).left.toOption.map(msg => ServiceError.BadRequest(s"$address.config: $msg"))
  }

  private[pipelines] val InlineSourceKinds: Set[String] =
    Set(DataSourceKind.Csv, DataSourceKind.RestApi, DataSourceKind.Sql, DataSourceKind.Dataset)

  /** The resolved (existing or just-created) source, plus everything a later
   *  rollback needs so it never has to re-derive state that a prior delete
   *  already invalidated (design.md D5). `responseForClient` is `None` for
   *  the `sourceId` branch (nothing new to report) and `Some` for the inline
   *  branch. `kind` (design.md D2) is the resolved source's `DataSourceKind`
   *  string, populated at every resolution site — used by `createPipeline`
   *  to decide whether the run engine can execute this source at all.
   *  `fetchError` (design.md D1) carries the connector's curated message when
   *  an inline `rest_api`/`sql` schema fetch failed; `None` otherwise. */
  private[services] final case class ResolvedSource(
      id: DataSourceId,
      responseForClient: Option[DataSourceResponse],
      createdByThisCall: Boolean,
      kind: String,
      fetchError: Option[String] = None,
      // HEL-914: the proposal root's own `clientId`, threaded through so
      // `createPipeline` can bind it onto the create-request root and a
      // parentless step's `rootClientId` resolves against it.
      clientId: Option[String] = None,
      // HEL-1475: a bare-`url` REST root made `SourceService.createRest` synthesize an implicit "Auto:" Connector,
      // which this call's own failure cleanup must remove with the source.
      implicitConnector: Boolean = false,
      // HEL-2238 D3: the column list this call's creation of the root wrote, passed to the pipeline create so it does not read it back; `None` for an
      // existing root and for a source whose save wrote nothing.
      writtenSchema: Option[Vector[SchemaField]] = None
  )
}
