Every file this change differs in from `main`, outside its own change folder.

Build, runtime and CI

- `backend/build.sbt` — drop `spark-core` and `spark-sql`; 22 pins go and `at.yawk.lz4:lz4-java` goes from a pin to a direct dependency; declare hadoop-client-api/-runtime and jul-to-slf4j; hold zstd-jni; server flags dropped, tests keep two
- `Dockerfile` — entrypoint without `--add-opens`
- `.github/workflows/ci.yml` — the image job also reads `types_lz4`; that step's bound goes from 3 to 4 minutes
- `.github/dependabot.yml` — Spark major rule removed
- `backend/project/test-suite-weights.tsv` — rows of the deleted specs removed
- `backend/osv-scanner.toml` — comment: ZooKeeper no longer ships
- `scripts/check-dependabot-groups.selftest.mjs` — the example group uses Parquet instead of Spark
- `helio-mcp/scripts/isolatedBackend.ts` — `JAVA_OPTIONS` removed

Backend main

- `backend/src/main/scala/com/helio/app/Main.scala` — install the `java.util.logging` bridge; no Spark session or argument
- `backend/src/main/scala/com/helio/api/ApiRoutes.scala` — the unused Spark argument removed
- `backend/src/main/scala/com/helio/logging/JulBridge.scala` — new: the bridge
- `backend/src/main/scala/com/helio/spark/SparkJobSubmitter.scala` — deleted
- `backend/src/main/scala/com/helio/spark/README.md` — rewritten: the package holds only `PipelineRunCache`
- `backend/src/main/resources/application.conf` — `spark {}` block removed
- `backend/src/main/scala/com/helio/services/pipelines/{PipelineRunService,ProposalCreateOps,PipelineProposalService}.scala` — `SparkUnsupportedKinds` renamed to `UnsupportedKinds`, comments
- Comments only: `domain/engine/{ColumnSchemaInference,PipelineExecutionBackend}`, `domain/model/DataSource`, `domain/steps/{FilterStep,JoinColumnNaming,RenameStep}`, `persistence/pipelines/{PipelineLastRunOps,PipelineLookupOps,PipelineRunInsertOps,PipelineRunLifecycleOps,PipelineRunRepository}`, `persistence/sources/{DataSourceReadOps,DataSourceRepository,DataSourceRowOps}`, `services/pipelines/{PipelineRunExecutor,PipelineRunTerminalWrites}`, `spark/PipelineRunCache`

Backend tests

- `backend/src/test/scala/com/helio/logging/JulBridgeSpec.scala` — new
- `backend/src/test/scala/com/helio/spark/TransitiveJarLinkageSpec.scala` — aircompressor through Parquet's `LZ4_RAW` codec, lz4-java floor; ORC and ZooKeeper cases removed
- `backend/src/test/scala/com/helio/spark/{Lz4CodecSpec,SparkJobSubmitterSpec,SparkJobSubmitterSubmitSpec,SparkStaticDatasetSupport}.scala` — deleted (`removed-tests.json`)
- `backend/src/test/scala/com/helio/services/sources/formats/ParquetRowsSpec.scala` — `LZ4` and `LZ4_RAW` cases
- `backend/src/test/resources/hel578/types_lz4.parquet`, `types_lz4_raw.parquet` — new fixtures
- `backend/src/test/resources/hel578/RecodeParquet.java` — new: writes those two fixtures
- `backend/src/test/resources/hel578/README.md` — how the two fixtures were made
- `backend/src/test/scala/com/helio/{api,testsupport,services}/...` — the fixtures that build `ApiRoutes` pass one argument less; `PipelineApplyProposalRollbackSpec` and `WorkspaceContextServiceSupport` change a comment

Docs, settings, schemas, specs

- `backend/.env.example`, `.claude/skills/helio-env-vars/SKILL.md` — `SPARK_MASTER_URL` removed
- `docs/spark-setup.md`, `infra/docker-compose.spark.yml` — deleted
- `docs/README.md`, `docs/compute-expression-grammar.md`, `docs/dependency-management.md` — Spark text removed or reworded
- `helio-mcp/src/helioApi/types.ts`, `schemas/pipelines/pipeline-summary.schema.json` — wording
- `openspec/specs/backend-dependency-security/spec.md` — Purpose line
- `openspec/specs/spark-query-benchmark/`, `openspec/specs/spark-query-pushdown/` — deleted
