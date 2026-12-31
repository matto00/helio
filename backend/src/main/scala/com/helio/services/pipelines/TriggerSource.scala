package com.helio.services.pipelines

/** The `pipeline_runs.trigger_source` literals (HEL-417). Modeled as a
 *  plain-`String` constants holder rather than a sealed domain type — mirrors
 *  the existing bare-`String` convention `PipelineRunRow`/`PipelineRunRecord`
 *  already use for `status` (see design.md Decision 1).
 *
 *  HEL-1093: `AutoRun` is set by `PipelineSchedulerService.tick`'s claim-and-fire pass when
 *  firing a debounced dataset-write auto-run (design.md Decision 3) — V110 widens the
 *  `pipeline_runs_trigger_source_check` CHECK constraint to admit it.
 *
 *  HEL-2258: `Live` is a run started by a live schedule (V179). It is outside the owner's run budget, concurrency cap and
 *  run audit, and has bounds and retention of its own. */
object TriggerSource {
  val Manual: String    = "manual"
  val Scheduled: String = "scheduled"
  val External: String  = "external"
  val AutoRun: String   = "auto-run"
  val Live: String      = "live"
}
