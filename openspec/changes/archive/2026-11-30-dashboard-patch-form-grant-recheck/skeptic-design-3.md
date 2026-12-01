## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md and specs/dashboard-editor-grant-recheck/spec.md. I checked them against main e9969629ae50210b261f3af1202f6ef19dc6a4d8; the worktree has no commits beyond main and the change dir is untracked. I read the code myself. I treated rounds 1 and 2 as claims, not as facts.

### Round 2 change requests: did the revisions land?

- **CR1 (the existing direct callers, with no guard-skipping default): addressed.**
  - D-7 names all four call sites. I confirmed they exist at the cited lines:
    - `PatchSetUndoDatasetLaterWorkSpec.scala:193`
    - `DatasetWriteSubmitLatencySpec.scala:171`
    - `DataSourceServiceDeniedPipelinesSpec.scala:232`
    - `DashboardLayoutRepairRlsSpec.scala:147`
  - D-7 gives each one a treatment. It states that `appendFormRow(dashboardId)` and `writeFields(actor, site)` take no default, and it requires `files-modified.md` to record the fixture changes.
- **CR2 (every D9 race-only answer change): addressed.** D-6 item 1 now lists `200` (append or replay), `409` KeyConflict, `400` FieldErrors, `400` RowLimit and `404 Data source not found`. That is every result `appendBuiltRowAction` can return after `lockSource` (`DataSourceRepository.scala:731-794`). It also says the D7/D8 `400`s come before `writeFields`, which I confirmed: `DashboardWrites.scala:48-60` and `AutoLayoutService.scala:89-101`.
- **Round 2 notes: applied.**
  - proposal.md Impact lists `DashboardService` again.
  - D-3 states that `applyUpdate` gains `user`.
  - The CAS-retry test now calls for a harness extension or a local counter. `RaceDashboardGuard.arm` resetting `firedFlag` is real (`RaceDashboardGuard.scala`, `arm`).

### Fresh verification (ground truth)

- **Production callers.**
  - `writeFields` is called only at `DashboardWrites.scala:63` and `AutoLayoutService.scala:103`.
  - `appendFormRow` is called only at `PanelService.scala:133` and `PanelFormFileSubmission.scala:62`.
  - `appendBuiltRow*` is called only from `DataSourceService.scala:881,884`.
  - `DashboardService.update` is called from the two routes (`DashboardRoutes.scala:99,110`) and from patch-set `Forward:44`, `Rollback:105` and `UndoRestorers:65`, each of which passes `user`.
  - `AutoLayoutService.autoLayout` is called from `AutoLayoutRoutes.scala:33`.
  - `submitForm` is called from `PanelRoutes.scala:135,171`.
  - The design's caller inventory is therefore complete.
- **Non-race behaviour.** The guard actor is always the user who just passed admission: `DashboardService.update:208-230`, `AutoLayoutService.authorizeEditor`, and `PanelService.submitForm:121-133` → `authorizeEditorOnDashboard:347-355`. Admission admits only the owner or a named grant, and the function's rule is the same. With no concurrent change, the guard therefore agrees with admission on every path. The submitter, not the form owner, is the actor in D9, so an editor-owned form submitted by a different editor is decided on the submitter's own grant, the same as today. **I found no non-race behaviour change.**
- **Refusal mapping (D-5).**
  - HEL-1889's `DashboardWriteRefusal.apply` (`services/dashboards/DashboardWriteRefusal.scala:11-15`) already implements exactly D-5's D9 mapping: `Viewer` → 403 ViewOnly, `NoAccessPublic` → 404 "Dashboard not found", everything else → 404 `notFound`.
  - `PanelRepository.findById:148-178` has no panel-owner branch, only dashboard owner, named grant or public grant. So a revoked form-owner editor still gets "Panel not found" on a private dashboard, which matches D-5.
  - `FormSubmitErrorMasking.forNonOwner` passes `Reason.Other` through unchanged, and `FormSubmitError.reason` defaults to `Other`.
- **RLS premise and definer.**
  - `V36:186-204`: `resource_permissions` is FORCE RLS, and a row is visible only to the dashboard owner or the named grantee. Public rows are visible to the owner only.
  - `V34:18`: `helio_privileged` is BYPASSRLS, so `SET row_security = off` under that owner is valid.
  - The V129 (`:75-93`) and V137 (`hel1629_lock_pipelines`) brackets match D-1's order.
  - The highest existing migration is V149, so V150 is free.
  - The `FormSubmitEditorRlsSpec` harness grants `EXECUTE ON ALL FUNCTIONS` to `helio_app_test` (`:88`), so the non-PUBLIC function stays callable there.
- **Placement.**
  - `writeFields` (`DashboardFieldWriteOps.scala:32-63`) takes no lock before its first UPDATE, and `withUserContext` wraps the action. Putting the guard first therefore places it after the context switch, inside each attempt's transaction.
  - `LayoutCasRetry.run` calls `writeFields` once per attempt.
  - In D9 the order is `lockSource`, then the schema read, then the keyed `lookup`, then `appendFresh`. The guard between `lockSource` and the schema read is well defined.
- **Racer feasibility.** No trigger exists on `resource_permissions`. The triggers on `dashboards`/`panels` (V122 and V127) never touch `data_sources`. A revoke or dashboard-DELETE racer on `superDb` therefore cannot deadlock against D9's held `FOR UPDATE`, and the NOWAIT lock probe on `data_sources` will report 55P03.
- **CAS-retry test mechanism: defect, see CR1.** V127's `hel1457_bump_dashboard_layout_version` trigger resets `layout_version` to `OLD.layout_version` whenever `layout` is unchanged. A bare `UPDATE dashboards SET layout_version = layout_version + 1` is therefore a no-op on the version. I reproduced this in a rolled-back transaction on `helio_hel1898`, using a temp table with V127's exact function body and WHEN clause:
  - after a bare bump, `layout_version` stayed 5;
  - after a layout change, it went to 6.

### Verdict: REFUTE

The core design is sound, both round-2 CRs landed, and I found no non-race behaviour change. One test-mechanism defect remains. It undermines the CAS-retry proof and mutation M8, and its red-first run would look red for the wrong reason.

### Change Requests

1. **D-7 "CAS-retry re-check" and M8: the specified racer cannot cause a CAS miss.**
   - **What the design says.** "At attempt 1's guard the racer bumps `layout_version` on `superDb`."
   - **Why that does nothing.** V127's BEFORE UPDATE trigger (`V127__dashboard_layout_version.sql`, function body and `WHEN` at the trigger) sets `NEW.layout_version := OLD.layout_version` whenever `layout` is unchanged. A version-only bump is silently discarded (reproduced above).
   - **What happens on main.** Attempt 1's CAS still matches and the write lands on attempt 1. That result is red, which looks like the expected red-first failure, but it is red for the wrong reason: no retry ever happens and the attempt-2 racer never fires.
   - **What happens after implementation.** The test stays red. M8 is never exercised, because there is no attempt 2 for it to skip.
   - **Required revision.** The attempt-1 racer must change the stored `layout` itself (for example, write a different valid layout of the dashboard's live panels on `superDb`). The trigger then bumps the version and attempt 1's CAS misses.
   - **Also state:**
     - (a) The test asserts that attempt 2 actually ran. Two firings must be recorded, and the stored layout after the refusal must equal the racer's layout, not the editor's. Without these, a red caused by "write landed on attempt 1" cannot pass as the intended red.
     - (b) The racer's layout must survive attempt 2's `resolveOnLive` / `onlyPanels` (live panel ids only), so attempt 2 reaches `writeFields` rather than returning a `400`.
     - (c) M8's `read.layoutVersion == initial.layoutVersion` condition then holds as written.

### Non-blocking notes

- **`writeCheck` defaults on the repository methods.** D-4 adds `writeCheck` to `appendBuiltRow` / `appendBuiltRowKeyed` without saying whether it has a default. D-7 gives only `appendBuiltRowAction` a `None` default.
  - Repository-level test callers that are not form submits will need an explicit `None`, which is the legitimate "not a form submit" value D-4 describes:
    - `CounterEventRowModelSpec.scala:92,160,161,195` (`:92` uses named args)
    - `FormSubmitEditorRlsSpec.scala:189`
    - `DatasetRowSubmitKeyRepositorySpec.scala:95`
  - That is not a guard-skipping default on `appendFormRow`, which is the production entry point. Saying so would stop "same treatment" (seed a dashboard) from being applied where it means nothing.
- **Missing override.** `DashboardServiceLayoutPolicySpec.scala:44` overrides `writeFields` in a `RecordingRepo` and will need the new parameters. D-7's caller list does not mention it. It is caught by "any further ... the compiler finds".
- **Reuse.** D-5's D9 mapping can reuse `DashboardWriteRefusal(access, "Panel not found")` rather than a new mapper. D7/D8 likewise can use `DashboardWriteRefusal(access, "Dashboard not found")`.
