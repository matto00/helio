## Context

Harnesses that prove row security build their own non-superuser role (`helio_app_test`, `rls_app`, `$roleName`, ...)
after Flyway, grant it schema usage and table DML, and run app queries as it (`SET ROLE` on a superuser pool, or a
LOGIN role). Production's app role is the migrating role: V129, V137 and V150 `REVOKE ALL ... FROM PUBLIC` and
`GRANT EXECUTE ... TO current_user`, so prod can call every function. Only V129, V137 and V150 revoke a function from PUBLIC today (V130 relies on V129's ACL;
V91's `FROM PUBLIC` is a table revoke). Test roles are not the migrating role, so they can
call a revoked function only if the harness grants it. Today (scan of `backend/src/test/scala` at 043285d28):
57 files grant `... ON ALL TABLES IN SCHEMA public TO <role>`; 23 add `GRANT EXECUTE ON ALL FUNCTIONS`, 8 grant one named
function (`helio_can_access_dashboard`/`_pipeline`, some only to `helio_privileged`), 28 grant none (counts are
approximate; the executor's `harness-list.md` carries the exact ones). There is no shared role/grant helper. Harnesses that
run Flyway itself as a non-superuser `helio_migration_test` (or `hel1074_`/`hel932_migration_test`) role ARE the
migrating role and already mirror prod.

## Goals / Non-Goals

**Goals:** one helper grants EXECUTE to every app-path test role; each such harness proves a V150 call works as its role;
a guard stops new harnesses from skipping the helper; the synced spec says `201`.

**Non-Goals:** migrations, production code, table/sequence grants, `helio_privileged` grants, the archived HEL-1898
design.md, migration-as-non-superuser harnesses (they are the migrating role).

## Decisions

**D1. Helper.** New `backend/src/test/scala/com/helio/testsupport/RlsTestRoleGrants.scala` (object):
- `grantFunctionExecute(conn: java.sql.Connection, role: String): Unit` runs
  `GRANT EXECUTE ON ALL FUNCTIONS IN SCHEMA public TO <role>` (role validated against `^[a-z_][a-z0-9_]*$`, else
  `IllegalArgumentException`; quoted identifier), then checks `has_function_privilege(role, p.oid, 'EXECUTE')` for every
  `pg_proc` row in schema `public` (`prokind = 'f'`) and throws naming the first function the role still cannot execute.
- `assertCanCallDashboardWriteAccess(conn, role): Unit`: in its own `SET LOCAL ROLE <role>` transaction on the given
  superuser connection, runs `SELECT helio_dashboard_write_access('hel1915-probe', gen_random_uuid())` and requires the
  result `'gone'`; rolls back, and restores the connection's prior autocommit state (harnesses keep using it). Any
  SQL error propagates (a missing grant is `42501`).
- `grantAndProve(conn, role)` = both, the call every harness at V150+ uses.
Why ALL FUNCTIONS, not per-function: it mirrors prod (the app role holds EXECUTE on every function it migrated), and a
new SECURITY DEFINER function is covered with no harness edit. Alternative rejected: per-function grants (today's ad-hoc
per-function variants) are exactly what drifts.
Why a Connection, not a Statement: the probe needs its own transaction; harness code already holds a superuser
`Connection` at the grant point (verify per harness; adapt by opening one from the harness's superuser data source).

**D2. Harness set (the rule).** A harness is in scope when test code grants table privileges to a role other than
`helio_privileged`, `postgres`, or a role that runs Flyway itself, and then runs queries as that role. The helper runs
for EVERY such role in the harness, not one per file: `PatchSetAppliedProposalsRlsSpec` and `DashboardFolderRlsSpec`
grant both `rls_app` and `rls_owner`, so both get `grantAndProve`. Starting list:
the 57 files above, minus none known; the executor re-derives it with a recorded grep
(`grep -rln "ON ALL TABLES IN SCHEMA public TO\|GRANT SELECT.* ON [a-z_]* TO" backend/src/test/scala`) and also checks
per-table grants (none found at planning; `DashboardWriteAccessSpec` is covered via `DashboardGrantFixture` ->
`TwoUserRlsApiFixture`) and records the final list with one line of reason per exclusion in `harness-list.md`.
Each in-scope harness replaces its own `GRANT EXECUTE ... TO <test role>` line(s) with `RlsTestRoleGrants.grantAndProve` at the same
point (after Flyway, after its table grants). A shared fixture/base (e.g. `TwoUserRlsApiFixture`,
`ApplyProposalSpecBase`) changes once and covers its subclasses.

**D3. Pre-V150 harnesses.** `V94OutputsMigrationSpec` (targets 93 then 118) and `V98PipelineRootsMigrationSpec`
(targets 97) may grant a role while the schema predates V150. If the grant runs before V150 exists, that harness calls
`grantFunctionExecute` only (no probe) and is listed in `harness-list.md` with its target version. The executor must
check the actual migration state at each grant point, not assume it.

**D4a. `helio_privileged` EXECUTE lines stay.** Six files grant EXECUTE on `helio_can_access_dashboard`/`_pipeline` to
`helio_privileged` (PatchSetPreviewServiceSpec, RlsPrivilegedDmlSpec, RlsSharingAwareTablesSpec, PipelineSharingAclSpec,
AuditEventRepositorySpec, AuditEventsAppendOnlySpec). They are out of scope (Non-goals) and left untouched; the guard
allows `GRANT EXECUTE ... TO helio_privileged`.

**D4. Behaviour preserved.** ALL FUNCTIONS is a superset of every per-function grant to a test role. Before switching a harness the
executor greps it for assertions that its test role is REFUSED a function (`42501`, `permission denied for function`);
any such harness is excluded with a reason rather than weakened. Scan at planning time found none for test app roles
(the existing `42501` assertions are table/ownership checks in `AuditEventsAppendOnlySpec`, `V100...`, `V122...`,
`PipelineStepsOpCheckOwnershipRequiredSpec`).

**D5. Guard.** New `backend/src/test/scala/com/helio/testsupport/RlsTestRoleGrantsGuardSpec.scala` scans
`backend/src/test/scala/**/*.scala` source text (excluding `RlsTestRoleGrants.scala` and the guard file itself, by
name; the guard also builds its patterns by concatenation so its own literals never match) and fails, naming file and
line, when (a) a file contains `GRANT EXECUTE ... TO <role>` for any role other than `helio_privileged`, or (b) PER
ROLE: for each `... ON ALL TABLES IN SCHEMA public TO <R>` with `R` not `helio_privileged`, the file has no
`RlsTestRoleGrants.` call whose argument text contains `R` (a string literal such as `"rls_owner"`, or for an
interpolated role such as `$roleName`/`${roleName}` the identifier `roleName`). The role list after `TO` is
comma-separated and parsed whole: two harnesses grant `rls_app, rls_owner` in one statement. Known limit, stated in the guard's
scaladoc: it matches argument text, not values, so a helper call with a differently-named variable holding the same
role is reported (fails closed), and a call that is never executed is not detected (the runs in D6 cover that).
Mutation proof (record, revert, never commit): (1) re-add a raw `GRANT EXECUTE ... TO helio_app_test` line to one
harness; (2) remove the helper call from a single-role harness; (3) remove only the `rls_owner` helper call from
`PatchSetAppliedProposalsRlsSpec` (or `DashboardFolderRlsSpec`). Each must turn the guard red naming that file/role.

**D6. Proof (ACs).**
- Red, committed as `.txt` before the helper's grant line exists: the helper with the probe but with neither the
  `GRANT` nor the privilege check (so the red is SQLSTATE `42501` from the call, not the helper's own exception), wired
  into a harness that has no grant today (`ApiTokenAuthSpec`), fails with SQLSTATE `42501`
  (`permission denied for function helio_dashboard_write_access`). Then add the grant: same spec green.
  That red state is a stage of the implementation, not a committed mutation.
- Green: run every in-scope harness spec (sbt `testOnly`, shards under the 600 s tool timeout, `-J-Xmx3g`, `nice`);
  record per-shard command, spec list and pass counts in `harness-runs.txt`. For a shared fixture/base, run every
  subclass spec.
- Spec text: `PanelRoutes.completeSubmit` answers `Created` unless `r.replayed` (verified in premise validation); the
  delta changes only `200` -> `201` in the delete-race scenario.

## Risks / Trade-offs

- ~57-file mechanical edit: a typo in a role name fails loudly at harness start (the privilege check), not silently.
- A harness whose role was deliberately denied a function would lose that denial: D4's per-file check guards it.
- Run time: ~57 spec files to run; sharded per C5.

## Planner Notes

- Self-approved: helper takes a `Connection`; ALL FUNCTIONS over per-function; guard as source scan (same style as
  existing source-scan guards in this repo); no migration (none needed: V150 already grants the migrating role).
- `helio_privileged` left alone: it owns V150's function and is not the subject of the ticket.
