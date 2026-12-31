# Changed files (against `3cdbbe15c`, main as merged)

## From the merge of main

- `PipelineRunSubscribers.scala` - the first-subscriber listener and the watched set, for the shared and the single stream
- `DashboardRunRouteGroup.scala` - the Output routes it builds (direct and joint read) get the schedule repository, so both carry `live`
- `features/panels/state/{outputLive,outputRefreshDelivered}.ts` - split out of `outputMetaCache.ts`, which the merge took past 400 lines
- migration renumbered to V179 (V178 is HEL-2276's)

## Left as it is

A card showing "Live" notices a schedule turned off elsewhere when the dashboard's change signals next arrive (every 2
minutes, or when the tab becomes visible): one extra Output metadata read per live Output that is on screen or still held
for a recently shown tab. A schedule turned **on**
elsewhere shows after the card's next mount, or for a mounted card once its pipeline has run and the held metadata is 60 s
old (HEL-2276 carries it over a run until then). A grantee's card follows the 15 s panel-status poll.

## Backend: claim, tick and live runs

- `resources/db/migration/V179__live_pipeline_schedules.sql` - columns, index, `live` trigger source
- `app/LiveScheduleActor.scala`, `LiveScheduleWake.scala`, `Main.scala` - the live scheduler and its wiring
- `services/pipelines/LiveScheduleEngine.scala`, `LiveSchedulePort.scala` - timers, places per owner and backend
- `services/pipelines/PipelineSchedulerService.scala`, `ScheduledRunFire.scala` - claim before submit, tick does not wait
- `services/pipelines/PipelineRunService.scala`, `PipelineRunExecutor.scala`, `PipelineRunUnrunnable.scala`, `TriggerSource.scala` - live runs, their bounds, row counts
- `infrastructure/persistence/pipelines/PipelineSchedule{Claim,Live,Write}Ops.scala`, `PipelineScheduleRepository.scala` - claim, live writes, field-wise upsert
- `infrastructure/persistence/pipelines/PipelineRun{Insert,Live}Ops.scala`, `PipelineRunRepository.scala`, `PipelineLiveFactsOps.scala`, `PipelineRepository.scala`, `README.md` - admission, retention, facts
- `domain/util/ScheduleCadence.scala`, `CronSchedule.scala` - what counts as live

## Backend: limits, slow-down, refusals and wire

- `domain/engine/LiveScheduleRules.scala`, `SizeRefusals.scala`, `EngineTreeWalkOps.scala`, `InProcessExecutionBackend.scala`, `InProcessPipelineEngine.scala`, `domain/model/AlertModels.scala`, `AssertionResult.scala` - rules and row counting
- `services/pipelines/LiveSchedule{Admission,Config,Enforcer,Facts,Guard}.scala`, `PipelineScheduleService.scala` - limits and slow-down
- `services/pipelines/PipelineRootWrites.scala`, `PipelineStepWrites.scala`, `PipelineStepWriteChecks.scala`, `PipelineService.scala`, `draft/DraftLiveAddition.scala`, `draft/DraftSaveService.scala`, `README.md`, `services/patchsets/PatchSet{ApplyResolvers,UndoConflictCheck,UndoLiveCheck,UndoService}.scala` - refusals on every write path
- `services/dashboards/DashboardPanelStatusService.scala`, `services/ServiceError.scala` - `live` for grantees, refusal codes
- `api/ApiRoutes*.scala`, `api/package.scala`, `api/protocols/**`, `api/routes/ServiceResponse.scala`, `api/routes/pipelines/{OutputRoutes,PipelineRunRegistry,PipelineScheduleRoutes}.scala` - wire fields, `live-limits`, watching
- `infrastructure/persistence/audit/AuditEventLabels.scala` - label for `pipeline.schedule.slow`

## Task group 5: write only changed rows, and watching by `runs/latest`

- `infrastructure/persistence/pipelines/NodeSnapshotOverwriteOps.scala` - the write (D14): queue, delete the surplus, update and insert per batch, raise the version only on a change; moved here from `NodeSnapshotRepository.scala`
- `infrastructure/persistence/pipelines/NodeSnapshotVersions.scala` - `queue`: the version row, `FOR UPDATE`
- `resources/db/migration/V179__live_pipeline_schedules.sql` - `fillfactor = 45` and `GRANT UPDATE` on `node_snapshots`
- `services/pipelines/PipelineRunQueries.scala`, `PipelineRunService.scala`, `api/ApiRoutesPipelineWiring.scala` - a read of the latest run counts as watching (D16)
- Specs: `NodeSnapshotBatchStatementSpec`, `LiveScheduleWatchSpec` (and `FireTimeRunConfigGateSupport`) gained cases

Three existing tests changed because equal rows are no longer rewritten:

- `NodeSnapshotVersionsSpec` "give them a new version every time, and roll it back with them" wrote the same rows twice. It is now
  "give them a new version when they change, keep it when they do not, and roll it back with them": the second new version comes
  from different rows, and the equal write is asserted to keep the version. One case added: a step node changed in place.
- `JointReadPriceApiSpec` "be raised by a run, and by the backfill of an Output added later" ran the same data again. It now
  changes a source row first. Cases added: an unchanged run keeps the version and still records itself; one changed row is
  answered by the joint read for a root and a step node.
- `OutputHistoryCostMeasurementSpec` compares statement counts with and without history; its two sides were no longer alike
  (only the first run of the node writes rows). The discarded warm-up run now always happens.

## Task group 6: at most 1 MB of saved rows per run (D17)

- `domain/engine/LiveScheduleRules.scala` - the limit and its words
- `services/pipelines/LiveScheduleFacts.scala`, `infrastructure/persistence/pipelines/PipelineLiveFactsOps.scala` - the bytes of the saved rows, read on the privileged pool, skipped when the row limit already refuses
- `helio-mcp/src/tools/scheduleTools.ts`, `.claude/skills/helio-api-contract/SKILL.md` - the limit in the tool description and the contract
- Specs: new `LiveScheduleDataLimitSpec`; `LiveScheduleSeeds` gained wide rows (with `dataset_schema`, or they would be saved empty)

## Third evaluation (evaluation-3.md)

No new text on screen in this round.

- `frontend/src/features/panels/ui/PanelLiveBadge.css` - under 360 px wide or 180 px high the dot sits in the card's
  padding and takes no width from the title; titles no longer break letter by letter
- `frontend/src/features/panels/hooks/{usePanelData,useRefreshQueue,useLasted,usePanelDataTypes}.ts`,
  `ui/{PanelCard,PanelCardBody,PanelCardHeader,PanelFullscreenOverlay}.tsx`, `ui/grid/{MobilePanelStack.tsx,
  story/StoryMemberBody.tsx,PanelGrid.cardChrome.css}` - a refresh nobody asked for shows no busy state (a spinner after
  1 s, buttons usable); a press during one is honoured
- `frontend/src/features/panels/state/{panelRowsWindow,panelPageThunk,panelsPageCases}.ts`, `types/panelFetchState.ts` -
  loaded rows (up to 1,000) survive a refresh, all from one saved table; "Load more" starts after the loaded rows
- `backend/.../NodeSnapshot{Repository,Versions}.scala`, `OutputRowReads.scala`, `PublicPanelRowsResolver.scala`,
  `OutputProtocol.scala`, the two rows response schemas, the API reference - both rows routes answer `version`
- `frontend/src/features/pipelines/ui/schedule/{LiveScheduleInfo,PipelineScheduleDialog}.tsx` - the slowed notice names
  the server's minimum
- `design.md` D10, D18 and Planner Notes; specs `live-pipeline-schedules`, `panel-run-refresh`, `output-routes-api`
- Tests: new `PanelCard.liveRefresh.test.tsx`; `OutputFilteredMetricRoutesSpec` (two exact key sets gained `version`);
  `PanelCard.loadMoreCarriesSortFilter.test.tsx` (expected offset 50 after 200 loaded rows, which repeated rows);
  `PipelineScheduleDialog.live.test.tsx`; `e2e/hel2034-panel-header-box.spec.ts` (narrow title)

## Last round (tasks group 7)

- `RunSucceededWritesChain.scala` - a live run writes no payload (D19); `NodePayloadHistoryWriteSpec`
- `HistoryPayloadsField.tsx`, `HistoryRows.tsx`, helio-mcp `outputsDocs.ts`, the API reference, spec delta
  `output-history-payloads-toggle` - the words
- `NodeSnapshotRepository.scala` - no `version` for a table without a version row; `PipelineScheduleLiveOps.scala` - the
  stamp locks schedules in id order (no test: a deadlock between two backends is not reproduced)
- `NodeSnapshotBatchStatementSpec` - a write of this release and one of the release before wait for each other (guard,
  red with `queue` removed: `red-run/d19-rollout-guard.txt`); `design.md` D14 and Risks
- `PublicRouteOwnerIdLeakApiSpec` - 398 lines, same assertions

## New texts on screen

`{...}` stands for a value. Every text this change adds, as written.

**Schedule dialog** (shown while the interval is in seconds, under 60)

- "Under 1 minute is a live schedule. The shortest interval is {5} seconds."
- "If nobody has had its dashboard open for 5 minutes, it slows to once a minute."
- "You have {left} of {max} live schedules left."
- "This schedule already counts as one of them. You have {left} of {max} live schedules left."
- "You have used all {max} of your live schedules. 1 minute or slower still works."
- "Your plan does not include live schedules (under 1 minute). 1 minute or slower works."
- "Your REST, SQL or Twitch provider's own request limits still apply."
- Field error: "The shortest interval is {5} seconds."

**Dialog notice on a slowed schedule**

- "Slowed to every 1m." followed by " It was every {former}."
- the reason (below)
- "To run it faster again, save an interval of {5} seconds or more." (when the former interval was too fast; the number
  is now the server's minimum)
- "To run it faster again, fix that, then save the interval you want." (otherwise)

**Schedule chip on the pipeline page**

- "Slowed" (marker); its tooltip is the reason
- chip tooltip: "{expression} · {state} · slowed: {reason}"
- accessible name: "Edit schedule, slowed" or "Edit schedule, paused, slowed"

**"Keep each run's rows" and the Output history** (D19)

- Help text of the switch, new second sentence: "Live runs are the exception: they keep only their numbers, not their rows."
- History, a live run's point: "Live runs keep only their numbers, not their rows." (in place of "Rows weren’t stored
  for this run — summary only.")
- History, comparing with a live run's point: "Row comparison unavailable — live runs keep only their numbers, not their
  rows."

**Badge and labels**

- Panel badge: "Live", tooltip "Live: refreshed every minute or faster"
- Run history and the home timeline, trigger of a run: "Live"
- Audit log action: "Slowed pipeline schedule to 1 minute"

**Reasons** (used in the refusal and the notice)

- "The pipeline saves {1.5} MB per run; a live schedule allows 1 MB. After reducing the rows or columns, run the pipeline once."
- "The pipeline held {n} rows; a live schedule allows 1000. After reducing the rows, run the pipeline once."
- "A source of the pipeline is too large to read. After reducing it, run the pipeline once."
- "The pipeline has {n} enabled steps; a live schedule allows 20."
- "An AI step ('{op}') cannot run on a live schedule."
- "A step that writes back to a source ('{op}') cannot run on a live schedule."
- "A content conversion step ('{op}') cannot run on a live schedule."
- "The step '{op}' cannot run on a live schedule."
- "A '{kind}' source cannot be read by a live schedule."

**Notices on schedules that broke an account limit**

- "This schedule was faster than the fastest allowed interval of 5 seconds, so it was set to 1 minute."
- "Your plan does not include live schedules, so this one was set to 1 minute."
- "Your plan allows {n} live schedules, so this one was set to 1 minute."
- A rule broken: "{reasons} The schedule was set to 1 minute."

**Refusals** (dialog, API, MCP)

- "The fastest interval is 5 seconds."
- "This pipeline cannot have a live schedule. {reasons} Use 1 minute or slower."
- "Live schedules (faster than once a minute) are not included in your plan. Schedules of 1 minute or slower are."
- "Your plan allows {max} live schedules and {used} are in use. Pause or slow one, or use 1 minute or slower."
- "This pipeline has a live schedule. {reasons} Slow the schedule to 1 minute or slower first."
- "This pipeline has a live schedule. {reasons} Ask the pipeline's owner to slow the schedule to 1 minute or slower first."
- Step count in that refusal: "The pipeline would have {n} enabled steps; a live schedule allows 20."

The helio-mcp tool descriptions also changed; they are read by agents, not shown on screen.

## Contracts and docs

- `schemas/**`, `shared-test-fixtures/{audit-sort/labels.json,pipeline-run/run-history-response.json}`
- `.claude/skills/helio-api-contract/SKILL.md`, `.claude/skills/helio-env-vars/SKILL.md`
- `helio-mcp/src/tools/scheduleTools.ts`, `helio-mcp/src/apiTypes/pipelines.ts`

## Frontend

- `features/pipelines/types/{pipelineSchedule,output,pipelineStepWire}.ts`, `utils/triggerSourceLabel.ts` - wire types, "Live" label
- `features/pipelines/services/{pipelineServiceAccess,pipelineService}.ts` - `live-limits`; schedule writes invalidate held Output metadata
- `features/pipelines/ui/schedule/{PipelineScheduleDialog,LiveScheduleInfo,CronScheduleField}.tsx`, `PipelineScheduleDialogShared.ts`, `PipelineScheduleDialog.css`, `ui/PipelineDetailDialogs.tsx` - minimum, limit text, unwatched line, provider hint, notice
- `features/pipelines/ui/spine/{SpineScheduleChip.tsx,PipelineSpineHeader.layout.css}`, `ui/RunHistoryModal.css` - "Slowed" marker, `live` run badge
- `features/panels/ui/{PanelLiveBadge.tsx,PanelLiveBadge.css,PanelCard.tsx,PanelCardHeader.tsx,grid/MobilePanelStack.tsx,grid/story/StoryPanelCard.tsx}`, `hooks/usePanelLive.ts` - the badge
- `features/panels/state/{outputMetaCache,panelStatusStore}.ts`, `features/dashboards/tabs/refreshChangeSignals.ts` - where `live` comes from and when it is re-read
- `features/audit/ui/actionLabels.ts`, `shared/session/sessionModuleStateAllowlistApp.ts`

## Tests

- Backend specs and support under `backend/src/test/scala/com/helio/` (`git diff --name-only 43f1d4a9e -- backend/src/test`)
- `frontend/src/features/panels/ui/PanelLiveBadge.css` (skeptic-final-3 note 1) - in a grouped card's member row on a phone, the badge stays at the start instead of the middle of the row
- Frontend: `PanelLiveBadge.test.tsx`, `PipelineScheduleDialog.live.test.tsx`, and cases added to `SpineScheduleChip`, `pipelineService`, `runHistory.contract`, `PanelCard.sharedBadge`, `MobilePanelStack.provenance`, `StoryPanelCard.roles` and `refreshChangeSignals` tests
- `helio-mcp/src/tools/scheduleTools.test.ts`

## Every file outside the change folder

Listed from `git diff --name-only` against main, so the list is complete.
- `e2e/hel1822-auto-run-trigger-badge.spec.ts` - the shared fixture now holds a `live` run: the badge count is the fixture's length, and the `Live` badge is held to the auto-run floors
- `frontend/src/features/pipelines/ui/RunHistoryModal.css` - the `Live` trigger badge had no fill (1.0 against its row); it now takes the success tint
- `scripts/check-node-root-encoding.mjs` - stale exemption for the old write's `(None, None)` delete removed (D14 moved the write; `nodeFilterFragment`'s entry covers it)
- `scripts/check-node-root-encoding.selftest.mjs` - 5 entries; the line-shift and arm cases now anchor on `nodeFilterFragment`

- `.claude/skills/helio-api-contract/SKILL.md`
- `.claude/skills/helio-env-vars/SKILL.md`
- `backend/src/main/resources/db/migration/V179__live_pipeline_schedules.sql`
- `backend/src/main/scala/com/helio/api/ApiRoutes.scala`
- `backend/src/main/scala/com/helio/api/ApiRoutesPipelineWiring.scala`
- `backend/src/main/scala/com/helio/api/ApiRoutesServiceWiring.scala`
- `backend/src/main/scala/com/helio/api/package.scala`
- `backend/src/main/scala/com/helio/api/protocols/ResourceProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/dashboards/DashboardPanelStatusProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/pipelines/LiveScheduleLimitsResponse.scala`
- `backend/src/main/scala/com/helio/api/protocols/pipelines/OutputProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineScheduleProtocol.scala`
- `backend/src/main/scala/com/helio/api/routes/ServiceResponse.scala`
- `backend/src/main/scala/com/helio/api/routes/dashboards/PublicPanelRowsResolver.scala`
- `backend/src/main/scala/com/helio/api/routes/pipelines/DashboardRunRouteGroup.scala`
- `backend/src/main/scala/com/helio/api/routes/pipelines/OutputRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/pipelines/PipelineRunRegistry.scala`
- `backend/src/main/scala/com/helio/api/routes/pipelines/PipelineRunSubscribers.scala`
- `backend/src/main/scala/com/helio/api/routes/pipelines/PipelineScheduleRoutes.scala`
- `backend/src/main/scala/com/helio/app/LiveScheduleActor.scala`
- `backend/src/main/scala/com/helio/app/LiveScheduleWake.scala`
- `backend/src/main/scala/com/helio/app/Main.scala`
- `backend/src/main/scala/com/helio/domain/engine/EngineTreeWalkOps.scala`
- `backend/src/main/scala/com/helio/domain/engine/InProcessExecutionBackend.scala`
- `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala`
- `backend/src/main/scala/com/helio/domain/engine/LiveScheduleRules.scala`
- `backend/src/main/scala/com/helio/domain/engine/SizeRefusals.scala`
- `backend/src/main/scala/com/helio/domain/model/AlertModels.scala`
- `backend/src/main/scala/com/helio/domain/model/AssertionResult.scala`
- `backend/src/main/scala/com/helio/domain/util/CronSchedule.scala`
- `backend/src/main/scala/com/helio/domain/util/ScheduleCadence.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/audit/AuditEventLabels.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotOverwriteOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotVersions.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineLiveFactsOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineRunInsertOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineRunLiveOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineRunRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineScheduleClaimOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineScheduleLiveOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineScheduleRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineScheduleWriteOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/README.md`
- `backend/src/main/scala/com/helio/services/ServiceError.scala`
- `backend/src/main/scala/com/helio/services/dashboards/DashboardPanelStatusService.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetApplyResolvers.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetUndoConflictCheck.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetUndoLiveCheck.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetUndoService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/LiveScheduleAdmission.scala`
- `backend/src/main/scala/com/helio/services/pipelines/LiveScheduleConfig.scala`
- `backend/src/main/scala/com/helio/services/pipelines/LiveScheduleEnforcer.scala`
- `backend/src/main/scala/com/helio/services/pipelines/LiveScheduleEngine.scala`
- `backend/src/main/scala/com/helio/services/pipelines/LiveScheduleFacts.scala`
- `backend/src/main/scala/com/helio/services/pipelines/LiveScheduleGuard.scala`
- `backend/src/main/scala/com/helio/services/pipelines/LiveSchedulePort.scala`
- `backend/src/main/scala/com/helio/services/pipelines/OutputRowReads.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRootWrites.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunExecutor.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunQueries.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunUnrunnable.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineScheduleService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineSchedulerService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineStepWriteChecks.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineStepWrites.scala`
- `backend/src/main/scala/com/helio/services/pipelines/README.md`
- `backend/src/main/scala/com/helio/services/pipelines/RunSucceededWritesChain.scala`
- `backend/src/main/scala/com/helio/services/pipelines/ScheduledRunFire.scala`
- `backend/src/main/scala/com/helio/services/pipelines/TriggerSource.scala`
- `backend/src/main/scala/com/helio/services/pipelines/draft/DraftLiveAddition.scala`
- `backend/src/main/scala/com/helio/services/pipelines/draft/DraftSaveService.scala`
- `backend/src/test/scala/com/helio/api/JointReadPriceApiSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/dashboards/DashboardPanelStatusRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/dashboards/PublicRouteOwnerIdLeakApiSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsReadMessageSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/patchsets/LiveScheduleRefusalSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/patchsets/PatchSetRoutesFixture.scala`
- `backend/src/test/scala/com/helio/api/routes/patchsets/PatchSetStaleWidenedFingerprintRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/OutputFilteredMetricRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineRunHistorySchemaSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineScheduleLiveRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineScheduleRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineScheduleSharedListBypassRlsSpec.scala`
- `backend/src/test/scala/com/helio/domain/engine/LiveScheduleRulesSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotBatchStatementSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotVersionsSpec.scala`
- `backend/src/test/scala/com/helio/services/insights/InsightRenderGuardsSpec.scala`
- `backend/src/test/scala/com/helio/services/panels/FormSubmitEditorRlsSpec.scala`
- `backend/src/test/scala/com/helio/services/patchsets/PatchSetUndoLaterAlertRulesSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/AutoRunDebounceWriterAttributionSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/AutoRunGuardBurstProofSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/AutoRunGuardNoRetryStormSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/AutoRunTwoInstanceDeadlineSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/DatasetWriteAutoRunCoalescingSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/DatasetWriteAutoRunDroppedFireSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/DatasetWriteAutoRunEndToEndSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/FireTimeRunConfigGateSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/FireTimeRunConfigGateSupport.scala`
- `backend/src/test/scala/com/helio/services/pipelines/LiveRunReaperSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/LiveScheduleDataLimitSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/LiveScheduleEngineSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/LiveScheduleRunSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/LiveScheduleSlowSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/LiveScheduleWatchSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/NodePayloadHistoryWriteSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/OrphanedRunReaperSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/OutputHistoryCostMeasurementSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineRunServiceUpsertSourceRlsSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineScheduleServiceSupport.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineSchedulerClaimSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineSchedulerIdleStatementsSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineSchedulerServiceDetachedRetentionSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineSchedulerServiceMaintenanceHooksSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineSchedulerServiceSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/PipelineSchedulerTickSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/RunCancelsPendingAutoRunSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/WebhookDeliveryArmingSpec.scala`
- `backend/src/test/scala/com/helio/services/sources/BigQueryFlagRunSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/BilledReadsFixture.scala`
- `backend/src/test/scala/com/helio/testsupport/LiveScheduleSeeds.scala`
- `backend/src/test/scala/com/helio/testsupport/LiveScheduleServices.scala`
- `backend/src/test/scala/com/helio/testsupport/Rendezvous.scala`
- `backend/src/test/scala/com/helio/testsupport/SimulatedAutoRunInstance.scala`
- `e2e/hel2034-panel-header-box.spec.ts`
- `e2e/support/hel2034-spacing.ts`
- `frontend/src/features/audit/ui/actionLabels.ts`
- `frontend/src/features/dashboards/services/publicDashboardService.ts`
- `frontend/src/features/dashboards/tabs/refreshChangeSignals.test.ts`
- `frontend/src/features/dashboards/tabs/refreshChangeSignals.ts`
- `frontend/src/features/panels/hooks/useLasted.ts`
- `frontend/src/features/panels/hooks/usePanelData.ts`
- `frontend/src/features/panels/hooks/usePanelDataTypes.ts`
- `frontend/src/features/panels/hooks/usePanelLive.ts`
- `frontend/src/features/panels/hooks/useRefreshQueue.ts`
- `frontend/src/features/panels/state/outputLive.ts`
- `frontend/src/features/panels/state/outputMetaCache.ts`
- `frontend/src/features/panels/state/outputRefreshDelivered.ts`
- `frontend/src/features/panels/state/panelPageThunk.ts`
- `frontend/src/features/panels/state/panelRowsWindow.ts`
- `frontend/src/features/panels/state/panelStatusStore.ts`
- `frontend/src/features/panels/state/panelsPageCases.ts`
- `frontend/src/features/panels/types/panelFetchState.ts`
- `frontend/src/features/panels/ui/PanelCard.liveRefresh.test.tsx`
- `frontend/src/features/panels/ui/PanelCard.loadMoreCarriesSortFilter.test.tsx`
- `frontend/src/features/panels/ui/PanelCard.sharedBadge.test.tsx`
- `frontend/src/features/panels/ui/PanelCard.tsx`
- `frontend/src/features/panels/ui/PanelCardBody.tsx`
- `frontend/src/features/panels/ui/PanelCardHeader.tsx`
- `frontend/src/features/panels/ui/PanelFullscreenOverlay.tsx`
- `frontend/src/features/panels/ui/PanelLiveBadge.css`
- `frontend/src/features/panels/ui/PanelLiveBadge.test.tsx`
- `frontend/src/features/panels/ui/PanelLiveBadge.tsx`
- `frontend/src/features/panels/ui/grid/MobilePanelStack.provenance.test.tsx`
- `frontend/src/features/panels/ui/grid/MobilePanelStack.tsx`
- `frontend/src/features/panels/ui/grid/PanelGrid.cardChrome.css`
- `frontend/src/features/panels/ui/grid/story/StoryMemberBody.tsx`
- `frontend/src/features/panels/ui/grid/story/StoryPanelCard.roles.test.tsx`
- `frontend/src/features/panels/ui/grid/story/StoryPanelCard.tsx`
- `frontend/src/features/pipelines/services/outputService.ts`
- `frontend/src/features/pipelines/services/pipelineService.test.ts`
- `frontend/src/features/pipelines/services/pipelineService.ts`
- `frontend/src/features/pipelines/services/pipelineServiceAccess.ts`
- `frontend/src/features/pipelines/services/runHistory.contract.test.ts`
- `frontend/src/features/pipelines/types/output.ts`
- `frontend/src/features/pipelines/types/pipelineSchedule.ts`
- `frontend/src/features/pipelines/types/pipelineStepWire.ts`
- `frontend/src/features/pipelines/ui/PipelineDetailDialogs.tsx`
- `frontend/src/features/pipelines/ui/RunHistoryModal.css`
- `frontend/src/features/pipelines/ui/outputEditor/HistoryPayloadsField.tsx`
- `frontend/src/features/pipelines/ui/outputEditor/OutputEditorSheet.history.test.tsx`
- `frontend/src/features/pipelines/ui/outputEditor/__snapshots__/OutputEditorSheet.openingState.test.tsx.snap`
- `frontend/src/features/pipelines/ui/outputHistory/HistoryRows.tsx`
- `frontend/src/features/pipelines/ui/outputHistory/OutputHistoryModal.test.tsx`
- `frontend/src/features/pipelines/ui/schedule/CronScheduleField.tsx`
- `frontend/src/features/pipelines/ui/schedule/LiveScheduleInfo.tsx`
- `frontend/src/features/pipelines/ui/schedule/PipelineScheduleDialog.css`
- `frontend/src/features/pipelines/ui/schedule/PipelineScheduleDialog.live.test.tsx`
- `frontend/src/features/pipelines/ui/schedule/PipelineScheduleDialog.tsx`
- `frontend/src/features/pipelines/ui/schedule/PipelineScheduleDialogShared.ts`
- `frontend/src/features/pipelines/ui/spine/PipelineSpineHeader.layout.css`
- `frontend/src/features/pipelines/ui/spine/SpineScheduleChip.test.tsx`
- `frontend/src/features/pipelines/ui/spine/SpineScheduleChip.tsx`
- `frontend/src/features/pipelines/utils/triggerSourceLabel.ts`
- `frontend/src/shared/session/sessionModuleStateAllowlistApp.ts`
- `helio-mcp/src/apiTypes/pipelines.ts`
- `helio-mcp/src/tools/outputsDocs.ts`
- `helio-mcp/src/tools/scheduleTools.test.ts`
- `helio-mcp/src/tools/scheduleTools.ts`
- `schemas/dashboards/dashboard-panel-status-item.schema.json`
- `schemas/dashboards/public-panel-rows-response.schema.json`
- `schemas/outputs/output-rows-response.schema.json`
- `schemas/outputs/output.schema.json`
- `schemas/pipelines/live-schedule-limits.schema.json`
- `schemas/pipelines/pipeline-run-record.schema.json`
- `schemas/pipelines/pipeline-schedule.schema.json`
- `schemas/shared/live-schedule-refusal-response.schema.json`
- `shared-test-fixtures/audit-sort/labels.json`
- `shared-test-fixtures/pipeline-run/run-history-response.json`
