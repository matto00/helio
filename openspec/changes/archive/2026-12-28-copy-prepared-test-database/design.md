## Context

`VerifiedEmbeddedPostgres.start(builder)` is the only place a backend test starts Postgres (HEL-1445 guard). 393 test files name it; about 880 classes reach it, many through shared traits. zonky 2.0.7 runs `initdb` whenever `cleanDataDirectory` is true, starts the postmaster with server settings as `-c` arguments, and deletes the folder on `close()` only when `cleanDataDirectory` is true.

Trial (evidence/trial-*.txt; shard 0 of 12, two runs per mode, order off/on/off/on, two test processes):

| | today | copy |
|---|---|---|
| start + migrate, one class (median) | 915 ms | 185 ms (46 copy, 107 start, 32 no-op migrate) |
| setup, 64 classes passing in both modes | 73.5 s | 44.4 s (-39.6%; pairs -40.3%, -38.8%) |
| test time of those classes | 165 s | 181 s |
| once per process | - | 1.2-1.6 s to build |

The rise in test time is mostly `DraftPreviewHeapSpec` (+9.7 s on a 90-108 s class, noisy); the other 63 rise by about 6 s in total (median 0.056 s a class). Net saving is therefore lower than the setup figure. With every compared class counted it is 13.3 s: 18% of setup time, 5.6% of setup plus test time. Without the heap class it is about 23 s. The setup figure is the one the go/stop rule names (a third); the net figure is reported next to it everywhere, the PR included. The heap class was slower on a copy in both pairs, so its cause is an open item: task 4.2 repeats that class alone, three runs per mode, and either finds the cause or shows the spread covers it. 13 of the 64 classes (`TwoUserRlsApiFixture`, which sets `track_functions`) did not use the copy in the trial, and do in this design. The data folder is 47 MB; `/tmp` peaked no higher than before.

65 classes failed on a copy only, and at least two (`PipelineStepsOpCheckSeededRowsSpec`, `UserTierMigrationSpec`) **passed without testing anything**, because a staged migration does nothing on a migrated database. The second kind is the danger in this change.

## Goals / Non-Goals

**Goals:** less setup per class; each class keeps its own server, roles, settings and rows; a copy is provably the same as a migrated database; no path to an old, half-written or unclean copy; no vacuous migration test.

**Non-Goals:** sharing a server between classes; a copy that outlives the process; product code; CI group counts; new weights.

## Decisions

**D1. The prepared folder lives for one test process.** Built on first use from that process's own classpath with that process's own Postgres binary, in its own new temporary folder, and deleted by a JVM shutdown hook. Nothing is looked up on disk, so an old copy, another worktree's copy or another process's half-written copy cannot be found at all, and no cache key is needed. Rejected: a shared cache keyed on migrations, binary and setup code. It would save another 1.3 s per process (about 12 processes in CI, on separate machines where a cache could not be shared anyway) and would bring locking, keys and cleanup.

**D2. Build, then check, then use.** `PreparedCluster` (new file in testkit): start zonky with `cleanDataDirectory=false` in a fresh folder, run Flyway exactly as the specs do (user and database `postgres`, `classpath:db/migration`), `close()`. zonky logs and swallows a failed stop, so the build then requires: no `postmaster.pid`, and `DBState` in `global/pg_control` (32-bit little-endian at offset 16) equal to 1 (`DB_SHUTDOWNED`). Any failure throws, deletes the folder unless its server cannot be confirmed stopped (the existing `cleanUpFailedStart` rule), and publishes nothing. The builder of the folder is ownership-checked like any other start (built through `startWith`), because a port collision during the build could otherwise migrate someone else's cluster. A failed build fails the class that asked; the next class tries again.

**D3. Copy per attempt.** Inside `startWith`, each attempt copies the prepared folder into its own new directory with file permissions, without `epg-lock`, `postmaster.opts` and `postmaster.pid`: `cleanUpFailedStart` reads those files to decide whether a server was launched. Then start with `cleanDataDirectory=false`, and set zonky's private final field back to true by reflection so `close()` and zonky's own shutdown hook delete the class's folder as today. If the field is missing (library update) the start fails loudly, closes its server and deletes its folder. Ownership check, retry and cleanup stay as they are.

**D4. `start` copies, `startEmpty` does not.** `startWith` (the test seam) stays empty by default; only `start` asks for a copy. About 60-75 files keep their own cluster against about 320 that do not, so the common case is the default and needs no edit. A new class gets the copy without knowing about it. Server settings (`setServerConfig`) are start arguments and work on a copy. Locale settings only act at `initdb`, so `setLocaleConfig` with `start` is rejected by the guard.

**D5. Who keeps an empty cluster: found by a census, not by grep.** A class may use the copy only if, on today's code, the first change to its cluster is a complete migration of database `postgres` by user `postgres` in one go. The census runs the whole suite once on today's code with Postgres's own statement log on (`log_statement=all`, `log_connections`, one log folder per class; throwaway patch; `ddl` is not enough: it hides `DO` blocks, in which many specs create roles, and the history inserts) and derives from the server's log, per class: which databases were migrated, by which role, in how many migrate calls, and what DDL came first. Before the full run the derivation is proven on known classes: a plain one, a staged one that passes on a copy (`UserTierMigrationSpec`), one that creates a role in a `DO` block first, one that migrates as another role, one that never migrates. Classes that break the rule, or never migrate, go on the list. A normal run does not see every class: some start a database only when a variable is set (`LoginTimingMeasurementSpec`) or are cancelled. So every file that calls `start(` is matched to a census record, and a file without one is classified by reading it, with the reason noted. "First change" means any statement before the migration other than SET, SHOW or SELECT. `log_parameter_max_length` is small, so large-row specs do not fill the disk. Cancelled classes are listed one by one, because they may share a fixture whose file has a record. Raw logs are deleted after each shard's table is derived. The result is cross-checked against the 65 failures of the trial, the two known vacuous passes, and a source search for `.target(`; every disagreement is explained. Classes with no migration at all (tests that use Postgres as an external SQL source) stay empty, because Helio's tables would be foreign to them.

**D6. Guard.** Extend the existing source scan (no second tree walk pattern, runs in well under a second):
- the files that call `startEmpty` must equal a list in the testkit, each entry with a reason; an unlisted file and a stale entry both fail;
- a file whose code calls Flyway's `.target(` must call `startEmpty` itself, or be listed with the listed file that starts its database;
- a file may not call both `startEmpty` and plain `start(`, unless its list entry says so with a reason: otherwise its staged migration could run on the copy;
- the existing wrapped-start rules (token allowlist, chained `.start()` in the builder argument) cover `startEmpty(` exactly like `start(`;
- `setLocaleConfig` inside `start(` is rejected.
Known gap, stated in the guard's comment: a class can still create a second database and migrate it in full.

**D7. Equality spec.** Start one copy and one `startEmpty` cluster, migrate both as specs do, and compare catalog dumps by name (no OIDs): role attributes, memberships and per-role/database settings; database and schema owners and ACLs, encoding, collation and ctype; relations with owner, ACL, RLS and FORCE flags, options; columns with type, default, nullability, ACL; constraints; indexes; policies with roles, command, USING and CHECK; functions with definition, SECURITY DEFINER, settings, ACL; triggers; views; types and enum labels; extensions; default ACLs; sequences with owner, parameters, last value and `is_called`; comments; `pg_settings` except the values that name the instance (port, data directory and paths); row counts and contents of every table the migrations fill (except columns that hold the time of the run); `flyway_schema_history` without time columns. Each section must be non-empty, or be on a short explicit list of sections that are empty in both. Then planted differences on a copy (drop a policy, `NO FORCE`, revoke a grant, `BYPASSRLS`, a role setting, `nextval`, a changed history checksum) must each be reported in the right section.

**D8. Isolation spec.** Two test classes run one after the other through ScalaTest inside the spec, in both orders. Each checks that its server has none of the marks of the other and then leaves marks: a row, a table, a role, `ALTER ROLE SET`, `ALTER SYSTEM`, a policy dropped. The prepared folder's content hash is unchanged afterwards. Red proof: make the copy step hand out the prepared folder itself, or a shared folder, and record the failure.

**D9. Planted build faults**, each a test through the `PreparedCluster` seam: migration fails half-way; server still running; server stopped with `-m immediate` (asserting `postmaster.pid` is absent, so the DBState check is what refuses it); two builds at the same time with different migration sets, each copy holding only its own history; a class that ends or fails leaves no folder.

## Risks / Trade-offs

- [A migration test passes on a copy without testing] → D5 census plus D6 guard.
- [Copy differs in RLS] → D7, with planted differences.
- [Reflection on a zonky private field] → fails loudly; covered by a test that the folder is gone after `close()`.
- [A killed process leaves the prepared folder (47 MB) and its open copies] → SIGTERM runs the hooks; after SIGKILL the leftovers are as today plus one folder. Not swept: another live process may own any folder found.
- [Running one class alone gets slower by about 0.5 s] → accepted.
- [CI weights go out of date] → groups stay valid but less even; say so in the PR. Regenerate `test-suite-setup.tsv` and `test-suite-weights.tsv` from CI runs after the merge (the generator's floor of 1.0 s setup per class also needs a new measured value).

## Migration Plan

One PR. Rollback: revert, or point `start` at `startEmpty`.

## Open Questions

None for the owner.
