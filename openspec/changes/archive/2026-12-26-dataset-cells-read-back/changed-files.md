# Changed files

The rule, the writes that use it, and the request body:

- `backend/src/main/scala/com/helio/domain/model/StorableJson.scala` - new; the one rule (moved from the webhook reader) and the number test
- `backend/src/main/scala/com/helio/domain/engine/DatasetRowValidator.scala` - storability first, filled defaults, field names, new-target cells
- `backend/src/main/scala/com/helio/domain/engine/DatasetSchemaMigration.scala` - `409` for a kept field holding an unstorable cell
- `backend/src/main/scala/com/helio/domain/panels/FormSchemaConsistency.scala` - a refused option is not printed
- `backend/src/main/scala/com/helio/api/http/DatasetBody.scala` - new; the request escape for dataset and form-submit bodies
- `backend/src/main/scala/com/helio/api/routes/sources/DataSourceRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/sources/DataSourcePreviewRoutes.scala`
- `backend/src/main/scala/com/helio/api/routes/panels/PanelRoutes.scala` - also: a bad multipart `values` part is a `400`, not a `500`
- `backend/src/main/scala/com/helio/services/sources/WebhookPayloadReader.scala` - calls `StorableJson`
- `backend/src/main/scala/com/helio/api/protocols/sources/WebhookPayloads.scala` - calls `StorableJson`
- `backend/src/main/scala/com/helio/services/sources/DataSourceService.scala` - name check
- `backend/src/main/scala/com/helio/services/sources/DataSourceRefreshOps.scala` - name check
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceSchemaOps.scala` - name check
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceWriteBackOps.scala` - the new-source target is checked
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineStepUpsertOps.scala` - passes the refusal on

The one parse of stored JSON (escapes a raw U+FFFF), and its readers:

- `backend/src/main/scala/com/helio/domain/model/StoredJson.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/agents/AgentPreferencesRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/alerts/AlertEventRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/alerts/AlertRuleRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/audit/AuditEventRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/ApiTokenRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/auth/UserPreferenceRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/dashboards/DashboardRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/dashboards/DashboardSnapshotRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/panels/PanelGroupDbio.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/panels/PanelRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/panels/PanelRowMapper.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/patchsets/PatchSetApplicationRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodePayloadHistoryRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/NodeSnapshotRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/OutputInsightRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/OutputRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/proposals/AuthoringConversationRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceAppendOps.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceReferenceRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala`
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRowOps.scala`
- `backend/src/main/scala/com/helio/services/assistant/AssistantConversationService.scala`
- `backend/src/main/scala/com/helio/services/assistant/AssistantProposalOutcomeService.scala`
- `backend/src/main/scala/com/helio/services/assistant/AssistantService.scala`
- `backend/src/main/scala/com/helio/services/assistant/AssistantStopMessages.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetApplyService.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetPipelineDefinition.scala`
- `backend/src/main/scala/com/helio/services/patchsets/PatchSetUndoDatasetLaterWork.scala`
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunQueries.scala`
- `backend/src/main/scala/com/helio/services/sources/DataSourceRowResults.scala`
- `backend/src/main/scala/com/helio/api/protocols/sources/DataSourceRequestModels.scala`
- `backend/src/main/scala/com/helio/api/routes/pipelines/PipelineRunNotifyBus.scala`

Tests and documents:

- `backend/src/test/scala/com/helio/testsupport/StorableValues.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/DatasetStorableValueRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/panels/FormSubmitStorableValueSpec.scala`
- `backend/src/test/scala/com/helio/domain/model/StorableJsonRoundTripSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/StoredJsonParseGuardSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/sources/UpsertStorableValueSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/proposals/AuthoringConversationRepositorySpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/AssistantConversationServiceSpec.scala`
- `backend/src/test/scala/com/helio/services/patchsets/PatchSetUndoLongDefaultSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/RunStoredCharacterSpec.scala`
- `backend/src/test/scala/com/helio/api/http/MalformedBodyNoEchoSpec.scala` - the truncated multipart part now answers `400`
- `.claude/skills/helio-api-contract/SKILL.md` - documents the refusals
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/ConnectorAddressWrites.scala` - after merging main: HEL-2274's parse of the stored config goes through `StoredJson.parse` (`red-run/merge-main-guard-red.txt`); unused import removed

Connector configs outside `infrastructure/persistence` (`red-run/connector-config-red.txt`, `red-run/connector-config-red-service.txt`):

- `backend/src/main/scala/com/helio/api/protocols/sources/ConnectorEntityProtocol.scala` - the response reads the stored config through `StoredJson.parse`
- `backend/src/main/scala/com/helio/services/sources/ConnectorEntityService.scala` - the Sheets flag, oauth2 and rotation checks do too
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorStoredConfigRoutesSpec.scala` - new

Unused imports removed (files listed above): `DatasetBody.scala`, `AlertRuleRepository.scala`, `AuditEventRepository.scala`, `PanelGroupDbio.scala`, `OutputInsightRepository.scala`, `DataSourceReferenceRepository.scala`, `DataSourceAppendOps.scala`.
