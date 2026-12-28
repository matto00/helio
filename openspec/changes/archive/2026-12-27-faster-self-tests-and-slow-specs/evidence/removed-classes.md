# Removed test classes (design D6)

16 classes, 61 tests, all named in `removal-approvals.md`. Paths under
`backend/src/test/scala/com/helio/infrastructure/persistence/`. Each body was read before removal. "Nothing live" means: it
only ran one migration against seeded old data; production has run that migration and applied files never change.

Every removed migration with a `NO FORCE`/`FORCE` bracket is still run as a non-superuser table owner by
`FlywayNonSuperuserMigrationSpec` and the other harnesses that migrate the whole chain as that role, and
`RlsPolicyGuardSpec` asserts RLS, FORCE and policies on every RLS table at the current schema.

| Class (tests) | What it covered | Live part |
| --- | --- | --- |
| `V96CanonicalizeInferredSchemaTypeMigrationSpec` (1) | rewrite of stored `number` column types to `float` | nothing live |
| `V114BackfillSignupEventsSpec` (3) | one-time backfill of sign-up events | nothing live |
| `SoftenAppearancePresetsMigrationSpec` (1) | rewrite of stored preset board colours | nothing live (`dashboardAppearancePresets.migrationSync.test.ts` still pins the presets to V156) |
| `PipelineOnlyPanelBindingMigrationSpec` (5) | rewrite of panel bindings into pipeline outputs (tables since dropped) | nothing live |
| `V98PipelineRootsGuardSpec` (5) | V98 aborts on bad data; four CHECK constraints | the constraints: `pipelines/MultiRootIsolationSpec`, now asserted by name with SQLSTATE 23514 on a real insert |
| `V98PipelineRootsMigrationSpec` (6) and its support trait | roots backfill; grantee access to `pipeline_roots` | access: `PipelineSharingAclSpec` "RLS on pipeline_roots" (SELECT allowed; INSERT refused by policy; UPDATE, which the old title promised and never tried, and DELETE affect no row). Backfill: nothing live |
| `V119OwnerFkGuardSpec` (7) | V119 aborts before deleting a referenced orphan | nothing live (`DataSourceReferenceGuard*Spec` covers the running guard) |
| `V119OwnerFkCleanupSpec` (2) | V119 deletes rows without an owner; NOT NULL and cascading FKs after it | cleanup: nothing live. The constraints are also in `V119OwnerFkMigrationSpec`, which stays: NULL owner refused (23502), cascade on user delete, and `ON DELETE CASCADE` for both columns at the current schema |
| `SqlSourcesTlsModeGrandfatherMigrationSpec` (1) | one-time TLS setting on old SQL sources | nothing live (`SqlTlsSpec` covers the running setting) |
| `V148UsersEmailLowerUniqueMigrationSpec` (4) | emails lowercased; duplicates abort; unique `lower(email)` | the index: `services/auth/AuthServiceSpec`, a raw case-variant insert is refused with 23505 on `users_email_lower_key` |
| `V106DatasetRowsMigrationSpec` (1) | dataset rows moved out of `config` (edge shapes) | nothing live |
| `DatasetRowsReaderBehaviorPreservingSpec` (1) | same reader output before and after that move | nothing live (`DataSourceRepositorySpec` covers the reader) |
| `panels/V123StripExistingGhostLayoutItemsSpec` (7) | one-time removal of leftover layout items | nothing live |
| `V117DeadOutputConfigKeysMigrationSpec` (1) | dead output setting keys renamed or dropped, with an audit table | the audit table's lock: `pipelines/PipelineRootWriteGrantsSpec` (policy `false` for USING and CHECK, `helio_privileged` may SELECT); FORCE and policy name: `RlsPolicyGuardSpec`. Stored stray `chartOptions` still round-trip: `ChartOptionsRulesSpec` |
| `V118LegacyMetricFormatMigrationSpec` (1) | old object formats mapped to strings, with an audit table | the audit table's lock: the same test. The fixture `hel1410-v118-expected-configs.json` stays (a frontend test reads it); nothing now compares it with the migration |
| `pipelines/V94OutputsMigrationSpec` (15) | panels converted to outputs; retired columns and tables dropped; `panels.kind` NOT NULL | `panels.kind` NOT NULL: `BinaryRefsMigrationSpec` "the panels table". `binary_refs_owner` policy is already asserted there. `V94OutputsMigrationDataAndRlsSpec` and `TrunkOrderSpec` stay |

## Support code

- Deleted: `V98PipelineRootsMigrationSupport.scala`.
- `V119MigrationHarness.scala`: removed `expectGuardAbort`, `v119Applied`, `assertForceOnEverywhere`, `forced`,
  `BracketedTables`, `formPanel`, the `FlywayException` import.
- `pipelines/V94OutputsMigrationFixture.scala`: removed `markdownBoundPanelId`, `invalidSlotChartPanelId`, the captures of
  the panel total, the stranded count and the metrics rows. Gained the shared rationale from the removed spec.

## Red runs of the moved checks

`red-d6.txt`: run A (write policies opened, four constraints dropped, plain `email` index, audit policies `true` and SELECT
revoked, `panels.kind` nullable) fails exactly the five moved checks (58 others pass); run B (the SELECT policy dropped)
fails the grantee check. The temporary migration as applied: `fault-d6.sql`. It was deleted after the runs.

## Stale rows

`test-suite-weights.tsv` and `test-suite-setup.tsv` keep rows for the removed classes (not edited here). `TestShards`
packs only discovered suites and looks weights up by name, so a stale row is unused; it counts only towards the median
given to unknown suites, which does not move (1.434 s, `shard-headroom.txt`).

`V98__pipeline_roots.sql` names a removed class in a comment; applied migration files are never edited.
