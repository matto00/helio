## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, specs/dashboard-editor-grant-recheck/spec.md, tasks.md against main e9969629ae50210b261f3af1202f6ef19dc6a4d8. The worktree has no commits beyond main; the change dir is untracked.

### What I verified (with evidence)

**Point 1: is the definer function needed, and is V123 the right template?**
- The RLS claim is correct. `V36__rls_sharing_aware_tables.sql:186-204`: `resource_permissions` is `FORCE ROW LEVEL SECURITY`, and its SELECT policy shows a row only when the current user owns the dashboard (via a `dashboards` subquery) or is the named grantee. No later migration changes that policy (grep over every migration: only V16/V36/V37/V39/V40 touch the table). `PanelCreateBuilder.scala:74` sets `ownerId = user.id`, so an editor can own a form. `DataSourceService.ownerContext` (`:1412`) runs the append as the form owner. Under form owner A, editor B's grant row is invisible, so `DashboardWriteAccess.currentAction` (plain Slick reads) would answer `NoAccess` and refuse a legitimate submit. That would be a non-race change that real RLS shows and the superuser dev and CI setups hide.
- The definer is better justified than D-1 says. The rejected "switch context" alternative also fails if it switches to the submitter rather than the dashboard owner: public rows (`grantee_id IS NULL`) are visible only to the dashboard owner, so `NoAccessPublic` and `NoAccess` cannot be told apart. D9's mapping needs that distinction (`404 Dashboard not found` vs `404 Panel not found`).
- V123 is the wrong template. V123 creates, calls and drops a one-shot function (`V123:44-97`) and never handles EXECUTE. The precedents for a persistent definer function that the app pool calls are V129 (`:24-26`, `:75-93`) and V137 (`:32-35`, `:60-76`). Both run `REVOKE ALL ... FROM PUBLIC` and then `GRANT EXECUTE ... TO current_user` *before* the re-own, because afterwards the migrating role cannot change the ACL. Both also grant explicit table SELECT to `helio_privileged`. D-1 says "V123's exact bracket" and also "EXECUTE as the existing `helio_can_access_dashboard` helper has it". That helper never revokes, so the second phrase means PUBLIC EXECUTE on a definer function that takes an arbitrary user id. These two instructions conflict. See CR1.
- Tests cannot see the migration's production shape. `FormSubmitEditorRlsSpec.scala:85-92` grants `EXECUTE ON ALL FUNCTIONS` to `helio_app_test` and `SELECT ... ON ALL TABLES` to `helio_privileged`, and the fixture migrates as superuser. Both hide an ACL or grant mistake in V150. The repo already has the right spec shape: `V137LockPipelinesMigrationSpec.scala:18-55` runs Flyway as the non-superuser `helio_migration_test` and asserts `prosecdef`, the owner and `has_function_privilege` for PUBLIC and for the migrating role. D-7 lists only "the Flyway migration specs (V150)", with no such spec. The risk row's mitigation is "same bracket as V123, which deployed to prod", which is an analogy, not a test. This is exactly the failure class in MISTAKES.md "RLS policies never run in dev or CI". See CR2.

**Point 2: guard placement**
- `DashboardFieldWriteOps.writeFields` (read in full) takes no lock before its first UPDATE: the CAS, or the rename when no layout is supplied. `ctx.withUserContext` is `(setUserVar andThen action).transactionally` (`DbContext.scala:50-51`). So guard-first runs after the `SET LOCAL` and before any row change, and "after any lock it already takes" is literally met. HEL-1889 placed D2 the same way (archived design.md lines 72 and 88: guard first, no probe).
- A guard after the CAS would not narrow the race. The revoke is a DELETE on `resource_permissions`, which has no FK to `dashboards` (HEL-1889 design line 63), so the dashboard row lock does not serialize it. Placing the guard after the CAS also misses the `LayoutMoved` branch, which D-3 correctly notes.
- `LayoutCasRetry.run` (read in full) calls `attempt` once per attempt. Both `DashboardWrites.applyUpdate:63` and `AutoLayoutService:103` call `writeFields` inside the attempt, so each attempt is a new transaction and gets a new guard. The claim holds. When `expected` is set and already differs from the version read at admission, `run` answers `LayoutConflict` before any attempt. That is unchanged, and correctly it is not listed as a change.
- D9: `appendBuiltRowAction` order on main (`DataSourceRepository.scala:731-790`) is `lockSource`, then the schema read, then the keyed `lookup`, then `appendFresh`. Putting the guard between `lockSource` and the schema read satisfies the AC.
- The lane note is verified. `PanelService.submitForm:121-133` runs `findById` and `authorizeEditorOnDashboard` before `appendFormRow`, so a resend after a committed revoke never reaches the replay lookup. Guard-before-lookup changes only the race.

**Point 3: refusal mapping against admission today**
- D7: `DashboardService.update:216-230`. `findById` returns `None` → 404 "Dashboard not found". Owner proceeds. Otherwise `requireAccess`: `Left` → 404 "Dashboard not found", `Viewer` → 403 `ViewOnly`. `AccessCheckerImpl:70-79`: a signed-in caller with no named grant gets `NotFound(notFoundMessage)` even on a public dashboard. So D-5's D7/D8 mapping (Viewer → 403, everything else → 404 "Dashboard not found") reproduces admission. Audit happens only on `Right`.
- D8: `AutoLayoutService.authorizeEditor` has the same shape. Audit fires only on `Written` inside the attempt.
- D9: `PanelRepository.findById:148-188` admits a signed-in caller through `publicPred`. So on a public dashboard the panel is found and `authorizeEditorOnDashboard` answers 404 "Dashboard not found". On a private dashboard after a revoke, the panel is not found and the answer is 404 "Panel not found". D-5's D9 split matches.
- `FormSubmitErrorMasking.forNonOwner` passes `Reason.Other` through unchanged. The refusal therefore has to carry `Reason.Other` (the default) to keep admission's body. See the notes.
- One race-only answer change is missing from D-6. See CR3.

**Point 4: can each test fail?**
- M7 really catches an RLS-dependent predicate. Under form owner A (an editor), A sees the `dashboards` row through `helio_can_access_dashboard`, but not B's grant or the public row. The plain predicate would answer `NoAccess`, so the second-editor GUARD goes red.
- M6: the NOWAIT probe on `data_sources` succeeds if the guard runs before `lockSource`. Real.
- M10: when the lookup runs first, it replays and never reaches the guard. The racer does not fire, the "racer fired" assertion fails, and the test goes red. Real.
- M8: valid in principle, but `writeFields` has no attempt number, so the mutation mechanism needs to be stated (non-blocking).
- None of M1-M10 would catch a broken V150 ACL or ownership bracket, because every harness migrates as superuser (CR2).

### Verdict: REFUTE

The core design holds up: the definer is justified, the placements are defensible, and the D-5 mapping matches admission. Three revisions are required before execution.

### Change Requests

1. **D-1, Migration Plan, Risks: replace the V123 template with V129/V137, and resolve the EXECUTE contradiction.** V150 must follow `V129__lock_panels_for_deletion.sql:75-93` / `V137:60-76`:
   - `REVOKE ALL ON FUNCTION helio_dashboard_write_access(text, uuid) FROM PUBLIC`.
   - A dynamic `GRANT EXECUTE ... TO current_user`, **before** the `GRANT CREATE` / `ALTER FUNCTION ... OWNER TO helio_privileged` / `REVOKE CREATE` re-own.
   - Explicit idempotent `GRANT SELECT ON dashboards, resource_permissions TO helio_privileged`.

   Delete "EXECUTE as the existing `helio_can_access_dashboard` helper has it". That helper is PUBLIC-executable, and copying its ACL is a second, conflicting reading of the same instruction. Also state the function language (`sql` or `plpgsql`), along with the existing `STABLE`, `SECURITY DEFINER`, `SET search_path` and `SET row_security = off`.
2. **D-7 and tasks 3.1/4.x: add a V150 migration spec in the shape of `V137LockPipelinesMigrationSpec`, plus a mutation.**
   - Run Flyway as a non-superuser, NOBYPASSRLS schema owner (`helio_migration_test`).
   - Assert: `prosecdef = true`; owner `helio_privileged`; `has_function_privilege('public', ...)` false and the migrating role true; `proconfig` includes `row_security=off` and `search_path=pg_catalog, public`.
   - Then call the function as a NOBYPASSRLS role under a third user's `app.current_user_id`, and assert it returns `editor` for a grant that role cannot see.
   - Add a mutation, e.g. drop the `ALTER FUNCTION ... OWNER TO` line. It must turn this spec red (a 42501 from the `row_security = off` tripwire, or the wrong owner).

   The listed specs cannot catch this. `FormSubmitEditorRlsSpec:85-92` and the race fixtures migrate as superuser and blanket-grant EXECUTE and all-table SELECT. So in this design, the one production-only failure class (MISTAKES.md "RLS policies never run in dev or CI": Flyway as `helio`) is currently covered by analogy alone.
3. **D-6 and D-7: list and test the missing race-only answer change, a form submit racing a dashboard DELETE.**
   - Today: `appendFormRow` never re-reads the panel or dashboard inside its transaction, and the form owner's data source outlives the dashboard. So a submit, by the owner or an editor, that passes admission before a dashboard delete commits still appends a row, can arm an auto-run, and answers `200`.
   - After the change: the guard reads `'gone'` → `DashboardGone` → `404 Panel not found` (panels cascade-delete with the dashboard, `V2__cascade_delete.sql`). This applies to the dashboard owner too, not only to "an editor revoked/downgraded" as D-6 item 1 says.

   The driver constraint requires every race-only answer change to be stated. Add it to D-6 as item 4 and to the PR text. Add a RED race test: the armed racer deletes the dashboard at the `FormSubmit` guard; the response is `404 Panel not found`; there is no new dataset row, no debounce row and no audit row. D7/D8 have no change here (`writeFields` already answers `NotFound` → 404 "Dashboard not found" on a deleted row). Say so in D-6 so the reader does not have to work it out.

### Non-blocking notes
- proposal.md Impact says `DashboardService` (mapping only), but D-5 puts the mapping in `DashboardWrites` and `AutoLayoutService`, and `DashboardService.update` needs no change. Align the two.
- D-5 / D9: say explicitly that the refusal's `FormSubmitError` carries `Reason.Other`, so `FormSubmitErrorMasking.forNonOwner` passes it through unchanged (it rewrites `FieldErrors`, `RowLimit` and `SourceKind`).
- D-7 M8: `writeFields` has no attempt index. State the mechanism, e.g. a mutation that runs the guard only when `layout.expectedVersion == initial.layoutVersion`, or a counter local to the test.
- The mutation list skips M4. Renumber or note why.
- `DashboardGrantFixture.stateOf` does not read the dashboard's `name` or `appearance`, which D-7 says the D7 race tests assert. Extend it.
- `appendBuiltRowAction` has a test caller (`DatasetRowSubmitKeyRepositorySpec.scala:128`, positional arguments plus `lookupFirst = false`). Give the new `writeCheck` parameter a default, or update that call.
- D8, existing race behaviour this change does not touch: on a retry attempt, `panelRepo.findAllByDashboardId(dashboardId, Some(user), ...)` runs before `writeFields`. A revoke landing between attempts can therefore produce today's 400 "Panel ... does not belong" before the guard runs. This is not a regression from this change. Note it in design.md so a reviewer does not mistake it for one.
