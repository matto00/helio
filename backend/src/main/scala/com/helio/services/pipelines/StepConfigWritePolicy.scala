package com.helio.services.pipelines

import com.helio.domain.model.PipelineStep

/** HEL-1766 D3: how a step write judges the config it carries. `ClientWrite` is the only policy reachable from a route or
 *  body: the full strict check, `PipelineStep.rawConfigProblem` (`validateRawConfig` then the write-only
 *  `writeConfigProblem`). `RestorePriorStored` is internal to patch-set undo, patch-set apply rollback and draft-save undo,
 *  which write back a config that was previously stored (possibly one the write-only check would now refuse, e.g. a `filter`
 *  with the unknown operator `neq`) and must not refuse it. It still runs `validateRawConfig` (what analyze and the run gate
 *  also read), so a config they already refuse is still refused, unchanged. Defaulted to `ClientWrite` at every hop, like
 *  `LayoutWritePolicy`, so no route call site changes. */
sealed trait StepConfigWritePolicy
object StepConfigWritePolicy {
  case object ClientWrite                         extends StepConfigWritePolicy
  private[services] case object RestorePriorStored extends StepConfigWritePolicy

  /** The problem `policy` finds with `raw` as a `kind` step config, or `None` to accept it. */
  def problem(policy: StepConfigWritePolicy, kind: String, raw: String): Option[String] = policy match {
    case ClientWrite        => PipelineStep.rawConfigProblem(kind, raw)
    case RestorePriorStored => PipelineStep.companionFor(kind).toOption.flatMap(_.validateRawConfig(raw))
  }
}
