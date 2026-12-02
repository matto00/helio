package com.helio.services.patchsets

import com.helio.domain.model._
import com.helio.domain.steps.{FilterCondition, FilterConfig, FilterStep}

/** HEL-1766: seeds a STORED filter step the write surfaces now reject (an unknown operator), straight through the
 *  repository, exactly as prod rows written before the rejection exist. Never goes through a write check. */
trait LegacyFilterSeed { self: PatchSetUndoServiceFixture =>

  protected def seedLegacyFilter(pipelineId: PipelineId, owner: AuthenticatedUser, operator: String = "neq"): PipelineStep =
    await(pipelineStepRepo.insertInternal(
      pipelineId, "filter", FilterConfig("AND", Vector(FilterCondition("value", operator, Some("1")))),
      explicitRootId = None, actingUserId = owner.id.value
    ))

  protected def storedFilterOperators(id: String): Vector[String] =
    await(pipelineStepRepo.findByIdInternal(PipelineStepId(id))).collect { case f: FilterStep => f.config.conditions.map(_.operator) }.getOrElse(Vector.empty)
}
