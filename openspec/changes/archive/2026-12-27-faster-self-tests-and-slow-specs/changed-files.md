# Changed files

## Self-tests, CI wiring and commit hook (tasks 1.1 script part, 4.x, 5.x)

- `.github/workflows/ci.yml` — sbt hang selftest moved to `backend-compile` behind the needed-script; two new selftests in the frontend job
- `.husky/pre-commit` — report-only early exit after the four always-run checks
- `package.json` — `selftest:ci-sbt-selftest-needed`, `selftest:precommit-scope`
- `scripts/precommit-scope.mjs`, `scripts/precommit-scope.selftest.mjs` — new: what does this commit change
- `scripts/ci-sbt-selftest-needed.mjs`, `scripts/ci-sbt-selftest-needed.selftest.mjs` — new: may a PR skip the sbt selftest
- `scripts/check-ci-backend-selftest-leg.mjs`, `.selftest.mjs` — guard the new wiring instead of "last leg"; parsed YAML
- `scripts/check-precommit-ci-parity.mjs`, `.selftest.mjs`, `-selftest/hook-shape-cases.mjs` — the hook may hold only the allowed line shapes
- `scripts/check-no-credential-in-agent-surface.selftest.mjs`, `-selftest/{harness,hel996-cases}.mjs` — forced-skip run runs no case
- `scripts/check-no-credential-in-agent-surface-selftest/{hel956,hel993,hel846}-cases.mjs` — eight duplicate baseline scans removed
- `scripts/dev-data/psql.cjs` — own timer, cleared on `error` and `close`
- `scripts/dev-data/selftest/{cases-refusals,harness}.mjs` — a missing psql ends the process within 10 s
- `CONTRIBUTING.md`, `MISTAKES.md` — report-only commits and where the sbt selftest runs

## Slow backend specs (tasks 1.1 backend part, 2.x); paths under `backend/src/test/scala/com/helio/`

- `testsupport/TogetherCases.scala`, `TogetherCasesSpec.scala` — new: start waiting cases together; its own spec
- `domain/connectors/{RestReadDeadline,SqlConnectDeadlineStall,GuardedObjectFetchDeadline}Spec.scala` — cases grouped with the helper; `using` renamed `serving` in two (Scala reads `(using ...)` as a using clause)
- `infrastructure/persistence/DatabaseConnectionTimeoutSpec.scala` — reads both pools built from the real `application.conf`, no waiting
- `api/routes/pipelines/DraftPreviewHeapSpec.scala` — one run per shape, two more over 86 MB
- `testsupport/RequestCpu.scala` — fast path at half the limit, else the old pairs and triples
- `domain/connectors/{DefaultReadHeap,BigQueryReadHeap}Spec.scala` — forced GC and sampling only with `HELIO_MEASURE=1`; two always-run schema assertions
- `domain/connectors/RestRowShapeCornersSpec.scala`, `services/pipelines/OutputHistoryCostMeasurementSpec.scala` — no warm-up repeats
- `services/pipelines/{WebhookAutoRunPileup,AutoRunTwoInstanceDeadline}Spec.scala` — 4 s steps; five trials side by side
- `infrastructure/persistence/pipelines/OutputHistoryBatchedThinSpec.scala` — edit reverted to `ab6773942` (not part of the diff)
- `api/routes/pipelines/{DraftPreviewLimiterAuth,WideSchemaStepClaim}Spec.scala`, `services/sources/SourceRowsSampleBusySpec.scala` — smaller limit; waits overlap
- `api/routes/sources/{WebhookIngestCapacity,WebhookIngestBounds}Spec.scala` — the 408 checks moved to Capacity, the Bounds copy removed; preview wait overlaps the stalled sender

## Finished migrations (task group 3); paths under `backend/src/test/scala/com/helio/`

- 16 migration specs and `V98PipelineRootsMigrationSupport.scala` deleted (`evidence/removed-classes.md`)
- `infrastructure/persistence/PipelineSharingAclSpec.scala`, `pipelines/{MultiRootIsolation,PipelineRootWriteGrants}Spec.scala`, `BinaryRefsMigrationSpec.scala`, `services/auth/AuthServiceSpec.scala` — the moved live checks
- `infrastructure/persistence/V119MigrationHarness.scala`, `pipelines/V94OutputsMigrationFixture.scala` — unused members removed
- Comments only (they named a removed class): `FlywayNonSuperuser{MigrationSpec,Setup}`, `V99PreventZeroRootPipelinesMigrationSpec`, `V119OwnerFkMigrationSpec`, `TriggerSourceMigrationSpec`, `NodePayloadHistoryRlsSpec`, `BinaryRefRepositorySpec`, `V94OutputsMigration{DataAndRls,TrunkOrder}Spec`, `SchemaFieldRealDumpInvariantSpec`, `OutputRoutesSupport`, `PipelineAnalyzeRoutesValidatorsSpec`; also `frontend/.../outputConfigTypes.hel1410.test.ts` and the comment field of `hel1410-v118-expected-configs.json`
