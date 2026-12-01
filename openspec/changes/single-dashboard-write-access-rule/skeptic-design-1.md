## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 5e6f512ac55932382be03530eadfb52dbefd4c6f (the change dir is untracked; no code changes yet).
Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/single-dashboard-write-access-rule/HEL-1914`.

### What I verified (with evidence)

**(a) All six HEL-1889 sites run on the privileged pool, where the V150 owner's EXECUTE is held: TRUE.**
- Call sites read directly: `PanelPatchOps.scala:47` (the guard sits inside `action`, run by `ctx.withSystemContext(action.transactionally)`);
  `PanelRepository.scala:232` (inside `ctx.withSystemContext(...)`); `PanelMutationRepository.scala` duplicate/batchUpdate/insertBatchPlaced
  (each `ctx.withSystemContext(action)`); `DashboardContentsOps.scala` replaceContents (`ctx.withSystemContext(action)`).
- `DbContext.withSystemContext` = `privilegedDb.run(action.transactionally)`. `application.conf:106` sets the privileged stanza's
  `connectionInitSql = "SET ROLE helio_privileged"`. V150 ends with `ALTER FUNCTION ... OWNER TO helio_privileged`, so the caller is the owner.
- Test fixtures that exercise these sites: `TwoUserRlsApiFixture` (the base of `DashboardGrantFixture`) uses `newPool(Some("helio_privileged"))` -> `SET ROLE helio_privileged`;
  `LockRaceSupport`/`LayoutStripDbSupport` use `SET ROLE helio_privileged` with that role created `BYPASSRLS` (LayoutStripDbSupport:31) and migrate to latest (`flyway(None)`);
  the patch-set/undo fixtures `SET ROLE helio_privileged`. The remaining fixtures are superuser `DbContext(db, db)` or `(appDb, superDb)`.
  The one fixture with a NOBYPASSRLS `helio_privileged` (`ProductUsageRepositoryRoleSpec`) exercises no panel writes.
  I also scanned the pinned-target migration specs (`Some("1xx")`/`target(`) for panel-write calls. The one match (`V94OutputsMigrationSpec`) was a false positive on the word "duplicate".
- `DashboardWriteAccessParitySpec` already calls the function through `ctx.withSystemContext` on this fixture (`asPrivileged`), so the function is already known to run on that connection.

**(b) The Slick predicate and V150 are semantically equivalent: TRUE.**
- Both branch the same way: missing row -> gone; owner -> owner; named grant -> editor/viewer; public viewer grant -> no_access_public; otherwise no_access.
  I compared `DashboardWriteAccess.scala:39-56` with the V150 body.
- V16: `role VARCHAR(20) NOT NULL CHECK (role IN ('viewer','editor'))` and `CONSTRAINT unique_grantee_per_resource UNIQUE (resource_type, resource_id, grantee_id)`.
  No later migration alters either; I grepped V36, V37, V39, V40 and V150, the only other files that mention `resource_permissions`. So V150's `ORDER BY (role='editor') DESC LIMIT 1` cannot diverge from Slick's unordered `headOption`.
- `dashboards.owner_id` is `UUID NOT NULL` (V10), so the NULL-owner corner case does not arise.

**(c) No refusal answer changes: TRUE, with the one caveat the design already names.**
- The same `DashboardAccess` variants reach the same `DashboardWriteAccessRevoked(a)`, and no other production code calls `currentAction`. My grep found references only in the guard and the parity spec.
- One edge is real: an invalid (non-UUID) actor id. The Slick predicate throws `IllegalArgumentException` while building the DBIO, and some services map that to 400. The function would instead raise a PSQL 22P02 inside the transaction.
  Design D2 says this cannot be reached from an authenticated `users.id`, and makes any reachable case an ESCALATION. That handling is adequate.

**(d) The red/mutation plan discriminates: mostly TRUE.**
- M1 (CASE returns 'editor'): `DashboardWriteGrantRaceSpec` has "refuse an editor downgraded to viewer with 403" for all six `WritePaths` (lines 53-57).
  On unmodified code it stays green, because the sites use Slick. After the move it turns red. This pair genuinely discriminates.
- M2: site-scoped bypass. The HEL-1889 race spec goes red and the HEL-1898 race spec stays green. It discriminates.
- M3 (no_access_public -> no_access): four panel paths have `publicRace = true` and expect "Dashboard not found". The fixture's `notFound` is "Panel not found" / "Panel '<id>' not found", so the spec catches the mutation.
- M4 (gone -> owner): see non-blocking note 1. It may well survive in the unedited specs.

**(e) Every named spec exists: TRUE.** All nine D4 paths are present under `backend/src/test/scala/com/helio/`, and there are 23 `*RlsSpec*`/Rls-fixture files.

**Planning-artifact quality.**
- No TODO/TBD placeholders.
- Proposal, design and tasks agree with each other.
- Both ACs are covered: (1) D1/D3 with tasks 2.x/3.1; (2) D4 with tasks 1.2/3.2/3.4.
- No migration. `skip_specs: true` is confirmed in `.openspec.yaml`.
- Keeping `DashboardWriteSite` is justified: `RaceDashboardGuard` arms its racers by site.

### Verdict: CONFIRM

### Non-blocking notes
1. **M4 may stay green against the unedited specs.** The only unedited spec that reaches the gone path is `PanelWriterLockOrderRaceSpec:68-72`.
   Its `notFound` accepts `NoSuchElementException("Panel ... not found")` as well as `DashboardWriteAccessRevoked(DashboardGone)`. If gone is mutated to owner, `batchUpdate` falls through to the item loop and still passes.
   Give M4 the same "record honestly if no unedited spec catches it" clause that M3 has. The new `DashboardWriteAccessSpec` (gone state) will catch it, so record which spec it was.
2. **Task 1.1 enumeration.** The grep terms will match `DashboardWriteAccessRevoked` (`PanelPatchSingleTransactionGuardSpec`), but they may miss `DashboardPatchFormGuardRoutesSpec`, which reaches the guard only through `DashboardFormFixture`.
   Add `DashboardPatchFormGuardRoutesSpec`, `PanelPatchSingleTransactionGuardSpec`, `DashboardDeleteRacesPanelDeleteSpec`, `ReplaceContentsLayoutRaceSpec` and `OutputDeleteRacesPanelCreateSpec` to the before/after list. The full `testFull` in 3.4 covers them anyway.
3. Accepted as the design states: V150's header comment will still name the deleted predicate and the parity spec. Do not edit V150.
