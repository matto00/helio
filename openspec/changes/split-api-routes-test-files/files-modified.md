# files-modified (HEL-1976, full repo paths; base eb0f0225e)

Modified (rewritten, original class name kept for one group):
- `backend/src/test/scala/com/helio/api/ApiRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/ApiTokenAuthSpec.scala`
- `backend/src/test/scala/com/helio/api/AuditMutationInstrumentationSpec.scala`
- `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemasSpec.scala`
- `backend/src/test/scala/com/helio/api/protocols/pipelines/PipelineStepConfigCodecSpec.scala`
- `backend/src/test/scala/com/helio/api/protocols/sources/DataSourceProtocolSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/GoogleOAuthRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/MfaApiRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/dashboards/DashboardPanelAclSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/dashboards/PublicDashboardRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/mcp/McpRefreshFamilyRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/panels/FormSubmitRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/patchsets/PatchSetStaleCheckRoutesSpec.scala`

Created (new test classes):
- `backend/src/test/scala/com/helio/api/ApiRoutesDeleteAndRenameSpec.scala`
- `backend/src/test/scala/com/helio/api/ApiRoutesDataSourcesSpec.scala`
- `backend/src/test/scala/com/helio/api/ApiRoutesDuplicateExportImportSpec.scala`
- `backend/src/test/scala/com/helio/api/ApiRoutesImportRoundTripSpec.scala`
- `backend/src/test/scala/com/helio/api/ApiRoutesAppearancePatchSpec.scala`
- `backend/src/test/scala/com/helio/api/ApiRoutesProtectedAndRegisterSpec.scala`
- `backend/src/test/scala/com/helio/api/ApiRoutesLoginOwnershipSpec.scala`
- `backend/src/test/scala/com/helio/api/ApiRoutesAclAndMeSpec.scala`
- `backend/src/test/scala/com/helio/api/ApiRoutesPermissionsAndPublicSpec.scala`
- `backend/src/test/scala/com/helio/api/ApiRoutesPanelContentAndRetiredSpec.scala`
- `backend/src/test/scala/com/helio/api/AuditMutationInstrumentationBatchAndActorSpec.scala`
- `backend/src/test/scala/com/helio/api/AuditMutationInstrumentationRefreshSpec.scala`
- `backend/src/test/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemasOutputConfigSpec.scala`
- `backend/src/test/scala/com/helio/api/protocols/pipelines/PipelineStepConfigCodecFailureAndEncodeSpec.scala`
- `backend/src/test/scala/com/helio/api/protocols/sources/DataSourceProtocolRedactionSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/GoogleOAuthRoutesCallbackSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/dashboards/DashboardPanelAclGrantsSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/dashboards/PublicDashboardRoutesRowsSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/panels/FormSubmitRoutesFilesAndCounterSpec.scala`

Created (support traits / object, no tests):
- `backend/src/test/scala/com/helio/api/ApiRoutesSupport.scala`
- `backend/src/test/scala/com/helio/api/ApiTokenAuthSupport.scala`
- `backend/src/test/scala/com/helio/api/AuditMutationInstrumentationSupport.scala`
- `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRows.scala`
- `backend/src/test/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemasSupport.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/GoogleOAuthRoutesSupport.scala`
- `backend/src/test/scala/com/helio/api/routes/auth/MfaApiRoutesSupport.scala`
- `backend/src/test/scala/com/helio/api/routes/dashboards/DashboardPanelAclSupport.scala`
- `backend/src/test/scala/com/helio/api/routes/dashboards/PublicDashboardRoutesSupport.scala`
- `backend/src/test/scala/com/helio/api/routes/mcp/McpRefreshFamilyRoutesSupport.scala`
- `backend/src/test/scala/com/helio/api/routes/panels/FormSubmitRoutesSupport.scala`
- `backend/src/test/scala/com/helio/api/routes/patchsets/PatchSetStaleCheckRoutesSupport.scala`

Deleted: none.

Comment-only pointer edits outside the fourteen specs (D7, name-references.txt):
- `backend/src/main/scala/com/helio/api/protocols/pipelines/PipelineStepConfigCodec.scala`
- `backend/src/test/scala/com/helio/api/routes/hooks/HookRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/proposals/ApplyProposalSpecBase.scala`
- `backend/src/test/scala/com/helio/api/routes/agents/AgentMemoryRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/agents/AgentPreferencesRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/audit/AuditEventRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineShapeRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineStepCatalogRoutesSpec.scala`
- `backend/src/test/scala/com/helio/api/routes/sources/ConnectorRoutesSpec.scala`
- `backend/src/test/scala/com/helio/services/panels/PanelFormFileSubmissionFailedAppendSpec.scala`
- `backend/src/test/scala/com/helio/infrastructure/persistence/sources/CounterEventRowModelSpec.scala`
- `backend/src/test/scala/com/helio/domain/model/PanelAppearanceMergeSpec.scala`
- `backend/src/test/scala/com/helio/api/http/CookieConfigSpec.scala`
- `backend/src/test/scala/com/helio/api/http/AuthDirectivesSpec.scala`

Other:
- `backend/project/test-suite-weights.tsv` (first-pass rows, task 2.10)
- `openspec/changes/split-api-routes-test-files/evidence/*.txt`, `openspec/changes/split-api-routes-test-files/files-modified.md`, `openspec/changes/split-api-routes-test-files/tasks.md`
