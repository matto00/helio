package com.helio.testsupport

import com.helio.api.protocols.pipelines.{PipelineAnalyzeProposalResponse, PipelineAnalyzeResponse, RootSourceSchemaResponse, SchemaFieldResponse, SourceSchemaDriftResponse, TypeChangedColumnResponse}
import com.helio.domain.engine.SchemaField
import com.helio.services.pipelines.{PipelineAnalysis, ProposalAnalysis, RootSchema}

/** HEL-2239: the analysis services answer with the vectors a route writes its body from. A spec that asserts on the response as a value builds it here,
 *  the whole lists included, which is what the route's writer must equal byte for byte. */
object AnalysisResponses {

  private def fields(columns: Vector[SchemaField]): Vector[SchemaFieldResponse] = columns.map(f => SchemaFieldResponse(f.name, f.`type`))

  private def roots(rs: Vector[RootSchema]): Vector[RootSourceSchemaResponse] =
    rs.map(r => RootSourceSchemaResponse(r.rootId, r.dataSourceName, fields(r.columns)))

  def full(a: PipelineAnalysis): PipelineAnalyzeResponse =
    PipelineAnalyzeResponse(
      id            = a.id,
      name          = a.name,
      sourceSchemas = roots(a.roots),
      steps         = a.steps.map(a.describe),
      sourceSchemaDrift = a.drift.map(d =>
        SourceSchemaDriftResponse(
          fields(d.addedColumns),
          fields(d.removedColumns),
          d.typeChangedColumns.map(c => TypeChangedColumnResponse(c.name, previousType = c.previousType, currentType = c.currentType))
        )
      ),
      costVerdict = a.costVerdict,
      warnings    = a.warnings,
      callerRole  = a.callerRole
    )

  def proposal(a: ProposalAnalysis): PipelineAnalyzeProposalResponse =
    PipelineAnalyzeProposalResponse(sourceSchemas = roots(a.roots), steps = a.steps.map(a.describe), outputs = a.outputs, warnings = a.warnings)
}
