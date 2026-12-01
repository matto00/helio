## Skeptic Report — design gate (round 6, skeptic-design-6.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/dashboard-editor-grant-recheck/spec.md, against main e9969629ae50210b261f3af1202f6ef19dc6a4d8 (worktree HEAD = origin/main; change dir untracked). Cwd guard: READY. I treated skeptic-design-5.md and the orchestrator's summary as claims to check.

### What I verified (with evidence)

**Round 5 CR1 landed.**
- (a) tasks.md 2.1 now places the guard calls at their final D-3/D-4 positions:
  - first statement of `writeFields`'s attempt transaction, with `actor`/`site` threaded;
  - in `appendBuiltRowAction`, after `lockSource` and before the schema read and replay lookup;
  - the `DataSourceRepository` guard constructor parameter, and `dashboardId` threaded through `appendFormRow`.

  It also says `Enforced` dispatches per site: the six HEL-1889 sites keep `requireAction`, and the three new sites are `DBIO.successful(())` until 3.1. It names this stub as M1.
- (b) tasks.md 2.3 and the new "Red phase" paragraph in design.md D-7 state the red reason for every race:
  - the racer fired and the write landed;
  - the unkeyed and file-attached DELETE races answer `200` with a row; the keyed DELETE race answers `500` with no row;
  - in the CAS-retry race, attempt 2's racer fires and the stored layout is the editor's;
  - the lock probes report `55P03`.

  Being red only because the racer did not fire is reserved for M10. The parity and V150 specs are red because the function is absent.
- (c) "unchanged production code" is replaced by "production behaviour unchanged (guard calls placed, new sites no-op)".

**Does the seam produce the stated red? I traced it against the real harness.**
- **How the racer runs.** `testsupport/RaceDashboardGuard.scala`: `require` runs inside the DBIO. For an armed matching site it runs the probes, then the racer on `superDb`, both via `DBIO.from` while the write's transaction holds its connection. Only then does it delegate to `DashboardWriteGuard.Enforced.require`. So with the guard calls placed and `Enforced` a no-op for the new sites, the racer fires and the write proceeds. That is the bug-shaped red.
- **No self-deadlock, so the red cannot become a hang instead of the stated reason.**
  - **D7/D8.** The guard is the attempt's first statement and holds no lock yet, so the racer's grant DELETE/UPDATE and the CAS-retry racer's layout UPDATE on `dashboards` cannot block.
  - **D9, held lock.** At the guard, the D9 transaction holds only the `data_sources` row's `FOR UPDATE`.
  - **D9, revoke/downgrade racers.** They touch `resource_permissions` only.
  - **D9, dashboard-DELETE racer.** It cascades to `panels`. That fires V122's AFTER DELETE trigger on `panels` (it touches `dashboards`) and V149's `ON DELETE SET NULL` on `dataset_rows.submit_panel_id` (a non-FK-key column of `dataset_rows`, so no KEY SHARE on `data_sources`). None of these needs the held `data_sources` lock.
- **Keyed DELETE `500`.** After the racer commits the delete, the no-op guard passes, the insert runs, and the stamp UPDATE's FK check to `panels` finds no row: `23503`, a failed future, so `500` with nothing written. The unkeyed variant appends: `200`.
- **D9 lock probe.** It runs on `superDb` while the D9 transaction holds `FOR UPDATE` on that row. `NOWAIT` gives `55P03`, already in the red phase, as stated.
- **CAS retry.**
  - Attempt 1's racer changes `layout`, so V127 bumps the version and attempt 1's CAS misses.
  - Attempt 2 runs a new `writeFields` and fires the second racer (the revoke).
  - With the no-op, attempt 2 writes the editor's layout. The red is "stored layout equals the editor's", with two firings recorded. As stated.
- **Keyed resend race.** The guard comes before the replay lookup and is a no-op, so the replay answers `200`. The racer fired, so this is red for the right reason. M10 (guard after the lookup) gives the distinct "racer never fired" red.

**Fresh read of the whole set against main (no new blocking defect).**
- **Current guard.** `DashboardWriteGuard.scala` on main has six sites, and `Enforced` calls `requireAction` with no site dispatch. D-2's exhaustive per-site match is a contained change, and the six HEL-1889 sites are untouched.
- **Migration number.** The latest migration is V149, so V150 is free.
- **Base.** `origin/main` = HEAD = e9969629a.
- **Spec vs design.** The spec requirement and scenarios match design.md D-3/D-4/D-5: check after any held lock and before the first row change, re-checked per CAS attempt, refusal equal to the route's post-change admission answer, and owner/unchanged-editor behaviour unchanged.
- **Race-only changes.** All of them are enumerated in D-6, including the D9 dashboard-DELETE race (`200` or keyed `500` becomes `404 Panel not found`) for the owner too.
- **Non-race behaviour.** I found no change. With no concurrent grant change, the guard's actor is the admitted user under the same owner-or-editor rule, so it passes. The one RLS-visibility hazard (D9 under the form owner's context) is handled by the definer function, and it is pinned by the RLS GUARD plus mutation M7.

### Verdict: CONFIRM

### Non-blocking notes
- **Red-phase compilation of the parity spec.** If the parity spec calls `DashboardWriteAccess.currentActionDefiner` (added in 3.1), test compilation fails for the whole red run, which is the wrong red. tasks.md 2.3's "any test red for another reason is fixed before 3.x" catches this. The simplest fix is for the executor to call the function through raw SQL in the parity and V150 specs (a runtime "function does not exist" error, the stated red), or to add a Scala stub in 2.1.
- **Stub wording.** M1 ("ignores the definer result") and the 2.1 stub (`DBIO.successful(())`, which never calls the function) are behaviourally identical for every race test. When M1 is recorded in 4.1, say which form was used.
