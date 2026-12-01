## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md and specs/dashboard-editor-grant-recheck/spec.md. I checked them against main e9969629ae50210b261f3af1202f6ef19dc6a4d8. The worktree HEAD equals main, and the change dir is untracked. I read the code myself. I treated rounds 1-3 and the orchestrator's summary as claims to verify.

### Round 3 items: did they land?

- **CR1 (the CAS-retry racer must change `layout`): addressed.**
  - D-7 now has the attempt-1 racer write a DIFFERENT valid layout of live panels.
  - It requires two recorded firings, and that the stored layout after the refusal equals the racer's.
  - It requires live panel ids only.
  - I re-verified the premise:
    - `V127__dashboard_layout_version.sql:28-31,40` bumps `layout_version` only when `layout IS DISTINCT FROM OLD.layout`, and otherwise resets it to OLD.
    - `DashboardFieldWriteOps.writeFields:47-50` is the CAS `WHERE layout_version = expected`.
    - `LayoutCasRetry.run` retries on `Moved` only when no `expected` is given, up to 3 attempts, and passes the row as it now is (`current`).
    - In `DashboardWrites.applyUpdate:48-67` and `AutoLayoutService:89-111`, attempt 2 recomputes from `read`.
  - The mechanism now produces a real miss. With the guard first in each attempt's transaction, nothing in attempt 1 holds the dashboard row lock when the racer runs, so the racer's `superDb` UPDATE cannot block.
  - M8's `read.layoutVersion == initial.layoutVersion` holds on attempt 2 (version +1), so the skipped guard lets the write land and the test goes red, as intended.
- **Note 1: applied.** D-7 says `appendBuiltRow` and `appendBuiltRowKeyed` take `writeCheck` as a required parameter, with an explicit `None` at the listed non-form repository callers. Only `appendBuiltRowAction` defaults to `None`, and its only production callers are `appendBuiltRow`/`appendBuiltRowKeyed` (`DataSourceRepository.scala:713,728`, grep).
- **Note 2: applied.** `DashboardServiceLayoutPolicySpec.scala:44` (the `RecordingRepo` override) is listed.
- **Note 3: applied.** D-5 reuses `DashboardWriteRefusal` (`services/dashboards/DashboardWriteRefusal.scala:11-15`), which matches D-5's mapping exactly.

### Fresh verification (ground truth)

- **Production caller inventory (grep, main).**
  - `writeFields` is called only at `DashboardWrites.scala:63` and `AutoLayoutService.scala:103`.
  - `appendFormRow` is called only at `PanelService.scala:133` and `PanelFormFileSubmission.scala:62`.
  - `appendBuiltRow*` is called only at `DataSourceService.scala:881,884`.
  - `DashboardService.update` is called from `DashboardRoutes:99,110` and from patch-set `Forward:44`, `Rollback:105` and `UndoRestorers:65`.
  - The inventory is complete.
  - Two more test files reference these names:
    - `PanelServiceDefaultLayoutSpec:254` is a Mockito method-name string.
    - `PanelFormFileSubmissionFailedAppendSpec:41` is a comment.
  - Neither needs a signature change.
- **Predicate.**
  - `DashboardWriteAccess.currentAction` (HEL-1889) and the D-1 SQL rule agree.
  - Column types fit the planned signature `(text, uuid)`: `dashboards.id TEXT` (V1), `resource_permissions.resource_id TEXT`, `grantee_id UUID NULL`.
  - `role` is CHECKed to `('viewer','editor')` (V16:3-6), so "any other role → viewer" is total.
  - `DashboardWriteGuard.Enforced` is a single object, so the exhaustive per-site dispatch in D-2 is a contained change. `RaceDashboardGuard.require` delegates with the site, so the three new sites go through the definer path in tests too.
- **Non-race behaviour.** In all three paths the guard's actor is the user who just passed admission (`DashboardService.update`, `AutoLayoutService.authorizeEditor`, `PanelService.authorizeEditorOnDashboard:347-355`). Admission admits only the owner or a named editor, which is the same rule the function applies, so with no concurrent change the guard always passes. I found no non-race behaviour change.
- **Refusal answers.** `authorizeEditorOnDashboard` gives:
  - `Left` → `404 Dashboard not found`;
  - `Viewer` → `403 ViewOnly`.

  This matches D-5's D9 mapping together with `DashboardWriteRefusal(access, "Panel not found")`.
- **Spec delta.** The `dashboard-editor-grant-recheck` capability exists (`openspec/specs/.../spec.md:8`). The new requirement name does not collide with the existing one.
- **Racer and lock feasibility.**
  - The only triggers on `dashboards`/`panels` are V122 (AFTER DELETE ON panels, dashboards layout strip) and V127. Neither touches `data_sources`.
  - A grant-revoke or dashboard-DELETE racer therefore cannot block on D9's `data_sources FOR UPDATE`, and the NOWAIT probe will see `55P03`.

### Defect found: D-6 item 4 misstates today's answer for the keyed submit racing a dashboard DELETE

- **The keyed stamp step.** `appendBuiltRowAction`'s keyed append (`DataSourceRepository.scala:753-758`) runs, after the insert, `UPDATE dataset_rows SET ... submit_panel_id = <panel id>`.
- **The foreign key.** `V149__dataset_rows_submit_key.sql:13` declares `submit_panel_id TEXT NULL REFERENCES panels(id) ON DELETE SET NULL`.
- **What happens today in the race.** A racer that deletes the dashboard commits before the append. The delete cascade-deletes the panel. The stamp UPDATE then fails the FK check with `23503`, and Slick rolls back the whole transaction.
- **How that surfaces.**
  - `DataSourceService.appendFormRow`'s `.recover` maps only `23505` on `ux_dataset_rows_submit_key` (`isSubmitKeyConflict`, `DataSourceService.scala:1403-1406`), so the `23503` stays a failed Future.
  - The route completes via `onSuccess`, so the failure becomes the generic 500 path.
  - Nothing is written.
- **Probe.** In a rolled-back `psql` transaction on `helio_hel1898` with temp tables of the same FK shape: parent row deleted, then the child UPDATE sets the FK column → `ERROR: insert or update on table "r" violates foreign key constraint ... Key (pid)=(x) is not present`. (`helio_hel1898` has no migrated schema yet, so I could not run the probe on `dataset_rows` itself. The FK is read from V149's source.)
- **Why D-6 item 4 is wrong.** It says that today a submit admitted before a dashboard delete "still appends, can arm an auto-run and answers `200`". That holds only for the unkeyed JSON submit and the file-attached submit (no key, so `submit_panel_id` stays NULL). For the keyed submit, which is the web client's normal path (one key minted per submit, per CLAUDE.md HEL-1175), today's answer is a `500` with nothing written. After this change it becomes `404 Panel not found`.
- **Why it blocks.** The owner rule requires every race-only answer change to be stated, and round 2's CR2 held D-6's D9 list to completeness. This before-answer is wrong, and D-6 item 1's list of D9 in-transaction answers also omits it. A keyed red-first run of the DELETE race would show `500`, not the `200` the design predicts, which is exactly the kind of red-for-a-different-reason mismatch round 3 refuted.

### Verdict: REFUTE

The design is otherwise sound and implementable: round 3's CR1 and all three notes landed, and I found no non-race behaviour change. One required revision remains. It is a correction to text and test-scope only, with no change to the implementation.

### Change Requests

1. **design.md D-6 item 4 (and the D9 list in item 1): state the keyed path's real current answer.**
   - **(a) Split the before-answer for a D9 submit racing a dashboard DELETE:**
     - unkeyed JSON and file-attached: appends, can arm an auto-run, `200`;
     - keyed: the HEL-1175 stamp `UPDATE ... submit_panel_id` fails the V149 FK (`23503`), the transaction rolls back and the route answers `500` (a failed future; `isSubmitKeyConflict` matches only `23505`), nothing written.
     - After this change, both answer `404 Panel not found`.
   - **(b)** Add the keyed `500` to item 1's list of D9 answers the refusal replaces. It is reachable only in the DELETE race.
   - **(c)** In D-7's "D9 racing a dashboard DELETE" test, say which submit variants run, at least one unkeyed and one keyed, and what each shows red on main (`200` with a new row for unkeyed; `500` with no row for keyed). That way the committed red run matches the stated reason, and the PR's race-only statement is backed by evidence for both.

### Non-blocking notes

- **CAS-retry test layouts.** Also require the editor's requested layout to differ from the racer's, so that "stored layout equals the racer's" actually tells the two apart.
- **D7/D8 recover placement.** `writeFields` should `recover` the `DashboardWriteAccessRevoked` on the Future outside `ctx.withUserContext(...)(... .transactionally)`, so the rollback happens before the conversion. D-5's wording ("`writeFields` recovers the exception") allows this; the executor should not convert it inside the DBIO.
