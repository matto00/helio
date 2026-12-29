Every file this change differs in from main, outside its own change folder: one bullet each.

Build, runtime and CI

- `backend/build.sbt` — Spark dropped, 22 pins go, the lz4-java pin becomes a direct dependency, Parquet and logging libraries declared, zstd-jni held, server flags dropped
- `Dockerfile` — entrypoint without the add-opens flags
- `.github/workflows/ci.yml` — image job also reads the LZ4 fixture; step bound 3 to 4 minutes
- `.github/dependabot.yml` — Spark major rule removed
- `backend/project/test-suite-weights.tsv` — rows of deleted specs removed
- `backend/osv-scanner.toml` — comment: ZooKeeper no longer ships
- `scripts/check-dependabot-groups.selftest.mjs` — example group uses Parquet
- `helio-mcp/scripts/isolatedBackend.ts` — Java option list removed

Backend main

- `backend/src/main/scala/com/helio/app/Main.scala` — installs the logging bridge; no Spark session or argument
- `backend/src/main/scala/com/helio/api/ApiRoutes.scala` — unused Spark argument removed
- `backend/src/main/scala/com/helio/logging/JulBridge.scala` — new logging bridge
- `backend/src/main/scala/com/helio/spark/SparkJobSubmitter.scala` — deleted
- `backend/src/main/scala/com/helio/spark/README.md` — package holds only the run cache
- `backend/src/main/scala/com/helio/spark/PipelineRunCache.scala` — comment
- `backend/src/main/resources/application.conf` — spark settings block removed
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunService.scala` — unsupported-kinds set renamed, comments
- `backend/src/main/scala/com/helio/services/pipelines/ProposalCreateOps.scala` — follows the rename, comments
- `backend/src/main/scala/com/helio/services/pipelines/PipelineProposalService.scala` — comment follows the rename
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunExecutor.scala` — comment
- `backend/src/main/scala/com/helio/services/pipelines/PipelineRunTerminalWrites.scala` — comment
- `backend/src/main/scala/com/helio/domain/engine/ColumnSchemaInference.scala` — comment
- `backend/src/main/scala/com/helio/domain/engine/PipelineExecutionBackend.scala` — comments
- `backend/src/main/scala/com/helio/domain/model/DataSource.scala` — comment
- `backend/src/main/scala/com/helio/domain/steps/FilterStep.scala` — comment
- `backend/src/main/scala/com/helio/domain/steps/JoinColumnNaming.scala` — comment
- `backend/src/main/scala/com/helio/domain/steps/RenameStep.scala` — comment
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineLastRunOps.scala` — comments
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineLookupOps.scala` — comment
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineRunInsertOps.scala` — comment
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineRunLifecycleOps.scala` — comments
- `backend/src/main/scala/com/helio/infrastructure/persistence/pipelines/PipelineRunRepository.scala` — comments
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceReadOps.scala` — comment
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRepository.scala` — comment
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceRowOps.scala` — comment

Backend tests and fixtures

- `backend/src/test/scala/com/helio/logging/JulBridgeSpec.scala` — new spec for the bridge
- `backend/src/test/scala/com/helio/app/ServerClasspathLinkageSpec.scala` — new: links our classes and the Scala libraries on the server's class path
- `backend/src/test/scala/com/helio/spark/TransitiveJarLinkageSpec.scala` — aircompressor through Parquet, lz4-java floor; ORC and ZooKeeper cases removed
- `backend/src/test/scala/com/helio/spark/Lz4CodecSpec.scala` — deleted
- `backend/src/test/scala/com/helio/spark/SparkJobSubmitterSpec.scala` — deleted
- `backend/src/test/scala/com/helio/spark/SparkJobSubmitterSubmitSpec.scala` — deleted
- `backend/src/test/scala/com/helio/spark/SparkStaticDatasetSupport.scala` — deleted
- `backend/src/test/scala/com/helio/services/sources/formats/ParquetRowsSpec.scala` — LZ4 and LZ4_RAW cases
- `backend/src/test/resources/hel578/types_lz4.parquet` — new fixture
- `backend/src/test/resources/hel578/types_lz4_raw.parquet` — new fixture
- `backend/src/test/resources/hel578/RecodeParquet.java` — new, writes the two fixtures
- `backend/src/test/resources/hel578/README.md` — how the two fixtures were made
- `backend/src/test/scala/com/helio/api/ApiRoutesAclAndMeSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/ApiRoutesAlertHistoryWiringSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/ApiRoutesCorsErrorHandlingSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/ApiRoutesCorsExposeSourceBusySpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/ApiRoutesPipelineRunGuardSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/ApiRoutesSupport.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/ApiTokenAuthSupport.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/AuditMutationInstrumentationSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/AuditMutationInstrumentationSupport.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/ClientIpApiTreeSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/CspReportIpLimitApiTreeSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/InlineSourceLeakApiRoutesWiringSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/NodePayloadWiringSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/OutputHistoryPayloadsAvailableSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/SourceConfigEditRoutesSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/SqlTlsTokenEditSupport.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/TestHookRateLimitResetSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/http/ExistenceNotLeakedRoutesSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/http/MalformedBodyNoEchoSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/admin/AdminUsageRoutesSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/assistant/AssistantProposalOutcomeSpecBase.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/auth/EmailVerificationRoutesSupport.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/auth/LoginLockoutRoutesSupport.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/auth/MfaApiRoutesSupport.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/dashboards/DashboardPanelAclSupport.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/dashboards/PublicRouteOwnerIdLeakApiSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/firstrun/FirstRunRoutesFixture.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/firstrun/FirstRunRoutesSpec.scala` — unused Spark import removed
- `backend/src/test/scala/com/helio/api/routes/googlesheets/GoogleSheetsGrantFixture.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/hooks/HookRoutesSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/mcp/McpRefreshFamilyRoutesSupport.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/panels/FormPanelRouteFixture.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/panels/FormSubmitRoutesSupport.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineApplyProposalRollbackSpec.scala` — comment follows the rename
- `backend/src/test/scala/com/helio/api/routes/pipelines/PipelineApplyProposalSpecBase.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/proposals/ApplyProposalSpecBase.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/proposals/CombinedApplyProposalRollbackConnectorSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/proposals/CombinedApplyProposalSpecBase.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/sources/DataSourceDeleteAutoConnectorRoutesSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/sources/DataSourceRoutesFixtures.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/sources/UploadRoutesSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/api/routes/telemetry/ProductEventRoutesSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/services/patchsets/RefinementWiredHostGateSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/services/sources/GoogleSheetsSourceFlowSpec.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/services/workspace/WorkspaceContextServiceSupport.scala` — comment
- `backend/src/test/scala/com/helio/testsupport/AskApiHarness.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/testsupport/CorsExposeApiBase.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/testsupport/OutputInsightApiHarness.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/testsupport/TwoUserRlsApiFixture.scala` — one constructor argument less
- `backend/src/test/scala/com/helio/testsupport/twitch/TwitchFixture.scala` — one constructor argument less

Docs, settings, schemas, specs

- `backend/.env.example` — Spark setting removed
- `.claude/skills/helio-env-vars/SKILL.md` — Spark setting removed
- `docs/spark-setup.md` — deleted
- `infra/docker-compose.spark.yml` — deleted
- `docs/README.md` — Spark doc dropped from the list
- `docs/compute-expression-grammar.md` — Spark path text removed
- `docs/dependency-management.md` — Spark mentions reworded
- `helio-mcp/src/helioApi/types.ts` — comment
- `schemas/pipelines/pipeline-summary.schema.json` — description wording
- `openspec/specs/backend-dependency-security/spec.md` — Purpose line
- `openspec/specs/spark-query-benchmark/spec.md` — deleted
- `openspec/specs/spark-query-pushdown/spec.md` — deleted
