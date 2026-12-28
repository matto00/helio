# HEL-2301 census: who may start from a copy

## Method

`census-patch.txt` (throwaway, never committed) was applied to the merge base: every `VerifiedEmbeddedPostgres.start` got
its own Postgres csvlog folder with `log_statement=all`, `log_connections=on`, `log_parameter_max_length=200`, plus two
Flyway SQL callbacks in test resources (`beforeMigrate.sql`, `afterMigrate.sql`, each `SELECT 'HEL2301-...-MIGRATE'`) that
delimit every migrate call in the server's log. The whole suite ran once in 12 shards (`census-shards.txt`; all exit 0,
1553 suites, 16542 tests). `census-derive.py` turned each shard's logs into one row per server, and the raw logs were then
deleted. `census-byfile.py` joins those rows to every file that calls `start(`.

A server is **eligible** for a copy when the first migrate call on it is by `postgres` on database `postgres`, that call
applies all 166 versions, and no statement before it is anything but `SET`, `SHOW`, `SELECT`, `BEGIN`, `COMMIT`,
`ROLLBACK` or `RESET`. The one exception is Flyway creating `flyway_schema_history`, which it does before its
`beforeMigrate` callback. Transaction control was added to the design's SET/SHOW/SELECT list: it changes nothing. The
`SELECT`s seen before a migration were reviewed by eye (catalog reads, `set_config(..., false)`, probe queries); none
changes the cluster in a way a later migration depends on.

The derivation was proven before the full run on five known classes (`census-proving.tsv`): a plain one, a staged one that
passes on a copy, one that creates a role in a `DO` block first (planted), one that migrates as another role, one that
never migrates. All five got the expected verdict.

## Result

962 servers: 845 eligible, 58 other role or database, 33 never migrate, 26 staged, 0 other changes before the migration.

74 files call only-or-also `startEmpty` for census or reading reasons (`census-non-eligible.tsv`, `census-optout.py`);
`PreparedClusterEqualitySpec` is the 75th. Of the 393 files that called `start(` before this change, 319 are untouched.

### Files the census never saw start (classified by reading)

| File | Why no record | Verdict |
| --- | --- | --- |
| `SqlReadHeapSpec` | gated by `HELIO_SQL_HEAP_EVIDENCE_PATH` | uses Postgres only as an external SQL source: `startEmpty` |
| `SourceRowsAfterHeapSpec` | gated by `HELIO_ROWS_HEAP_*` | same: `startEmpty` |
| `SourceRowsConcurrentHeapSpec` | gated by `HELIO_ROWS_HEAP_*` | same: `startEmpty` |
| `SourceRowsWorkloadSpec` | gated by `HELIO_ROWS_HEAP_*` | same: `startEmpty` |
| `LoginTimingMeasurementSpec` | gated by `HELIO_LOGIN_TIMING` | migrates everything as `postgres` first: stays on the copy |
| `EmbeddedPostgresStartGuard` | the call is only in its doc comment | not a start |
| `SnowflakeSourceRoutesSpec` | new on main after the census (merge of `c0708b141`) | migrates everything as `postgres` straight after the start: stays on the copy |
| `SnowflakeSourceServiceSpec` | same | same: stays on the copy |
| `BilledReadsFixture` (`BilledSourceAutoRunSpec`, `BilledSourceEditorReadsSpec`, `BilledSourceRefusalSpec`) | same | same: stays on the copy |

### After the merge of `c0708b141`

Main deleted 12 files that had called `startEmpty` here (old migration specs and their support); their list entries went
with them, so the counts above are those of the census, not of the merged tree. `V119MigrationHarness` still migrates into
another database and keeps `startEmpty`. Main's other new specs that reach a database do so through `RunServiceHarness` or
`GoogleSheetsGrantFixture`, which migrate everything as `postgres` straight after the start. The files main changed gained
no staged migration and no statement before one. V175 is new on main; the copy is built from the classpath, so it has it.

### Cancelled classes

`census-cancelled.txt` lists every class with a cancelled test and its count. Those with their own gated `start(` are in the
table above. Those on a shared fixture (`PipelineApplyProposalSpecBase`: `SchemaBodyShaSpec`, `SchemaHeldSetMeasureSpec`;
`TwoUserRlsApiFixture`: `WideSchemaListMeasureSpec`) stage no migration themselves and take their fixture's verdict
(eligible). Six more do start a database and have an eligible census record, their own or their shared fixture's:
`AlertRuleRepositorySpec`, `DatasetWriteSubmitLatencySpec`, `NodeSnapshotOverwriteRowsWithSpec`,
`OutputHistoryPayloadPublicRoutesSpec`, `SameHashPreviewRoutesSpec` and
`WorkspaceContextServiceConnectorsAndBudgetSpec`. The rest do not start a database.

## Cross-checks

- **Trial.** All 65 classes that failed on a copy in the trial have a non-eligible server. 32 further classes are
  non-eligible without having failed: 30 never migrate (they passed on a copy because they need no schema), and
  `PipelineStepsOpCheckSeededRowsSpec` and `UserTierMigrationSpec` are the known vacuous passes.
- **`.target(` search.** It misses `target.foreach(config.target)`, used by `EmailVerificationMigrationSpec`,
  `EmailLinkTokensRlsSpec`, `LoginAttemptsGrantsSpec` and `PasswordResetGrantsSpec`. The census found all four; the guard
  matches that form too. The `S3ObjectStoreClientSpec` `.target(` calls are not Flyway.
- **Support files.** `FlywayNonSuperuserSetup` stages a migration on a database `FlywayNonSuperuserMigrationSpec` starts;
  the guard records that pair in `EmptyClusterList.startedBy`.
- **Mixed file.** `V98PipelineRootsGuardSpec` has three starts: one needs an empty cluster, two are eligible.
- **`VerifiedEmbeddedPostgresSpec`** never migrates, so it uses `startEmpty` and tests what it tested before. The retry of a
  copying start on a taken port is covered in `PreparedClusterSpec`.

## Limits

- The census covers the code at the merge base. A class added later gets the copy without evidence; the guard catches
  staged migrations, not every way of depending on an empty cluster.
- The `site` column is the innermost test frame (file and line of the `start` call); `suite` is the outermost frame's
  declaring class, which for an inherited `beforeAll` names the base class.

## Full suite on the combined code (merge of `c0708b141` and HEL-2299)

12 shards, all exit 0 (`combined-full-suite-shards.txt`): 16633 passed, 0 failed, 26 cancelled. Main's CI run
52243676734 on `c0708b141`: 16617 passed, 26 cancelled. Per class, from the JUnit files, the only difference is the 16
new testkit tests.

Cancelled tests were compared by name and by the file and line that cancelled them, from the console output (the JUnit
files do not mark a cancelled test): this run, the census run, the run on `624178985` and main's CI run give the same 26
(`combined-cancelled.tsv`). Every reason names an environment variable. Every `assume` or `cancel` in the backend tests
depends on an environment variable or a tool of the machine (openssl, a loopback address, Guava); none on database
state.
