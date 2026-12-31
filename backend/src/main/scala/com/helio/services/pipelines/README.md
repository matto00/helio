# Services — Pipelines

Pipeline CRUD, run execution/scheduling, shape application, and the Output family (a pipeline's panel-bindable, per-node projections, HEL-904).

This list is a snapshot of the directory at HEL-1451, not a completeness claim; re-derive it with:

```
ls backend/src/main/scala/com/helio/services/pipelines/*.scala | xargs -n1 basename | sed 's/\.scala$//'
```

Visibility notes use each file's top-level declaration: `private[pipelines]` means package-private to this directory; a file with no qualifier is public. A file marked `private[services]` is reachable from every `com.helio.services` subpackage.

Holds, grouped by concern:

- Pipeline CRUD, authoring and catalogs: `PipelineService` (the entry point; its collaborators `PipelineServiceSupport`, `PipelineCreateWrites`, `PipelineCreateTransaction`, `PipelineRootWrites`, `PipelineAnalyzeReads`, `PipelineNodeReads`, `PipelineProposalAnalyze`, `PipelineStepCreate` and `PipelineStepWrites` are `private[pipelines]`), plus `PipelineCreatePreflight` (`private[services]`), `StepPlacement`, `UpsertTargetAnalysis` and `InlineSourceCompensation` (all `private[pipelines]`), `StepReferenceChecks` (a `private[pipelines]` class plus a public companion object whose `private[services]` `secondarySourceOwnershipF` is shared with `patchsets`), and `PipelineProposalService`, `PipelineShapeService`, `PipelineStepCatalogService`.
- Run execution: `PipelineRunService` (the entry point; its collaborators `PipelineRunSupport`, `PipelineRunTerminalWrites`, `PipelineRunSucceededWrites`, `PipelineRunExecutor`, `PipelineRunBackfill`, `PipelineRunPreview`, `PipelineRunQueries` and `PipelineTruncationNotice` are `private[pipelines]`), plus `PipelineRunDeletedRecovery` (`private[pipelines]`), `PipelineRunGuardConfig`, `RunConfigGate` and `LiveRunTracker`.
- Billed sources (HEL-2288): `BilledNodeReads`, the one rule for what a node reads and whether a read of it is billed (previews, backfill, sample, cost verdict and `billedSourceIds`).
- Scheduling, auto-run, heartbeat and reaping: `PipelineSchedulerService`, `PipelineScheduleService`, `AutoRunTriggerService`, `PipelineCostInputGathering` (shared with `PipelineService.analyze`), `PipelineAutoRunDebounceFirer` (`private[pipelines]`), `WebhookDeliveryArming` (a webhook delivery's auto-runs and the tick's re-arm), `RunHeartbeatService`, `OrphanedRunReaper` (`private[pipelines]`).
- Live schedules (HEL-2258): `LiveScheduleEngine` (due times and places, no timer of its own; `app/LiveScheduleActor` drives it), `LiveSchedulePort`, `LiveScheduleConfig`, `ScheduledRunFire` (runs a claimed occurrence), `PipelineRunUnrunnable` (both `private[pipelines]`) and `TriggerSource`. The limits: `LiveScheduleFacts` (what the rules read), `LiveScheduleAdmission` (the write of a live schedule), `LiveScheduleEnforcer` (`private[pipelines]`, sets a broken one to 1 minute) and `LiveScheduleGuard` (refuses definition changes).
- Output family: `OutputService`, `OutputHistoryService`, `OutputHistoryRetentionService`, `OutputHistoryRetentionConfig`, `OutputConfigValidation`, `OutputFieldMappingCheck`, `OutputControlEligibility`, `OutputFilterCapability`, `OutputFilteredMetric`, `OutputFormatVocabulary`, `OutputRowsQuery`, `LegacyOutputConfigKeys`, `LegacyOutputFormat`, `ProvenanceService`, and the `private[pipelines]` splits of `OutputService`: `OutputRowReads` (materialized-row reads) and `OutputRootResolution` (create-time root anchoring).
- Live draft preview (HEL-1630): the `draftpreview/` subpackage evaluates an unsaved draft over client-supplied frames and streams NDJSON (`DraftPreviewService`, the pure `DraftPreviewPlanner`, the strict `DraftPreviewRequestDecoder`, `DraftPreviewGate`, `DraftPreviewConfig`); it never reads a data source or calls a model.

Does NOT hold: business logic for other domains, or persistence
(`infrastructure/persistence/pipelines/`) — this directory's files call
repositories, never `db.run` directly (CONTRIBUTING.md). `private[services]`
members here stay reachable from every other domain subpackage (no
encapsulation implied by the split).

- Proposal/patch-set authoring support (HEL-1639): `ProposalStepRules` (the config keys an authored step must carry, shared with the assistant's tool schemas) and `OutputReadAccess` (which pipeline an Output is on, if the caller can read it) and `PipelineNodeSchemas` (the schema a saved node projects, owner's view, for an Output create's `fieldMapping` check).
