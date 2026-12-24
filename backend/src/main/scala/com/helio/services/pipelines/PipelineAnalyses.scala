package com.helio.services.pipelines

import com.helio.api.protocols.pipelines.{AnalyzeStepResponse, AnalyzeWarningResponse, CostVerdictResponse, OutputAnalyzeResponse}
import com.helio.domain.engine.PipelineAnalyzeService.AnalyzedStep
import com.helio.domain.engine.SchemaField
import com.helio.domain.model.{DataSourceId, PipelineId, PipelineRootId, PipelineStep, PipelineStepId, SchemaDrift}

/** HEL-2239 D4: what the analysis reads answer with, before it is a wire response. Every column list is the vector the walk already holds: a route writes
 *  each one straight from it (`AnalysisShells`), so no per-column response object, JSON tree or String of a list is ever built.
 *
 *  `describe` is the step's response shape (kind, config, `validationError`), the one mapping every analysis uses. */
final case class RootSchema(rootId: String, dataSourceName: String, columns: Vector[SchemaField])

/** `GET /api/pipelines/:id/analyze`. */
final case class PipelineAnalysis(
    id: String,
    name: String,
    roots: Vector[RootSchema],
    steps: Vector[AnalyzedStep],
    drift: Option[SchemaDrift],
    costVerdict: CostVerdictResponse,
    warnings: Vector[AnalyzeWarningResponse],
    callerRole: String,
    describe: AnalyzedStep => AnalyzeStepResponse
)

/** `POST /api/pipelines/analyze-proposal`. */
final case class ProposalAnalysis(
    roots: Vector[RootSchema],
    steps: Vector[AnalyzedStep],
    outputs: Vector[OutputAnalyzeResponse],
    warnings: Vector[AnalyzeWarningResponse],
    describe: AnalyzedStep => AnalyzeStepResponse
)

/** One item of `GET /api/pipelines/context-analyze`. */
final case class ContextPipelineAnalysis(
    id: String,
    steps: Vector[AnalyzedStep],
    warnings: Vector[AnalyzeWarningResponse],
    describe: AnalyzedStep => AnalyzeStepResponse
)

/** The schema at one node, for the capabilities read. */
final case class NodeSchema(stepId: Option[PipelineStepId], columns: Vector[SchemaField])

/** The steps, step roots and roots of some pipelines, as a caller that has already read them in one batch each hands them on. */
final case class PipelineGraphs(
    steps: Map[PipelineId, Vector[PipelineStep]],
    rootIds: Map[PipelineId, Map[PipelineStepId, PipelineRootId]],
    roots: Map[PipelineId, Vector[(PipelineRootId, DataSourceId)]]
)

/** One enabled step as the workspace context and the assistant's pipeline detail list it. */
final case class ContextStep(id: String, position: Int, op: String, outputColumns: Vector[SchemaField], validationError: Option[String])

/** A pipeline's steps for those two readers. With `stepsError` the columns are not listed: the steps are either left out (nothing could be read) or
 *  carry no output columns (too many to list, [[ContextSteps.TooWideMessage]]). */
final case class ContextSteps(steps: Vector[ContextStep], stepsError: Option[String])

object ContextSteps {

  /** A pipeline whose steps together list more columns than this is not listed: the whole workspace context's budget is 200,000 characters. */
  val MaxListedColumns: Long = 20000L

  val TooWideMessage: String = "This pipeline's steps have too many columns to list here."
}
