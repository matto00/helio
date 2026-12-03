package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.services.ratelimit.SourceFetchBudget
import com.helio.services.sources.{DataSourceService, InlineSourceCleanup, SourceService}
import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, CreatePipelineTransactionalOutputRequest, CreatePipelineTransactionalStepRequest, PipelineProposal, PipelineProposalApplyResponse, PipelineProposalSource, PipelineStepConfigCodec, ProposalOutputSummary, ProposalRestApiConfig}
import com.helio.api.protocols.sources.{CreateSourceRequest, CreateSourceResponse, DataSourceResponse, RestApiConfigPayload, SqlCreateSourceRequest, SqlSourceConfigPayload, StaticDataSourceRequest}
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, DataSourceKind, OutputId, OutputKind, PipelineId, PipelineStep, PipelineStepKind}
import com.helio.domain.connectors.{ReadOnlySqlGuard, SqlConnectorDriver}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.infrastructure.persistence.pipelines.OutputRepository
import com.helio.api.protocols.pipelines.PipelineSummaryResponse

import org.slf4j.LoggerFactory

import scala.concurrent.{ExecutionContext, Future}
import scala.util.{Failure, Success}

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
    sourceService: SourceService,
    dataSourceService: DataSourceService,
    pipelineService: PipelineService,
    pipelineRunService: PipelineRunService,
    dataSourceRepo: DataSourceRepository,
    // HEL-907 task 1.1: used only to READ BACK the Outputs `pipelineService.create`'s
    // single transactional call already created (for the apply response / rollback
    // logging) -- never to write. Every Output write goes through `pipelineService.create`.
    outputRepo: OutputRepository,
    // HEL-1638 (C12): charged before every propose-time live fetch of an inline rest/sql root's schema.
    sourceFetchBudget: SourceFetchBudget
)(implicit ec: ExecutionContext) {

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
  private def cleanupSource(id: DataSourceId, implicitConnector: Boolean, user: AuthenticatedUser): Future[Unit] =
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
  def validate(proposal: PipelineProposal, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    validateStructure(proposal) match {
      case Left(err) => Future.successful(Left(err))
      case Right(_)  =>
        validateAllSourceReferences(proposal.roots, user).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(_)  => dryRun(proposal, user, chargeFetches = true)
        }
    }

  private val createDryRun = new PipelineCreateDryRun(dataSourceRepo)

  /** HEL-1638: apply's pre-write checks as a dry run (writes nothing): `PipelineCreateDryRun` (preflight, ownership, Output
   *  `fieldMapping` column-at-node) through the same functions `createTransactional` calls, with each root's schema as apply
   *  would persist it. Run by `validate` and, before any write, by `apply`. Inline static/sql/rest roots are dry-run through
   *  [[PipelineRootDryRun]]; the live fetch of a rest/sql root is charged to the source-fetch budget when `chargeFetches`
   *  (validate) and not on apply, whose preceding propose already paid and whose `createRest`/`createSql` make the one
   *  persisted-path fetch.
   *
   *  HEL-1727 order: the request-only preflight and cross-owner checks run BEFORE any root's schema fetch, so a proposal with a
   *  step problem is refused without spending a source-fetch unit on each retry (the patch-set resolver has the same order).
   *  Only the Output `fieldMapping` column check needs the fetched schema, so it stays after the roots. With several inline
   *  roots the fold is serial: root 0's charged fetch still precedes root 1's schema-free inline create checks. A step problem
   *  is reported before a root problem; apply runs this same function, so propose and apply agree. */
  private def dryRun(proposal: PipelineProposal, user: AuthenticatedUser, chargeFetches: Boolean): Future[Either[ServiceError, Unit]] = {
    val req = CreatePipelineRequest(
      name    = proposal.pipelineName.trim,
      roots   = proposal.roots.map(r => CreatePipelineRootRequest(sourceId = Some("dry-run"), clientId = r.clientId)),
      tag     = None,
      steps   = proposal.steps,
      outputs = proposal.outputs
    )
    createDryRun.preflight(req, user).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(indices) =>
        proposal.roots.zipWithIndex.foldLeft(Future.successful[Either[ServiceError, Vector[DryRunRoot]]](Right(Vector.empty))) {
          case (acc, (root, idx)) =>
            acc.flatMap {
              case Left(err)   => Future.successful(Left(err))
              case Right(done) => dryRunRootSchema(root, idx, user, chargeFetches).map(_.map(done :+ _))
            }
        }.flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(roots) =>
            indices match {
              case None => Future.successful(Right(()))
              case Some(idxs) =>
                createDryRun.checkOutputs(req, idxs, roots.map(_.schema), roots.zipWithIndex.collect { case (r, i) if r.fetchError.isDefined => i -> r.fetchError.get }.toMap, user)
            }
        }
    }
  }

  private val rootDryRun = new PipelineRootDryRun(dataSourceRepo, sourceService, sourceFetchBudget)

  private type DryRunRoot = PipelineRootDryRun.Root

  private def dryRunRootSchema(source: PipelineProposalSource, idx: Int, user: AuthenticatedUser, chargeFetches: Boolean): Future[Either[ServiceError, DryRunRoot]] = {
    val address = PipelineService.rootAddress(idx)
    val name    = inlineName(source)
    def missingConfig = PipelineRootDryRun.Spec.Invalid(ServiceError.BadRequest(s"$address.config is required for an inline source"))
    val spec: PipelineRootDryRun.Spec = (source.sourceId, source.`type`.map(DataSourceKind.canonicalize)) match {
      case (Some(sourceId), _)                  => PipelineRootDryRun.Spec.Existing(sourceId)
      case (None, Some(DataSourceKind.Csv))     => PipelineRootDryRun.Spec.Csv
      case (None, Some(DataSourceKind.Dataset)) => source.staticConfig.fold(missingConfig: PipelineRootDryRun.Spec)(PipelineRootDryRun.Spec.Static(name, _))
      case (None, Some(DataSourceKind.Sql))     => source.sqlConfig.fold(missingConfig: PipelineRootDryRun.Spec)(PipelineRootDryRun.Spec.Sql(name, _))
      case (None, Some(DataSourceKind.RestApi)) => source.restConfig.fold(missingConfig: PipelineRootDryRun.Spec)(c => PipelineRootDryRun.Spec.Rest(name, ProposalRestApiConfig.toRestApiConfigPayload(c)))
      case _                                    => PipelineRootDryRun.Spec.Invalid(ServiceError.BadRequest(s"$address: sourceId or inline type is required"))
    }
    rootDryRun.rootSchema(spec, address, user, chargeFetches, s"$address: data source not found", inlineCsvRejection(address))
  }

  private def inlineCsvRejection(address: String): ServiceError =
    ServiceError.UnprocessableEntity(
      s"$address: inline csv sources are not supported by apply-proposal yet; create the CSV source separately and reference it via sourceId"
    )

  /** HEL-914 task 6b.4: ownership-checks EVERY root, not only the first — a
   *  serial fold so the FIRST unreadable root's address is what's reported
   *  (matches `resolveAllRoots`'s own left-to-right, first-failure order). */
  private def validateAllSourceReferences(roots: Vector[PipelineProposalSource], user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    roots.zipWithIndex.foldLeft(Future.successful[Either[ServiceError, Unit]](Right(()))) {
      case (acc, (root, idx)) =>
        acc.flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(_)  => validateSourceReference(root, idx, user)
        }
    }

  private def validateSourceReference(source: PipelineProposalSource, idx: Int, user: AuthenticatedUser): Future[Either[ServiceError, Unit]] =
    source.sourceId match {
      case None => Future.successful(Right(()))
      case Some(sourceId) =>
        dataSourceRepo.findByIdOwned(DataSourceId(sourceId), user).flatMap {
          case Some(_) => Future.successful(Right(()))
          case None =>
            // HEL-1639 D4: the commonest mistake is an Output id in `sourceId`. Name it, and name the pipeline to extend, but
            // only when the caller can read that Output (owner or pipeline grantee): a stranger's Output id is just an
            // unknown source, so nothing leaks across tenants.
            OutputReadAccess.readablePipelineId(outputRepo, pipelineService, OutputId(sourceId), user).map {
              case Some(pipelineId) =>
                Left(ServiceError.BadRequest(
                  s"${PipelineService.rootAddress(idx)}: '$sourceId' is an Output, not a data source. Outputs cannot be pipeline roots; " +
                    s"add steps or Outputs to its pipeline $pipelineId with propose_patch_set"
                ))
              case None => Left(ServiceError.NotFound(s"${PipelineService.rootAddress(idx)}: data source not found"))
            }
        }
    }

  def apply(
      proposal: PipelineProposal,
      user: AuthenticatedUser
  ): Future[Either[ServiceError, PipelineProposalApplyResponse]] =
    validateStructure(proposal) match {
      case Left(err) => Future.successful(Left(err))
      case Right(_) =>
        // apply's own dry-run call does not charge the fetch budget (HEL-1638 C12): the propose that preceded it did.
        dryRun(proposal, user, chargeFetches = false).flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(_) =>
            resolveAllRoots(proposal.roots, user).flatMap {
              case Left(err)        => Future.successful(Left(err))
              case Right(resolved)  => createPipeline(proposal, resolved, user)
            }
        }
    }

  /** Resolves EVERY root before any step is created (task 3.2/3.3). A serial
   *  fold, left to right: on the first failure, every root already resolved
   *  in THIS call is rolled back (its inline source deleted) before the
   *  error is returned — an existing-sourceId root contributes nothing to
   *  roll back. */
  private def resolveAllRoots(
      roots: Vector[PipelineProposalSource],
      user: AuthenticatedUser
  ): Future[Either[ServiceError, Vector[ResolvedSource]]] =
    roots.zipWithIndex.foldLeft(Future.successful[Either[ServiceError, Vector[ResolvedSource]]](Right(Vector.empty))) {
      case (acc, (root, idx)) =>
        acc.flatMap {
          case Left(err) => Future.successful(Left(err))
          case Right(resolvedSoFar) =>
            resolveSource(root, idx, user).flatMap {
              case Left(err) =>
                Future.sequence(resolvedSoFar.map(rollbackSourceOnly(_, user))).map(_ => Left(err))
              case Right(resolved) => Future.successful(Right(resolvedSoFar :+ resolved))
            }
        }
    }

  // ── Structural pre-validation (design.md D1/D2) — no side effects ────────

  private[services] def validateStructure(proposal: PipelineProposal): Either[ServiceError, Unit] =
    for {
      _ <- requireNonBlank(proposal.pipelineName, "pipelineName")
      _ <- requireNonEmptyRoots(proposal.roots)
      _ <- validateAllSourceSelectors(proposal.roots)
      _ <- validateSteps(proposal.steps, proposal.roots)
      _ <- validateOutputs(proposal.outputs, proposal.steps)
    } yield ()

  private def requireNonBlank(value: String, field: String): Either[ServiceError, Unit] =
    if (value.trim.isEmpty) Left(ServiceError.BadRequest(s"$field is required")) else Right(())

  private def requireNonEmptyRoots(roots: Vector[PipelineProposalSource]): Either[ServiceError, Unit] =
    if (roots.isEmpty) Left(ServiceError.BadRequest("roots is required and must be non-empty")) else Right(())

  /** Every guardrail applies PER ROOT (task 6b.2); a rejection names the
   *  offending root's request position via `PipelineService.rootAddress`. */
  private def validateAllSourceSelectors(roots: Vector[PipelineProposalSource]): Either[ServiceError, Unit] =
    roots.zipWithIndex.foldLeft[Either[ServiceError, Unit]](Right(())) {
      case (Left(err), _)            => Left(err)
      case (Right(_), (root, idx))   => validateSourceSelector(root, idx)
    }

  /** D1: `sourceId` and an inline `type` are mutually exclusive; exactly one
   *  of the two must be set. The `sourceId` branch's existence/ownership is
   *  checked later, at resolution time (a DB round-trip, not part of
   *  "structural" validation). */
  private def validateSourceSelector(source: PipelineProposalSource, idx: Int): Either[ServiceError, Unit] =
    (source.sourceId, source.`type`) match {
      case (Some(_), Some(_)) =>
        Left(ServiceError.BadRequest(s"${PipelineService.rootAddress(idx)}: specify either sourceId or an inline type, not both"))
      case (None, None) =>
        Left(ServiceError.BadRequest(s"${PipelineService.rootAddress(idx)}: sourceId or inline type is required"))
      case (Some(_), None) =>
        Right(())
      case (None, Some(kind)) =>
        // HEL-1073 design.md Decision 2: canonicalize before validating so a "static"
        // inline type is recognized/validated the same as "dataset".
        validateInlineSource(DataSourceKind.canonicalize(kind), source, idx)
    }

  /** D2: inline `type` must be a recognized kind; `name` and the type-matched
   *  `config` field must both be present BEFORE the `sql` query can be
   *  inspected (the query check would NPE-by-`.get` on an absent `sqlConfig`
   *  otherwise — round-3 skeptic finding). */
  private def validateInlineSource(kind: String, source: PipelineProposalSource, idx: Int): Either[ServiceError, Unit] = {
    val address = PipelineService.rootAddress(idx)
    if (!InlineSourceKinds.contains(kind))
      Left(ServiceError.BadRequest(s"$address.type must be one of ${InlineSourceKinds.toSeq.sorted.mkString(", ")}"))
    else if (source.name.forall(_.trim.isEmpty))
      Left(ServiceError.BadRequest(s"$address.name is required for an inline source"))
    else
      kind match {
        case DataSourceKind.Csv     => requireConfig(source.csvConfig, address)
        case DataSourceKind.RestApi =>
          source.restConfig match {
            case None      => Left(ServiceError.BadRequest(s"$address.config is required for an inline source"))
            case Some(cfg) => validateRestConfig(cfg, address)
          }
        case DataSourceKind.Dataset => requireConfig(source.staticConfig, address)
        case DataSourceKind.Sql =>
          source.sqlConfig match {
            case None      => Left(ServiceError.BadRequest(s"$address.config is required for an inline source"))
            case Some(cfg) =>
              SqlSourceConfigPayload.toDomainChecked(cfg).flatMap(c => ReadOnlySqlGuard.check(c.query, c.dialect).flatMap(_ => SqlConnectorDriver.validateConfigShape(c))).left.map(ServiceError.BadRequest(_))
          }
      }
  }

  private def requireConfig(config: Option[_], address: String): Either[ServiceError, Unit] =
    if (config.isDefined) Right(())
    else Left(ServiceError.BadRequest(s"$address.config is required for an inline source"))

  /** HEL-829 design.md Decision 2: exactly one of `connectorId`/`url`/
   *  `newConnector` must be present. `url` is kept (the legacy bare-URL path
   *  is still dual-supported via `SourceService.createRest`'s implicit-
   *  Connector synthesis, unchanged by this ticket). */
  private[services] def validateRestConfig(cfg: ProposalRestApiConfig, address: String = "source"): Either[ServiceError, Unit] = {
    val presentCount = Vector(cfg.connectorId, cfg.url, cfg.newConnector).count(_.isDefined)
    if (presentCount == 1) paginationProblem(cfg, address).orElse(ProposalRateLimit.problem(cfg, address)).toLeft(())
    else Left(ServiceError.BadRequest(
      s"$address.config: exactly one of connectorId, url, or newConnector is required for a rest_api source"
    ))
  }

  /** Every step's `type` must be a recognized `PipelineStepKind`, its `config`
   *  must decode for that kind, `clientId` must be non-blank and unique
   *  within the proposal, and `parentStepId` (when present) must resolve to
   *  an EARLIER step's `clientId` in the same proposal (HEL-907 task 1.1 —
   *  mirrors `PipelineCreateTransaction.buildStepsAction`'s own transactional-create
   *  validation, kept in sync deliberately: both reject the same shapes, so
   *  a proposal that validates here is guaranteed to also pass
   *  `pipelineService.create`'s own re-validation at apply time).
   *
   *  Deliberately does NOT itself check second-source ownership for
   *  join/union/lookup configs: `apply` funnels into `pipelineService.create`,
   *  whose `validateStepCrossOwnerRefs` performs that ACL check (and, since
   *  HEL-950, skips it for an empty id via
   *  `PipelineStepConfigCodec.secondaryDataSourceId`). Recorded because that
   *  reliance was previously silent -- a reader adding an ownership check here
   *  would be duplicating one that already runs one layer down. */
  private def validateSteps(steps: Vector[CreatePipelineTransactionalStepRequest], roots: Vector[PipelineProposalSource]): Either[ServiceError, Unit] = {
    val rootClientIds = roots.flatMap(_.clientId).toSet
    steps.zipWithIndex.foldLeft[Either[ServiceError, (Set[String], Unit)]](Right((Set.empty[String], ()))) {
      case (Left(err), _) => Left(err)
      case (Right((seenClientIds, _)), (step, idx)) =>
        validateStep(step, idx, seenClientIds, roots.size, rootClientIds).map(_ => (seenClientIds + step.clientId, ()))
    }.map(_ => ())
  }

  private def validateStep(
      step: CreatePipelineTransactionalStepRequest,
      idx: Int,
      seenClientIds: Set[String],
      rootCount: Int,
      rootClientIds: Set[String]
  ): Either[ServiceError, Unit] =
    if (step.clientId.trim.isEmpty)
      Left(ServiceError.BadRequest(s"step ${idx + 1}: clientId is required"))
    else if (seenClientIds.contains(step.clientId))
      Left(ServiceError.BadRequest(s"step ${idx + 1}: duplicate clientId '${step.clientId}'"))
    else if (step.parentStepId.exists(p => !seenClientIds.contains(p)))
      Left(ServiceError.BadRequest(
        s"step ${idx + 1} ('${step.clientId}'): parentStepId '${step.parentStepId.get}' must be an earlier step's clientId in this same proposal"
      ))
    // HEL-914 task 3.2/R13: a parentless step on a multi-root proposal MUST name its root via
    // `rootClientId` -- never a silent default to roots[0].
    else if (step.parentStepId.isEmpty && rootCount > 1 && step.rootClientId.forall(_.trim.isEmpty))
      Left(ServiceError.BadRequest(
        s"step ${idx + 1} ('${step.clientId}'): rootClientId is required for a parentless step when the proposal has more than one root"
      ))
    else if (step.parentStepId.isEmpty && step.rootClientId.exists(r => r.trim.nonEmpty && !rootClientIds.contains(r)))
      Left(ServiceError.BadRequest(
        s"step ${idx + 1} ('${step.clientId}'): rootClientId '${step.rootClientId.get}' must be a root's clientId in this same proposal"
      ))
    else if (!PipelineStepKind.Authorable.contains(step.`type`))
      Left(ServiceError.BadRequest(
        s"step ${idx + 1}: invalid type '${step.`type`}'. Valid step types: ${PipelineStepKind.Authorable.toSeq.sorted.mkString(", ")}"
      ))
    else
      // HEL-814 D0/D2: checking only decode Success/Failure lets a wrong-shape config through,
      // because the decoder is contractually tolerant. 422 matches
      // `pipeline-step-config-rejection`'s status for a rejected config; the 400 below is kept
      // for the distinct "did not parse" case.
      PipelineStep.rawConfigProblem(step.`type`, step.config.compactPrint) match {
        case Some(msg) => Left(ServiceError.UnprocessableEntity(s"step ${idx + 1}: $msg"))
        case None =>
          PipelineStepConfigCodec.decode(step.`type`, step.config.compactPrint) match {
            case Success(_) =>
              // HEL-1639 D4: the full schema-independent config check analyze itself runs (declared required
              // keys plus the per-kind validators), so `lookup {}` is rejected here, naming the missing keys,
              // instead of passing propose and failing at apply.
              ProposalStepRules.problem(step.`type`, step.config.compactPrint) match {
                case Some(problems) => Left(ServiceError.UnprocessableEntity(s"step ${idx + 1} ('${step.`type`}'): $problems"))
                case None           => Right(())
              }
            case Failure(_) => Left(ServiceError.BadRequest(s"step ${idx + 1}: invalid '${step.`type`}' config"))
          }
      }

  /** Every output's `name` must be non-blank, `kind` must be a recognized
   *  `OutputKind`, and `nodeStepClientId` (when present) must resolve to a
   *  `clientId` in `steps` — mirrors `PipelineCreateTransaction.buildOutputsAction`'s
   *  own transactional-create validation (same "kept in sync deliberately"
   *  rationale as `validateSteps`). */
  private def validateOutputs(
      outputs: Vector[CreatePipelineTransactionalOutputRequest],
      steps: Vector[CreatePipelineTransactionalStepRequest]
  ): Either[ServiceError, Unit] = {
    val stepClientIds = steps.map(_.clientId).toSet
    outputs.zipWithIndex.foldLeft[Either[ServiceError, Unit]](Right(())) {
      case (Left(err), _) => Left(err)
      case (Right(_), (output, idx)) =>
        if (output.name.trim.isEmpty)
          Left(ServiceError.BadRequest(s"output ${idx + 1}: name is required"))
        else if (output.nodeStepClientId.exists(c => !stepClientIds.contains(c)))
          Left(ServiceError.BadRequest(
            s"output ${idx + 1} ('${output.name}'): nodeStepClientId '${output.nodeStepClientId.get}' must be a step's clientId in this same proposal"
          ))
        else
          OutputKind.fromString(output.kind).left.map(ServiceError.BadRequest(_)).map(_ => ())
    }
  }

  private def resolveSource(
      source: PipelineProposalSource,
      idx: Int,
      user: AuthenticatedUser
  ): Future[Either[ServiceError, ResolvedSource]] = {
    val address = PipelineService.rootAddress(idx)
    // HEL-1073 design.md Decision 2: canonicalize before matching so a "static" inline
    // type resolves the same branch as "dataset".
    (source.sourceId, source.`type`.map(DataSourceKind.canonicalize)) match {
      case (Some(sourceId), _) =>
        resolveExistingSource(sourceId, source.clientId, address, user)
      case (None, Some(DataSourceKind.Csv)) =>
        // D3: schema-valid but apply-time-rejected — no bytes channel exists
        // in a JSON proposal for `DataSourceService.createCsv`'s upload path.
        Future.successful(Left(inlineCsvRejection(address)))
      case (None, Some(DataSourceKind.Sql))      => resolveSqlSource(source, address, user)
      case (None, Some(DataSourceKind.RestApi))  => resolveRestSource(source, address, user)
      case (None, Some(DataSourceKind.Dataset))  => resolveStaticSource(source, address, user)
      case _ =>
        // Unreachable: validateStructure already rejected every other shape.
        Future.successful(Left(ServiceError.BadRequest(s"$address: sourceId or inline type is required")))
    }
  }

  private def resolveExistingSource(sourceId: String, clientId: Option[String], address: String, user: AuthenticatedUser): Future[Either[ServiceError, ResolvedSource]] =
    dataSourceRepo.findByIdOwned(DataSourceId(sourceId), user).map {
      case None => Left(ServiceError.NotFound(s"$address: data source not found"))
      case Some(ds) =>
        Right(ResolvedSource(ds.id, responseForClient = None, createdByThisCall = false, kind = ds.kind, clientId = clientId))
    }

  private def resolveSqlSource(source: PipelineProposalSource, address: String, user: AuthenticatedUser): Future[Either[ServiceError, ResolvedSource]] =
    source.sqlConfig match {
      case None => Future.successful(Left(ServiceError.BadRequest(s"$address.config is required for an inline source")))
      case Some(cfg) =>
        sourceService.createSql(SqlCreateSourceRequest(inlineName(source), DataSourceKind.Sql, cfg), user).flatMap {
          case Left(err)  => Future.successful(Left(err))
          case Right(csr) => handleInlineCreated(csr, DataSourceKind.Sql, source.clientId)
        }
    }

  private def resolveRestSource(source: PipelineProposalSource, address: String, user: AuthenticatedUser): Future[Either[ServiceError, ResolvedSource]] =
    source.restConfig match {
      case None => Future.successful(Left(ServiceError.BadRequest(s"$address.config is required for an inline source")))
      case Some(cfg) =>
        sourceService
          .createRest(
            CreateSourceRequest(inlineName(source), DataSourceKind.RestApi, ProposalRestApiConfig.toRestApiConfigPayload(cfg), fieldOverrides = None),
            user
          )
          .flatMap {
            case Left(err)  => Future.successful(Left(err))
            case Right(csr) => handleInlineCreated(csr, DataSourceKind.RestApi, source.clientId, implicitConnector = cfg.url.isDefined && cfg.connectorId.isEmpty)
          }
    }

  private def resolveStaticSource(source: PipelineProposalSource, address: String, user: AuthenticatedUser): Future[Either[ServiceError, ResolvedSource]] =
    source.staticConfig match {
      case None => Future.successful(Left(ServiceError.BadRequest(s"$address.config is required for an inline source")))
      case Some(cfg) =>
        dataSourceService
          .createStatic(StaticDataSourceRequest(inlineName(source), DataSourceKind.Dataset, cfg.columns, cfg.rows), user)
          .flatMap {
            case Left(err) => Future.successful(Left(err))
            case Right(ds) =>
              // HEL-904: no companion DataType to capture anymore — the inferred schema
              // lives on the source row itself, deleted automatically alongside it.
              Future.successful(Right(ResolvedSource(
                ds.id,
                responseForClient = Some(DataSourceResponse.fromDomain(ds)),
                createdByThisCall = true,
                kind              = DataSourceKind.Dataset,
                clientId          = source.clientId
              )))
          }
    }

  /** Shared `rest_api`/`sql` post-create handling (design.md D1): a
   *  `fetchError` means schema inference failed and no inferred schema was
   *  ever populated for this source — the source is KEPT (not deleted) and
   *  the connector's curated message is threaded onto `ResolvedSource.fetchError`
   *  so `createPipeline` can surface it as a `blocked` run's `blockedReason`
   *  instead of aborting the whole apply. */
  private def handleInlineCreated(csr: CreateSourceResponse, kind: String, clientId: Option[String], implicitConnector: Boolean = false): Future[Either[ServiceError, ResolvedSource]] = {
    val sourceId = DataSourceId(csr.source.id)
    Future.successful(Right(ResolvedSource(
      sourceId,
      responseForClient = Some(csr.source),
      createdByThisCall = true,
      kind              = kind,
      fetchError        = csr.fetchError,
      clientId          = clientId,
      implicitConnector = implicitConnector
    )))
  }

  private def inlineName(source: PipelineProposalSource): String =
    source.name.getOrElse("").trim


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

  // ── Pipeline + steps + outputs (ONE transactional call) + run, then rollback on any failure ──

  private def createPipeline(
      proposal: PipelineProposal,
      resolved: Vector[ResolvedSource],
      user: AuthenticatedUser
  ): Future[Either[ServiceError, PipelineProposalApplyResponse]] =
    pipelineService
      .create(
        CreatePipelineRequest(
          name    = proposal.pipelineName.trim,
          // HEL-914: one CreatePipelineRootRequest per resolved proposal root, in request
          // order, carrying that root's own `clientId` forward so a parentless step's
          // `rootClientId` resolves against it exactly as `pipelineService.create` already
          // resolves `add_root`/`create_pipeline` request roots.
          roots   = resolved.map(r => CreatePipelineRootRequest(sourceId = Some(r.id.value), clientId = r.clientId)),
          tag     = None,
          steps   = proposal.steps,
          outputs = proposal.outputs
        ),
        user
      )
      .flatMap {
        case Left(err) =>
          // Nothing pipeline-side to roll back — `create`'s transactional path is all-or-nothing,
          // so a Left here means nothing was persisted. Every root this call created still needs
          // cleanup (task 3.3 extends rollback from one source to the created set).
          Future.sequence(resolved.map(rollbackSourceOnly(_, user))).map(_ => Left(err))
        case Right(summary) =>
          val pipelineId = PipelineId(summary.id)
          outputRepo.listByPipelineInternal(pipelineId).flatMap { createdOutputs =>
            val outputSummaries = createdOutputs.map(o =>
              ProposalOutputSummary(o.id.value, o.name, OutputKind.asString(o.kind), o.node.stepId.map(_.value))
            )
            finishPipeline(pipelineId, outputSummaries, summary, resolved, user)
          }
      }

  /** Everything downstream of a successfully-created pipeline (+ steps +
   *  Outputs): the spark-unsupported/schema-fetch-failure blocked-run
   *  branch, and the real `submit` branch. */
  private def finishPipeline(
      pipelineId: PipelineId,
      outputs: Vector[ProposalOutputSummary],
      summary: PipelineSummaryResponse,
      resolved: Vector[ResolvedSource],
      user: AuthenticatedUser
  ): Future[Either[ServiceError, PipelineProposalApplyResponse]] = {
    val newSources = resolved.collect { case r if r.responseForClient.isDefined => r.responseForClient.get }
    // design.md D2 (of HEL-755) + HEL-758 fix, extended to every root (task 6b.3):
    // TWO independent reasons never reach `submit` — (a) ANY resolved root's kind the run
    // engine can't execute AT ALL regardless of connectivity (`SparkUnsupportedKinds`,
    // currently empty), or (b) ANY root's inline schema-fetch already failed at creation
    // time. Skip `submit` entirely and never roll back; the pipeline, sources, and Outputs
    // are kept, and the response reports a durably-persisted blocked run instead, naming
    // EVERY failing root (task 6b.3), not only the first.
    val unsupported = resolved.zipWithIndex.filter { case (r, _) => PipelineRunService.SparkUnsupportedKinds.contains(r.kind) }
    val fetchFailed = resolved.zipWithIndex.filter { case (r, _) => r.fetchError.isDefined }
    if (unsupported.nonEmpty || fetchFailed.nonEmpty) {
      val fetchReasons = fetchFailed.map { case (r, idx) =>
        s"${PipelineService.rootAddress(idx)}: could not fetch from the source: ${r.fetchError.get}"
      }
      val unsupportedReasons = unsupported.map { case (r, idx) =>
        s"${PipelineService.rootAddress(idx)}: ${r.kind} sources aren't executed automatically yet"
      }
      val reason = (fetchReasons ++ unsupportedReasons).mkString("; ") +
        " — fix the source configuration(s), then trigger a run from the pipeline."
      pipelineRunService.recordUnrunnable(pipelineId, reason, user).map { runResult =>
        Right(PipelineProposalApplyResponse(
          sources  = newSources,
          pipeline = summary,
          outputs  = outputs,
          run      = runResult
        ))
      }
    } else {
      pipelineRunService.submit(pipelineId, isDry = false, user).flatMap {
        case Left(err) =>
          // D6: run failure is "a failure at any step" — full
          // rollback, not a partial success with run: null.
          rollbackAll(pipelineId, resolved, user).map(_ => Left(err))
        // HEL-570 (design.md Decision 8): a blocked run returns `Right`
        // with the Output(s) never populated — treated identically to a run
        // failure for rollback purposes, since a "success" response here
        // would point the caller at empty Outputs. Must be checked BEFORE
        // the unguarded `Right(runResult)` case.
        case Right(runResult) if runResult.blocked =>
          rollbackAll(pipelineId, resolved, user).map(_ => Left(
            ServiceError.UnprocessableEntity(runResult.blockedReason.getOrElse("Run blocked by an assertion failure"))
          ))
        case Right(runResult) =>
          Future.successful(Right(PipelineProposalApplyResponse(
            sources  = newSources,
            pipeline = summary,
            outputs  = outputs,
            run      = runResult
          )))
      }
    }
  }

  /** Full rollback: pipeline (cascades steps/Outputs/placements/runs, see
   *  this class's own scaladoc) → every inline source this call created,
   *  across every root (task 6b.3a: one accumulated cleanup list, the same
   *  one `resolveAllRoots`'s resolve-time rollback uses — never two separate
   *  notions of what to clean up). */
  private def rollbackAll(
      pipelineId: PipelineId,
      resolved: Vector[ResolvedSource],
      user: AuthenticatedUser
  ): Future[Unit] =
    pipelineService.delete(pipelineId, user).flatMap { _ =>
      Future.sequence(resolved.map(rollbackSourceOnly(_, user))).map(_ => ())
    }

  /** Deletes the inline source, if this call created one — its inferred schema lives
   *  inline (`data_sources.inferred_schema`), so there is no separate companion row to
   *  clean up. No-op for the `sourceId` branch (nothing was created). */
  private def rollbackSourceOnly(resolved: ResolvedSource, user: AuthenticatedUser): Future[Unit] =
    if (!resolved.createdByThisCall) Future.successful(())
    else cleanupSource(resolved.id, resolved.implicitConnector, user)
}

object PipelineProposalService {

  /** HEL-1900: direct REST source create's pagination rules and message, behind the root's address. */
  private[services] def paginationProblem(cfg: ProposalRestApiConfig, address: String): Option[ServiceError] =
    RestApiConfigPayload.validatePagination(ProposalRestApiConfig.toRestApiConfigPayload(cfg)).left.toOption.map(msg => ServiceError.BadRequest(s"$address.config: $msg"))

  private val InlineSourceKinds: Set[String] =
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
      implicitConnector: Boolean = false
  )
}
