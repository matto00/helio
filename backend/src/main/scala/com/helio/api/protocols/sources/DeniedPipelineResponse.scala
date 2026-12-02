package com.helio.api.protocols.sources

import com.helio.api.protocols.pipelines.CostReasonResponse
import com.helio.services.pipelines.EvaluatedPipeline

/** HEL-1096 (design.md D1): one downstream pipeline this write denied auto-run for, that the
 *  writing user has at least a viewer grant on -- an invisible denial never reaches this type at
 *  all (`AutoRunTriggerService.handleDenied` drops it before it's returned). `reasons` reuses the
 *  SAME `CostReasonResponse` wire shape `costVerdict.reasons` already carries on the analyze
 *  response (`pipeline-analyze-api`), so the frontend's deny-copy mapping (design.md D6) has one
 *  shape to key off regardless of which surface it's rendering. `canRun` mirrors
 *  `POST /api/pipelines/:id/run`'s own owner-or-editor-grantee check. */
final case class DeniedPipelineResponse(
    pipelineId: String,
    name: String,
    reasons: Vector[CostReasonResponse],
    canRun: Boolean
)

object DeniedPipelineResponse {
  def fromDomain(d: EvaluatedPipeline.Denied): DeniedPipelineResponse =
    DeniedPipelineResponse(
      pipelineId = d.pipelineId.value,
      name       = d.name,
      reasons    = d.reasons.map(r => CostReasonResponse(r.code, r.detail, r.stepId)),
      canRun     = d.canRun
    )
}
