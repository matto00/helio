package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{CreatePipelineTransactionalOutputRequest, CreatePipelineTransactionalStepRequest, PipelineProposal, PipelineProposalSource, PipelineStepConfigCodec, ProposalRestApiConfig}
import com.helio.api.protocols.sources.SqlSourceConfigPayload
import com.helio.domain.model.{DataSourceKind, OutputKind, PipelineStep, PipelineStepKind}
import com.helio.domain.connectors.{ReadOnlySqlGuard, SqlConnectorDriver}
import scala.util.{Failure, Success}

private[pipelines] trait ProposalStructureOps { this: PipelineProposalService =>

  import PipelineProposalService._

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
  private def validateSteps(steps: Vector[CreatePipelineTransactionalStepRequest], roots: Vector[PipelineProposalSource]): Either[ServiceError, Unit] =
    // HEL-2221: client ids are caller-chosen; refused (400, like a duplicate id) before any hashed set of them is built.
    ProposalClientIds.check(steps, roots).flatMap(_ => validateStepsChecked(steps, roots))

  private def validateStepsChecked(steps: Vector[CreatePipelineTransactionalStepRequest], roots: Vector[PipelineProposalSource]): Either[ServiceError, Unit] = {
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
}
