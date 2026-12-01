## Files modified (canonical, one path per bullet)

- `backend/src/main/resources/db/migration/V151__data_source_paging_warning.sql`
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProtocol.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceProtocol.scala`
- `backend/src/main/scala/com/helio/domain/connectors/ConnectorDriver.scala`
- `backend/src/main/scala/com/helio/domain/connectors/PagingEarlyStop.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestApiConnectorDriver.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestPagedFetch.scala`
- `backend/src/main/scala/com/helio/domain/connectors/RestPagination.scala`
- `backend/src/main/scala/com/helio/domain/engine/InProcessExecutionBackend.scala`
- `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala`
- `backend/src/main/scala/com/helio/domain/model/AssertionResult.scala`
- `backend/src/main/scala/com/helio/domain/model/DataSource.scala`
- `backend/src/main/scala/com/helio/domain/model/PagingSink.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunExecutor.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunQueries.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunSucceededWrites.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunSupport.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunTerminalWrites.scala`
- `backend/src/test/scala/com/helio/api/protocols/PagingSeamSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/RestApiConnectorDriverPaginationSpec.scala`
- `backend/src/test/scala/com/helio/domain/connectors/RestPagingEarlyStopSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/DatasetRowsReaderBehaviorPreservingSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/ResourceTagMigrationSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/RestPagingEarlyStopRunSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/RestPagingPreviewSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/RestPagingWarningSpec.scala`
- `backend/src/test/scala/com/helio/testsupport/PagingRunHarness.scala`
- `backend/src/test/scala/com/helio/testsupport/RunBackendFixture.scala`
- `frontend/src/features/pipelines/types/pipelineStep.ts`
- `frontend/src/features/pipelines/ui/RunHistory.pagingStops.test.tsx`
- `frontend/src/features/pipelines/ui/RunHistoryModal.css`
- `frontend/src/features/pipelines/ui/RunHistoryModal.tsx`
- `frontend/src/features/pipelines/ui/TruncatedRowCountBadge.tsx`
- `frontend/src/features/sources/types/dataSource.ts`
- `frontend/src/features/sources/ui/SourceDetailPanel.css`
- `frontend/src/features/sources/ui/SourceDetailPanel.tsx`
- `frontend/src/features/sources/ui/SourceListTable.tsx`
- `frontend/src/features/sources/ui/SourcePagingWarning.test.tsx`
- `schemas/pipelines/pipeline-run-record.schema.json`
- `schemas/sources/data-source.schema.json`
- `shared-test-fixtures/paging/run-history-clamped.json`
- `shared-test-fixtures/paging/run-history-clean.json`
- `shared-test-fixtures/paging/run-history-path-missing.json`
- `shared-test-fixtures/paging/source-list-clean.json`
- `shared-test-fixtures/paging/source-list-warning.json`
- `shared-test-fixtures/pipeline-run/run-history-response.json`

## Notes (executor's original declaration)

* `backend/src/main/resources/db/migration/V151__data_source_paging_warning.sql` — `data_sources.paging_warning` (facts only) and `paging_observed_at`
* `backend/src/main/scala/com/helio/domain/connectors/PagingEarlyStop.scala` — new: the early-stop facts, the one message composer, `PagingCheck` (Clean/Stopped/Inconclusive)
* `backend/src/main/scala/com/helio/domain/connectors/RestPagination.scala` — pure helpers: `lookupPath`, `signalsMorePages`, `probeUri`, `pathEarlyStop`, `clampStop`
* `backend/src/main/scala/com/helio/domain/connectors/RestPagedFetch.scala` — page-one early-stop check, the advisory deadline-bounded probe, `PagedRows.check`
* `backend/src/main/scala/com/helio/domain/connectors/ConnectorDriver.scala`, `RestApiConnectorDriver.scala` — `FetchOutcome.pagingCheck` (REST sets it; no `pagination` is Clean)
* `backend/src/main/scala/com/helio/domain/model/PagingSink.scala` — new: observation sink, run-record fact, stored warning
* `backend/src/main/scala/com/helio/domain/model/AssertionResult.scala` — `TruncationSink.paging` carries the sink through the existing seams
* `backend/src/main/scala/com/helio/domain/model/DataSource.scala`, `infrastructure/persistence/sources/DataSourceRepository.scala` — `RestSource.pagingWarning`; guarded set/clear write (`applyPagingObservationsInternal`)
* `backend/src/main/scala/com/helio/domain/engine/InProcessPipelineEngine.scala`, `InProcessExecutionBackend.scala` — record conclusive REST reads (roots and secondaries); `SourceReadStats.pagingCheck`
* `backend/src/main/scala/com/helio/services/pipelines/PipelineRun{Executor,Support,TerminalWrites,SucceededWrites,Queries,Service}.scala` — build, persist and read back `pagingStops`; apply source observations fire-and-log; `EmptyTruncationJson` gains `[]`
* `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineProtocol.scala`, `sources/DataSourceProtocol.scala` — `PagingStopResponse`, `RunTruncationRecord.pagingStops`, `PagingWarningResponse`, `RestSourceResponse.pagingWarning`
* `schemas/pipelines/pipeline-run-record.schema.json`, `schemas/sources/data-source.schema.json` — contracts for both
* `shared-test-fixtures/paging/*.json` — seam fixtures written by the real services; `shared-test-fixtures/pipeline-run/run-history-response.json` — three records gain `pagingStops: []`
* `backend/src/test/scala/com/helio/testsupport/PagingRunHarness.scala` — shared real-run harness; `domain/connectors/RestPagingEarlyStopSpec.scala`, `services/pipelines/RestPagingEarlyStopRunSpec.scala`, `RestPagingWarningSpec.scala`, `api/protocols/PagingSeamSpec.scala` — behavioural, guard and seam tests
* `backend/src/test/scala/com/helio/domain/connectors/RestApiConnectorDriverPaginationSpec.scala` — whole-result equality guard updated for `pagingCheck` (carrier shape, not a fixture changed to pass)
* `backend/src/test/scala/com/helio/testsupport/RunBackendFixture.scala` — engine stub follows the new `loadRowsWithStats` parameter
* `backend/src/test/scala/com/helio/infrastructure/persistence/ResourceTagMigrationSpec.scala`, `DatasetRowsReaderBehaviorPreservingSpec.scala` — add V151's two columns by hand where the spec is pinned below V151 (the existing precedent for `inferred_schema`)
* `frontend/src/features/pipelines/{types/pipelineStep.ts,ui/TruncatedRowCountBadge.tsx,ui/RunHistoryModal.tsx,ui/RunHistoryModal.css}` — types; shared `WarningBadge`/`PagingStoppedEarlyBadge`; the per-run "Stopped early" lines (desktop modal and mobile runs tab share `RunHistoryList`)
* `frontend/src/features/sources/{types/dataSource.ts,ui/SourceListTable.tsx,ui/SourceDetailPanel.tsx,ui/SourceDetailPanel.css}` — `pagingWarning` type, list badge, detail message with observed time
* `frontend/src/features/pipelines/ui/RunHistory.pagingStops.test.tsx`, `features/sources/ui/SourcePagingWarning.test.tsx` — render the real seam fixtures
* `openspec/changes/paged-rest-early-stop-notice/{red-run.txt,mutations.md,tasks.md,files-modified.md}` — red evidence, mutation results, progress
* `backend/src/test/scala/com/helio/services/pipelines/RestPagingPreviewSpec.scala` — pins that step previews send the probe but never set or clear a source warning (cycle 2)
