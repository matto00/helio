## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/dashboard-editor-grant-recheck/spec.md, against main e9969629ae50210b261f3af1202f6ef19dc6a4d8 (worktree HEAD = main; change dir untracked). I read the code myself. I treated rounds 1-4 and the orchestrator's summary as claims to check.

### Round 4 items: did they land?

- **CR1(a) landed.** D-6 item 4 now gives two answers for today:
  - unkeyed JSON and file-attached: `200`;
  - keyed: `500` from V149's FK (`23503`), nothing written.
  - After the change, both answer `404 Panel not found`.
  - Re-verified:
    - `V149__dataset_rows_submit_key.sql:13`: `submit_panel_id TEXT NULL REFERENCES panels(id) ON DELETE SET NULL`. The FK is not deferrable.
    - `DataSourceRepository.scala:753-758`: the stamp UPDATE runs after the insert.
    - `DataSourceService.appendFormRow` recovers only `isSubmitKeyConflict` (`23505`).
- **CR1(b) landed.** D-6 item 1's D9 list now includes the keyed `500`, scoped to the dashboard-DELETE race.
- **CR1(c) landed.** D-7's DELETE race now runs unkeyed and keyed variants, each for the owner and for an editor, with stated red reasons (`200` + row; `500`, no row).
- **Note 1 landed.** The CAS-retry editor layout must differ from the racer's.
- **Note 2 landed.** D-5 recovers outside `ctx.withUserContext(...)(... .transactionally)`, never inside the DBIO.

### Fresh verification (ground truth)

- **`withUserContext`.** `DbContext.scala:50-51` = `db.run((setUserVar(userId) andThen action).transactionally)`. So D-3's "guard after the `SET LOCAL`, inside the attempt's transaction" and D-4's single-transaction order are accurate.
- **`writeFields`.** `DashboardFieldWriteOps.scala:31-65` takes no lock before the CAS or rename UPDATE. `LayoutCasRetry.run` makes a new `writeFields` call (a new transaction) per attempt. With a supplied `expected` that does not match the admission read, it answers `409` before any attempt, so D-6 item 2 is race-only as stated. D-3 holds.
- **`appendBuiltRowAction`.** Order at `DataSourceRepository.scala:779-792` is `lockSource` → schema read → (keyed) lookup → `appendFresh`. D-4's guard slot is between `lockSource` and the schema read. That makes D-6 item 1's list of displaced in-transaction answers complete: `200` append/replay, `409` KeyConflict, `400` FieldErrors/RowLimit, `404` source-gone, and the keyed `500` (DELETE race only).
- **D9 refusal mapping.** `PanelRepository.findById:148-188` admits only by dashboard owner, named grant, or public-viewer grant. It never admits by panel ownership. `PanelService.authorizeEditorOnDashboard:347-355` answers `Left` → `404 Dashboard not found` and `Viewer` → `403 ViewOnly`. So after a committed change:
  - revoke → `404 Panel not found`;
  - public-only → `404 Dashboard not found`;
  - downgrade → `403`;
  - delete → `404 Panel not found`.

  This equals D-5. It also holds for a revoked editor who owns the form panel.
- **D7 mapping.** `DashboardService.update:218-226` gives `404 Dashboard not found` for both `findById` `None` and `requireAccess` `Left`. That equals D-5.
- **File-attached path.** `PanelFormFileSubmission.submitFormWithFiles` turns `Success(Left)` into an immediate `removeStored`, so D-5's "refusal as a value, not a failed future" lands in the cleanup branch as claimed.
- **Callers.**
  - `writeFields` is called at `DashboardWrites.scala:63` and `AutoLayoutService`.
  - `appendFormRow` is called at `PanelService.scala:133` and `PanelFormFileSubmission.scala:62`.
  - `new DataSourceRepository(...)` is constructed only at `Main.scala:133` and `DraftPreviewStandIns.scala:24`. The constructor's existing second parameter (`locks`) is defaulted, so appending a defaulted guard parameter is source-compatible.
- **Migration number.** V149 is the latest migration, so V150 is free.
- **Non-race behaviour.** In every path the guard's actor is the user admission just passed, under the same owner-or-editor rule. With no concurrent change, the guard passes. I found no non-race change.

### Defect: the red phase cannot produce the red the design states

- **Where the racer runs.** `RaceDashboardGuard.require` (`testsupport/RaceDashboardGuard.scala`) is the only place a racer runs. It runs only when production code calls `guard.require(site, ...)`, then delegates to the hard-coded `DashboardWriteGuard.Enforced`.
- **What `Enforced` does today.** `Enforced.require` ignores `site` and always runs the plain Scala `DashboardWriteAccess.requireAction` (`DashboardWriteGuard.scala`).
- **What tasks.md asks for.**
  - 2.1: "Add the three `DashboardWriteSite`s ... so the specs compile; no production behaviour change yet."
  - 2.3: "Run them on the unchanged production code".
  - Neither says where the guard calls go during the red phase, or what `Enforced` does for the new sites before V150 exists.
- **The two literal readings both fail:**
  1. **Guard calls not yet placed in `writeFields` / `appendBuiltRowAction`.** The racer never fires. Every race test is red only on its "racer fired" assertion, which is the wrong-reason red. D-7's stated reasons cannot be observed: the keyed DELETE variant would show `200` with a row, not the `500` D-7 states, because the dashboard is never deleted. The lock probe never runs either.
  2. **Guard calls placed, `Enforced` unchanged.** The new sites run the Scala predicate. The test harness runs as superuser, so RLS is bypassed and the predicate gives the right answer. The race tests would already be GREEN in the "red" run: there is no red at all.
- **The only reading that gives the bug-shaped red** ("racer fired, write still landed"; keyed DELETE `500`; probes `55P03`) is the one HEL-1889 wrote down explicitly in its task 2.1:
  - place the guard calls at their final positions;
  - make `Enforced` a no-op for the three new sites until the implementation task;
  - in this ticket's case, also note that V150 is absent until 3.1, so the definer path cannot be wired before then.
- **Why this blocks.** The ticket's core AC is "red-first race test per path, failable by mutation", and C12 commits the red run. A red run that is red for the wrong reason, or not red at all, fails that AC. Calibration counts this as a REFUTE: a test unable to fail, or failing for the wrong reason.

### Verdict: REFUTE

Everything else is sound: round 4's CR1 and both notes landed, the answer mapping matches admission in every state I traced, and I found no non-race change. One required revision remains, to tasks.md (and one sentence in design.md D-7). It does not change the implementation.

### Change Requests

1. **Specify the red-phase seam (tasks.md 2.1/2.3; design.md D-7).**
   - **(a) Task 2.1 must say:**
     - place the guard calls at their final D-3/D-4 positions: first statement of `writeFields`'s attempt transaction, with `actor`/`site` threaded; in `appendBuiltRowAction`, after `lockSource` and before the schema read and replay lookup; `DataSourceRepository`'s guard constructor parameter; `dashboardId` threaded through `appendFormRow`;
     - make `DashboardWriteGuard.Enforced` dispatch per site, with the three new sites a no-op (`DBIO.successful(())`) until task 3.1 wires `requireActionDefiner` (V150 does not exist yet);
     - the six HEL-1889 sites keep `requireAction`.
   - **(b) Task 2.3 (and D-7) must state the expected red reason** for every race test:
     - the racer FIRED and the write landed (or, for the keyed DELETE variant, `500` with no row);
     - every D9 lock probe already reports `55P03`;
     - no race test may be red only because the racer did not fire;
     - the parity and V150 specs are red because the function is absent.
   - **(c) Drop "unchanged production code" from 2.3**, or define it as "production behaviour unchanged (guard calls placed, new sites no-op)", mirroring HEL-1889's archived tasks.md 2.1-2.2.

### Non-blocking notes

- **M1 wording.** M1 ("`Enforced` ignores the definer result for the three new sites") is exactly the red-phase stub. Say so, so the executor reuses one stub for both.
- **CAS-retry and M10 in the red run.**
  - In the red phase the CAS-retry test's attempt-2 racer will fire and attempt 2's write will land. The "stored layout equals the racer's" assertion is the red line; expect that.
  - M10's red ("racer never fires") is the one intentional racer-not-fired red. Keep it distinct from (b) above.
