package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.{CostReasonResponse, CostVerdictResponse, PipelineStepConfigCodec}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.engine.{PipelineAnalyzeService, PipelineCostEstimator, ProjectionRefused, SchemaReadLimits}
import com.helio.domain.model.{AuthenticatedUser, DataSource, DataSourceColumns, DataSourceId, Pipeline, PipelineId, PipelineRootId, PipelineStep, PipelineStepId, SchemaDrift}
import com.helio.infrastructure.persistence.pipelines.{BaselineSize, PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.pipelines.PipelineRepository.PipelineSummary
import com.helio.infrastructure.persistence.sources.{DataSourceRepository, SchemaScope}
import com.helio.services.{ServiceError, SourceReadRefusal}
import com.helio.services.sources.{StoredSchemaLists, StoredSchemaLookup, StoredSchemaRef}

import scala.concurrent.{ExecutionContext, Future}

/** The full analyze read. Split out of `PipelineAnalyzeReads` (HEL-2239).
 *
 *  Its column lists go into the response, so they are claimed on the request's [[SchemaUnit]], which the route holds until the body is written. Every
 *  other read (names, upsert targets, cost inputs, grant role) runs first: the claim is the request's last wait. */
private[pipelines] final class PipelineFullAnalyze(
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    dataSourceRepo: DataSourceRepository,
    costInputGathering: PipelineCostInputGathering,
    support: PipelineServiceSupport
)(implicit ec: ExecutionContext) {

  import support.{toAnalyzeStepResponse, toWarningResponse}

  private val storedLists = new StoredSchemaLists(dataSourceRepo)
  private val driftRead   = new PipelineDriftRead(pipelineRepo)

  /** Sharing-aware analyze. Owner, editor, and viewer can analyze. */
  def analyze(pipelineId: PipelineId, user: AuthenticatedUser, unit: SchemaUnit): Future[Either[ServiceError, PipelineAnalysis]] = {
    val summaryF  = pipelineRepo.findSummaryByIdShared(pipelineId, Some(user))
    val pipelineF = pipelineRepo.findByIdShared(pipelineId, Some(user))
    summaryF.zip(pipelineF).flatMap {
      case (Some(summary), Some(pipeline)) =>
        // Access confirmed by findByIdShared above; the privileged reads below are keyed by that pipeline.
        gather(pipelineId, pipeline, summary.lastRunRowCount, user)
          .flatMap(inputs => answer(pipelineId, pipeline, summary, user, inputs, unit))
          .recover { case refused: ProjectionRefused => Left(SourceReadRefusal.connectorFailure(refused.message)) }
      case _ => Future.successful(Left(ServiceError.NotFound(s"Pipeline not found: ${pipelineId.value}")))
    }
  }

  /** Everything the read needs that is not a column list. */
  private def gather(pipelineId: PipelineId, pipeline: Pipeline, lastRunRowCount: Option[Long], user: AuthenticatedUser): Future[Inputs] =
    for {
      allSteps       <- pipelineStepRepo.listByPipelineInternal(pipelineId)
      // One source schema per root, keyed by root id (`pipeline-analyze-api`).
      roots          <- pipelineRepo.listRootDataSourceIdsInternal(pipelineId)
      rootIdOfStep   <- pipelineStepRepo.rootIdsOf(pipelineId)
      // HEL-1661: roots as the caller sees them feed only the response schemas. Names here; the lists come from the claim.
      rootRows       <- Future.traverse(roots) { case (rootId, dsId) => dataSourceRepo.findByIdOwned(dsId, user).map(row => (rootId, dsId, row)) }
      upsertProblems <- UpsertTargetAnalysis.problems(
                          allSteps.map(s => (s.id.value, s.kind, PipelineStepConfigCodec.encode(s))),
                          AuthenticatedUser(pipeline.ownerId),
                          dataSourceRepo
                        )
      // HEL-1092/HEL-1093/HEL-1661 D1: the estimator half of the verdict is the pipeline's own (owner's), identical for every admitted caller.
      costInput      <- costInputGathering.gather(pipelineId, allSteps.filter(_.enabled), lastRunRowCount, resolveRoot = dsId => dataSourceRepo.findByIdInternal(dsId))
      // HEL-1648: the caller's permission role; `canRun` mirrors the run route's owner-or-editor check.
      callerRole     <- if (pipeline.ownerId.value == user.id.value) Future.successful("owner")
                        else pipelineRepo.findGrantRole(pipelineId, user).map(r => if (r.contains("editor")) "editor" else "viewer")
      baseline       <- driftRead.baselineSize(pipelineId)
    } yield Inputs(allSteps, roots, rootIdOfStep, rootRows, upsertProblems, PipelineCostEstimator.estimate(costInput), callerRole, baseline)

  /** Every list the response is built from, in one claim: the roots as the caller sees them, for a non-owner also as the owner sees them (step validity,
   *  drift), and the join, union and lookup secondaries. A wide baseline over ordinary lists opens the unit too, before the comparison's stream. */
  private def lists(pipeline: Pipeline, user: AuthenticatedUser, inputs: Inputs, unit: SchemaUnit): Future[Either[ServiceError, StoredSchemaLookup]] = {
    val encoded = inputs.allSteps.map(s => s.kind -> PipelineStepConfigCodec.encode(s))
    val refs =
      inputs.roots.map { case (_, dsId) => StoredSchemaRef(dsId, SchemaScope.Owned(user)) } ++
        (if (pipeline.ownerId.value == user.id.value) Vector.empty
         else inputs.roots.map { case (_, dsId) => StoredSchemaRef(dsId, SchemaScope.OwnedBy(pipeline.ownerId)) }) ++
        PipelineStepOwnership.secondarySourceIds(encoded).map(StoredSchemaRef(_, SchemaScope.Internal))

    storedLists.plan(refs).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(step) =>
        val ordinary = inputs.baseline.forall(b => SchemaReadLimits.OrdinaryLists.covers(step.columns + b.columns, step.nameChars + b.nameChars))
        storedLists.readHeld(step, unit).flatMap {
          case Right(lookup) if !ordinary && !unit.isOpen =>
            unit.open().map(_.left.map(SourceReadRefusal.connectorFailure).map(_ => lookup))
          case other => Future.successful(other)
        }
    }
  }

  private def answer(
      pipelineId: PipelineId,
      pipeline: Pipeline,
      summary: PipelineSummary,
      user: AuthenticatedUser,
      inputs: Inputs,
      unit: SchemaUnit
  ): Future[Either[ServiceError, PipelineAnalysis]] =
    lists(pipeline, user, inputs, unit).flatMap {
      case Left(err) => Future.successful(Left(err))
      case Right(lookup) =>
        val callerIsOwner = pipeline.ownerId.value == user.id.value
        val ownerScope    = if (callerIsOwner) SchemaScope.Owned(user) else SchemaScope.OwnedBy(pipeline.ownerId)
        // HEL-1516 D2: drift compares the baseline with the PRIMARY root's source as the pipeline OWNER sees it.
        val primary = inputs.roots.headOption.map(_._2)
        // No baseline (never run, or one of a shape that does not map) is no drift.
        val compared =
          if (inputs.baseline.isEmpty) Future.successful(Right(None))
          else
            driftRead.drift(
              pipelineId, primary, pipeline.ownerId,
              current     = primary.flatMap(lookup.get(_, ownerScope)).getOrElse(Vector.empty),
              listVersion = primary.filter(lookup.get(_, ownerScope).isDefined).flatMap(lookup.version),
              unit        = unit
            )
        compared.map(_.map(drift => project(pipeline, summary, user, inputs, lookup, drift, unit)))
    }

  private def project(
      pipeline: Pipeline,
      summary: PipelineSummary,
      user: AuthenticatedUser,
      inputs: Inputs,
      lookup: StoredSchemaLookup,
      drift: Option[SchemaDrift],
      unit: SchemaUnit
  ): PipelineAnalysis = {
    val callerIsOwner = pipeline.ownerId.value == user.id.value
    val fetched = PipelineAnalyzeProjection.Fetched(
      rootDsOpts = inputs.rootRows.map { case (rootId, dsId, row) =>
        rootId.value -> row.flatMap(r => lookup.get(dsId, SchemaScope.Owned(user)).map(DataSourceColumns.attach(r, _)))
      },
      secondarySchemas = PipelineStepOwnership
        .secondarySourceIds(inputs.allSteps.map(s => s.kind -> PipelineStepConfigCodec.encode(s)))
        .flatMap(id => lookup.get(id, SchemaScope.Internal).filter(_.nonEmpty).map(id.value -> _))
        .toMap,
      upsertProblems = inputs.upsertProblems
    )
    // HEL-1661 D2: the roots as the pipeline OWNER sees them, read only to decide a non-owner's step validity.
    val ownerSchemas =
      if (callerIsOwner) None
      else Some(inputs.roots.map { case (rootId, dsId) => rootId.value -> lookup.get(dsId, SchemaScope.OwnedBy(pipeline.ownerId)).getOrElse(Vector.empty) }.toMap)

    val meter = new DerivedColumnCharges(unit)
    meter.alreadyCharged(lookup.all)
    val projected = PipelineAnalyzeProjection.project(inputs.allSteps, inputs.rootIdOfStep, fetched, ownerSchemas, meter)
    val analyzed  = projected.analyzed

    PipelineAnalysis(
      id          = summary.id,
      name        = summary.name,
      roots       = projected.rootSchemas.map { case (rid, dsName, schema) => RootSchema(rid, dsName, schema) },
      steps       = analyzed,
      drift       = drift,
      costVerdict = toCostVerdictResponse(inputs.verdict, inputs.callerRole != "viewer", analyzed, !callerIsOwner, summary.lastRunRowCount),
      warnings    = projected.warnings.map(toWarningResponse),
      callerRole  = inputs.callerRole,
      describe    = toAnalyzeStepResponse
    )
  }

  /** HEL-1266 (design.md D1-D3): an enabled step with a `validationError` is a run that is certain
   *  to fail, so it adds a `step-config-invalid` reason (after the estimator's, in step order) and
   *  clears both `autoRunnable` and `canRun`. Permission stays inside `canRun` with no reason code. */
  private def toCostVerdictResponse(
      v:             PipelineCostEstimator.CostVerdict,
      canRun:        Boolean,
      analyzed:      Vector[PipelineAnalyzeService.AnalyzedStep],
      nonOwner:      Boolean,
      lastRunRows:   Option[Long]
  ): CostVerdictResponse = {
    val configReasons = analyzed.flatMap(s => s.validationError.map(CostReasonResponse(PipelineAnalyzeService.StepConfigInvalidCode, _, Some(s.id))))
    // HEL-1661 D3: a non-owner gets each estimator reason's code with a fixed neutral detail (no source kind, URL
    // wording or count), and never the owner's live dataset row count: `estimateRows` falls back to it on a never-run
    // pipeline, so a non-owner's `estimatedRows` is the last-run count (already shown in the header) or absent.
    val estimatorReasons = v.reasons.map { r =>
      CostReasonResponse(r.code, if (nonOwner) neutralDetail(r.code) else r.detail, r.stepId)
    }
    CostVerdictResponse(
      autoRunnable  = v.autoRunnable && configReasons.isEmpty,
      estimatedRows = if (nonOwner) lastRunRows else v.estimatedRows,
      stepCount     = v.stepCount,
      reasons       = estimatorReasons ++ configReasons,
      canRun        = canRun && configReasons.isEmpty
    )
  }

  private def neutralDetail(code: String): String =
    PipelineAnalyzeReads.NeutralReasonDetail.getOrElse(code, PipelineAnalyzeReads.GenericReasonDetail)

  private case class Inputs(
      allSteps: Vector[PipelineStep],
      roots: Vector[(PipelineRootId, DataSourceId)],
      rootIdOfStep: Map[PipelineStepId, PipelineRootId],
      rootRows: Vector[(PipelineRootId, DataSourceId, Option[DataSource])],
      upsertProblems: Map[String, String],
      verdict: PipelineCostEstimator.CostVerdict,
      callerRole: String,
      baseline: Option[BaselineSize]
  )
}
