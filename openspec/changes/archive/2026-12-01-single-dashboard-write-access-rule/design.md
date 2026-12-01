## Context

`DashboardWriteGuard.Enforced.require` (backend/.../persistence/dashboards/DashboardWriteGuard.scala) dispatches on
`DashboardWriteSite`: the six HEL-1889 sites (PanelPatch `PanelPatchOps.scala:47`, PanelDelete `PanelRepository.scala:232`,
PanelDuplicate `PanelMutationRepository.scala:81`, PanelBatchUpdate `:157`, PanelBatchCreate `:190`, ContentsReplace
`DashboardContentsOps.scala:68`) call `DashboardWriteAccess.requireAction` (Slick reads of `dashboards` and
`resource_permissions`); the three HEL-1898 sites (DashboardPatch, AutoLayout, FormSubmit, `DashboardFieldWriteOps.scala:65`
and the form-submit append) call `requireActionDefiner`, i.e. `SELECT helio_dashboard_write_access(...)` (V150).
`DashboardWriteAccessParitySpec` asserts the two agree for six states on three connections.

All six HEL-1889 sites run inside `ctx.withSystemContext` (privileged pool: `SET ROLE helio_privileged`, BYPASSRLS),
after their own row locks, before their first row change. V150 is owned by `helio_privileged`, so the owner's EXECUTE
privilege covers these call sites in production and in the RLS fixtures (`TwoUserRlsApiFixture` privileged pool also
`SET ROLE helio_privileged`); the parity spec already exercises the function on the privileged pool.

## Goals / Non-Goals

**Goals:** every `DashboardWriteSite` reaches the one V150 function; the Slick predicate is gone; the parity spec becomes a
direct test. **Non-Goals:** any behaviour, refusal-answer, lock-order, check-position or pool change; editing V150;
a V151 migration.

## Decisions

### D1 Route all sites to the function; delete the Slick predicate

`Enforced.require` ignores `site` for the check (all nine sites call `DashboardWriteAccess.requireAction`). In
`DashboardWriteAccess`, the function-backed implementation takes the plain names: `currentAction` (the `sql"SELECT
helio_dashboard_write_access($dashboardId, $userId::uuid)"` mapping, unchanged, including the `IllegalStateException`
on an unknown answer) and `requireAction`. The `*Definer` names and the Slick body, and the now-unused
`dashboardsTable`/`permTable` vals and imports, are deleted. Scaladoc on `DashboardWriteAccess`, `DashboardWriteGuard`
and `DashboardWriteSite` is updated to say one function serves every site (no ticket-ref-only comments; keep the WHY).
The `site` parameter and `DashboardWriteSite` enum stay: `RaceDashboardGuard` (unedited test support) arms racers by
site, and logs/tests use it.

Alternative rejected: keep both names, make `requireAction` delegate to `requireActionDefiner`. Two names for one thing
is exactly the duplication this ticket removes.

### D2 Equivalence argument (why this is behaviour-preserving)

Both implementations compute: dashboard row absent -> `gone`; owner -> `owner`; named grant -> `editor` if role is
`editor`, else `viewer`; else public viewer grant (`grantee_id IS NULL AND role='viewer'`) -> `no_access_public`; else
`no_access`. Differences checked and found inert:
- Ordering: V150 orders `role='editor'` first among named grants, Slick takes `headOption` unordered. V16's
  `UNIQUE (resource_type, resource_id, grantee_id)` allows at most one named grant per user, so they cannot diverge.
  Role is constrained to `viewer|editor` (V16 CHECK).
- Visibility: Slick reads on the privileged (BYPASSRLS) pool; the function reads with `row_security = off` as
  `helio_privileged`. Both see every row.
- Snapshot: Slick issues up to three statements (each its own READ COMMITTED snapshot); the function evaluates within
  the calling statement's snapshot. Same position in the transaction (after the locks, no `FOR SHARE`), so the race
  window is unchanged; the single snapshot can only remove an intra-check mix, not add one. Timing-only, no response
  change.
- Invalid user id: Slick called `UUID.fromString` eagerly (an `IllegalArgumentException` at DBIO build), the function
  casts `::uuid` in SQL. `actor.id.value` always comes from an authenticated `users.id` UUID, so no reachable input
  differs. If the executor finds any caller that can pass a non-UUID actor id, that is an ESCALATION, not a fix.
- EXECUTE: the six sites run as `helio_privileged`, the function owner. If any site is found NOT to run on the
  privileged pool (or in any fixture/role where EXECUTE is not held), stop and escalate.

### D3 Parity spec -> direct test

Rename `DashboardWriteAccessParitySpec` to `DashboardWriteAccessSpec` (same package) and assert, for the same six
states, that `DashboardWriteAccess.currentAction` on the privileged pool equals the expected state, and that the raw
function call equals it on the superuser, the privileged pool and the NOBYPASSRLS app pool under an unrelated user
(`userC`), exactly the connections the parity spec covered. No other spec file is edited.

### D4 Verification plan (no behaviour change)

Spec list (unedited; executor confirms each path exists and lists any further spec that references `DashboardWriteGuard`,
`DashboardWriteSite`, `DashboardWriteAccess` or `helio_dashboard_write_access`):
`services/panels/DashboardWriteGrantRaceSpec`, `services/panels/DashboardPatchFormGrantRaceSpec`,
`persistence/panels/PanelWriterLockOrderRaceSpec`, `services/panels/PatchSetGrantRecheckSpec`,
`services/panels/DashboardWriteGuardRoutesSpec`, `persistence/dashboards/DashboardLayoutRepairRlsSpec`,
`services/dashboards/DashboardServiceLayoutPolicySpec`, `persistence/V150DashboardWriteAccessMigrationSpec`,
`api/http/ExistenceNotLeakedRoutesSpec`, `DashboardPatchFormGuardRoutesSpec`, `PanelPatchSingleTransactionGuardSpec`,
`DashboardDeleteRacesPanelDeleteSpec`, `ReplaceContentsLayoutRaceSpec`, `OutputDeleteRacesPanelCreateSpec`, and every `*RlsSpec*.scala` under `backend/src/test` (these run on
`helio_app_test` NOBYPASSRLS / `helio_privileged` pools; V150's spec migrates as a non-superuser role).
- Baseline: run the list on the unmodified branch (main 5e6f512ac); record per-file pass/fail counts.
- After: same list, same counts (the parity spec's count moves to `DashboardWriteAccessSpec`).
- Full `sbt testFull` in shards under the 600 s tool timeout, plus the Scala quality check and pre-commit gates.

### D5 Red proof for a refactor (mutations, recorded, never committed)

Red-first (committed as `.txt` before implementation): on the UNMODIFIED code, apply M1 (V150 body: the `CASE` returns
`'editor'` for a non-editor role) and run `DashboardWriteGrantRaceSpec`: the HEL-1889 downgrade-to-viewer tests stay
GREEN, proving the six sites do not consult the function yet. After the move, the same M1 must turn those tests RED.
Further mutations after the move, each against unedited specs:
- M2 (call site): `Enforced.require` returns `DBIO.successful(())` for the six HEL-1889 sites only -> HEL-1889 race spec
  red, HEL-1898 race spec green.
- M3 (function): `no_access_public` branch returns `no_access` -> a spec that distinguishes the public-grant refusal
  (`ExistenceNotLeakedRoutesSpec` or the race spec's public case) goes red; if none does, record that honestly.
- M4 (function): the `gone` branch returns `owner` -> record honestly which spec catches it (likely only
  `DashboardWriteAccessSpec`'s gone state; `PanelWriterLockOrderRaceSpec` also accepts a `NoSuchElementException`).
Mutating V150 changes its Flyway checksum: run mutations only against embedded/fixture databases, never with the lane
DB or any shared DB migrated from the mutated file; revert with `git checkout -- <file>` and confirm `git status` clean.

## Risks / Trade-offs

- [V150's header comment names the Slick predicate and the parity spec, now gone] -> V150 must never be edited (Flyway
  checksum, shared dev DB); the Scala scaladoc states the current truth. Accepted stale comment.
- [A fixture whose privileged pool lacks EXECUTE] -> unedited specs would fail loudly; treat as an escalation (D2).

## Planner Notes

- Self-approved: no V151; rename of the parity spec file (D3); keeping `DashboardWriteSite` and the `site` parameter.
- Lane DB `helio_hel1914` (JDBC URL form) for any server or DB-touching gate; no live model call.
