package com.helio.services.pipelines

import com.helio.services.ServiceError
import com.helio.api.protocols.pipelines.{CreatePipelineRequest, CreatePipelineRootRequest, PipelineProposal, PipelineProposalApplyResponse, ProposalOutputSummary}
import com.helio.domain.connectors.SchemaUnit
import com.helio.domain.model.{AuthenticatedUser, OutputKind, PipelineId}
import com.helio.api.protocols.pipelines.PipelineSummaryResponse

import scala.concurrent.Future

private[pipelines] trait ProposalCreateOps { this: PipelineProposalService =>

  import PipelineProposalService._

  // ── Pipeline + steps + outputs (ONE transactional call) + run, then rollback on any failure ──

  private[pipelines] def createPipeline(
      proposal: PipelineProposal,
      resolved: Vector[ResolvedSource],
      user: AuthenticatedUser,
      unit: SchemaUnit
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
        user,
        unit,
        // HEL-2238 D3: a root this apply created hands its written column list on, so the create reads nothing back for it.
        writtenSchemas = resolved.flatMap(r => r.writtenSchema.map(r.id -> _)).toMap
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
            finishPipeline(pipelineId, outputSummaries, summary, resolved, user, unit)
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
      user: AuthenticatedUser,
      unit: SchemaUnit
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
      // HEL-2215 D3d: the in-request run claims through the request's unit (zero-wait while the unit holds capacity, C3).
      pipelineRunService.submit(pipelineId, isDry = false, user, claimBudget = Some(unit.runClaimBudget())).flatMap {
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
  private[pipelines] def rollbackSourceOnly(resolved: ResolvedSource, user: AuthenticatedUser): Future[Unit] =
    if (!resolved.createdByThisCall) Future.successful(())
    else cleanupSource(resolved.id, resolved.implicitConnector, user)
}
