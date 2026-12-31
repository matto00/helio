package com.helio.services.pipelines.draft

import com.helio.domain.engine.PipelineAnalyzeService
import com.helio.infrastructure.persistence.pipelines.DefinitionRows
import com.helio.services.pipelines.LiveAddition

/** HEL-2258 D9: what a draft save adds compared with the stored definition -- steps it creates or switches on, second-input
 *  sources an enabled step newly reads, and roots. */
private[draft] object DraftLiveAddition {

  def apply(stored: DefinitionRows, plan: DraftPlan): LiveAddition = {
    val enabledBefore = stored.steps.filter(_.enabled).map(s => s.id -> s).toMap
    val enabledAfter  = plan.finalSteps.filter(_.enabled)
    val added         = enabledAfter.filterNot(w => enabledBefore.contains(w.id))
    val sources = enabledAfter.flatMap { w =>
      val before = enabledBefore.get(w.id).flatMap(s => PipelineAnalyzeService.secondarySourceIdOf(s.op, s.config))
      PipelineAnalyzeService.secondarySourceIdOf(w.op, w.config).filterNot(before.contains)
    }
    LiveAddition(
      stepOps = added.map(_.op),
      stepSourceIds = sources,
      rootSourceIds = plan.rootPlan.creates.map(_.sourceId),
      addedSteps = enabledAfter.size - enabledBefore.size
    )
  }
}
