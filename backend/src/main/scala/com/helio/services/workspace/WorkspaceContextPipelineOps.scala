package com.helio.services.workspace

import com.helio.api.protocols.pipelines.{AnalyzeStepResponse, PipelineSummaryResponse}
import com.helio.api.protocols.workspace.{WorkspaceContextPipeline, WorkspaceContextPipelineStep}
import com.helio.api.protocols.pipelines.PipelineLaneTreeNode
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, Output, PipelineId, PipelineRootId, PipelineStep, PipelineStepId}
import scala.concurrent.Future

private[workspace] trait WorkspaceContextPipelineOps { this: WorkspaceContextService =>

  /** Per-pipeline `analyze` fan-out (design.md D5 — parallel via
   *  `Future.traverse`, not batched; `analyze` is DB-cheap, no Spark job). An
   *  individual failure — either a `Left(ServiceError)` from `analyze` or an
   *  unexpected thrown exception — degrades ONLY this pipeline's entry to
   *  `steps: []` + `stepsError`, mirroring `context.ts`'s per-pipeline
   *  `try/catch`, never failing the whole assembly.
   *
   *  `private[services]` (not `private`) rather than fully private so
   *  `WorkspaceContextServiceSpec` can exercise the degrade path directly for
   *  a summary whose pipeline has since been deleted (tasks.md 4.5) — the
   *  race between `listSummaries` and a per-id `analyze` that this guards
   *  against isn't reproducible deterministically through `assemble` alone
   *  over a single real Postgres instance. */
  private[services] def buildPipeline(
      summary: PipelineSummaryResponse,
      user: AuthenticatedUser,
      // HEL-914 (production N+1 fix): the caller's SINGLE, request-wide batched fetch
      // (`assemble`'s `rootDataSources`/`rootIdOfStepAll`), sliced per-pipeline here via a plain
      // `Map` lookup -- never a second DB round trip. Default-empty `Map`s so
      // `Hel914Ac1EndToEndSpec`/other direct `buildPipeline` callers that predate this param keep
      // compiling and degrade to an empty lane tree for that pipeline, mirroring
      // `pipelineStepRepoOpt = None`'s existing degrade-to-`[]` convention just below.
      rootDataSourcesByPipeline: Map[PipelineId, Vector[(PipelineRootId, DataSourceId)]] = Map.empty,
      rootIdOfStepByPipeline: Map[PipelineId, Map[PipelineStepId, PipelineRootId]] = Map.empty,
      // HEL-914 follow-up (production N+1 fix): the caller's SINGLE, request-wide batched steps
      // fetch (`assemble`'s `stepsByPipeline`), sliced per-pipeline here -- never a second,
      // per-pipeline `listByPipelineInternal` round trip. Default-empty, same rationale as the two
      // `Map` params above.
      stepsByPipeline: Map[PipelineId, Vector[PipelineStep]] = Map.empty
  ): Future[WorkspaceContextPipeline] = {
    // HEL-904 task 3.12: a pipeline no longer mints exactly one DataType (task 3.5) -- it can
    // carry zero-to-many Outputs, potentially on different nodes. `outputId`/
    // `outputName` are legacy wire field NAMES this ticket does not rename (that's
    // section 5's schema-surface job); populated here with the pipeline's first Output by
    // `position` (an ACL-bypassing internal read -- `summary` itself already came from an
    // owner-scoped `listSummaries` call, so the pipeline's ownership is already established)
    // as the best-effort "representative" Output, matching the field's old one-per-pipeline
    // semantics as closely as the new many-Outputs-per-pipeline model allows. Empty strings
    // when the pipeline has no Output yet (unchanged from the prior placeholder).
    val outputsF = outputRepo.listByPipelineInternal(PipelineId(summary.id))
    val analyzeF = pipelineService.analyze(PipelineId(summary.id), user)
      .map {
        case Right(analyzed) => (analyzed.steps.map(toStepEntry), Option.empty[String])
        case Left(err)       => (Vector.empty[WorkspaceContextPipelineStep], Some(err.message))
      }
      .recover { case ex =>
        (Vector.empty[WorkspaceContextPipelineStep], Some(Option(ex.getMessage).getOrElse(ex.getClass.getName)))
      }
    // HEL-914 task 6.6 / performance fix (+ follow-up): degrades to `[]` on the SAME failure
    // basis as `steps`/`stepsError` above (never a second, independent failure mode) -- a
    // pipeline whose analyze failed reports no lane tree either, rather than a partial/stale one.
    // Combines the ALREADY-fetched `outputsF` with this pipeline's SLICE of THREE request-wide
    // batched fetches (`stepsByPipeline`, `rootDataSourcesByPipeline`, `rootIdOfStepByPipeline`)
    // via the pure `laneTreeFromRoots` -- never calling the ACL-checked `laneTree`, and never
    // re-fetching steps or root data per pipeline (`laneTreeGiven`'s own per-pipeline round
    // trips), which is exactly the 3-queries-per-pipeline cost this fix (across two commits)
    // removes.
    val laneTreeF = pipelineStepRepoOpt match {
      case None => Future.successful(Vector.empty[PipelineLaneTreeNode])
      case Some(_) =>
        val pid = PipelineId(summary.id)
        outputsF.map { outputs =>
          val steps             = stepsByPipeline.getOrElse(pid, Vector.empty)
          val rootDataSourceIds = rootDataSourcesByPipeline.getOrElse(pid, Vector.empty).map(_._1.value)
          val rootIdOfStep      = rootIdOfStepByPipeline.getOrElse(pid, Map.empty)
          pipelineService.laneTreeFromRoots(steps, outputs, rootDataSourceIds, rootIdOfStep)
        }.recover { case _ => Vector.empty[PipelineLaneTreeNode] }
    }
    for {
      outputs                    <- outputsF
      (steps, stepsError)        <- analyzeF
      laneTree                   <- laneTreeF
    } yield toPipelineEntry(summary, steps, stepsError, outputs.headOption, laneTree)
  }

  private def toStepEntry(s: AnalyzeStepResponse): WorkspaceContextPipelineStep =
    WorkspaceContextPipelineStep(
      position        = s.position,
      `type`          = s.`type`,
      outputColumns   = s.outputSchema.map(_.name),
      validationError = s.validationError
    )

  private def toPipelineEntry(
      summary: PipelineSummaryResponse,
      steps: Vector[WorkspaceContextPipelineStep],
      stepsError: Option[String],
      representativeOutput: Option[Output],
      laneTree: Vector[PipelineLaneTreeNode]
  ): WorkspaceContextPipeline =
    WorkspaceContextPipeline(
      id                   = summary.id,
      name                 = summary.name,
      roots                = summary.roots,
      outputId     = representativeOutput.map(_.id.value).getOrElse(""),
      outputName   = representativeOutput.map(_.name).getOrElse(""),
      lastRunStatus        = summary.lastRunStatus,
      lastRunAt            = summary.lastRunAt,
      lastRunRowCount      = summary.lastRunRowCount,
      lastRunTruncated     = summary.lastRunTruncated,
      tag                  = summary.tag,
      steps                = steps,
      stepsError           = stepsError,
      laneTree             = laneTree
    )
}
