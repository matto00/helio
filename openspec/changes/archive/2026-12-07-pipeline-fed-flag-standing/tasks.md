## Standing Constraints

- [C15] The system-to-user-context mutation of the new flag statement must go red on the live-for-named-grantee case (e).

## 1. Backend

- [x] 1.1 Add a page-wide `pipelineFedDashboardIds` to `OutputStandingOps` splicing `OutputStanding.Predicate` (design D1, D2)
- [x] 1.2 Switch `DashboardService.findAllWithPipelineFedFlag` to it; delete the old repo method; migrate `DashboardSharedListRoutesSpec`'s direct call (keep `Set(dash)`)
- [x] 1.3 Verify panel-set parity between the new statement and the panel-list route for owner and grantee (D2); record it
- [x] 1.4 Update the `hasPipelineFedPanels` description in `schemas/dashboards/dashboard.schema.json` (D4)

## 2. Measurement

- [x] 2.1 Count statements per `GET /api/dashboards` (owner list and shared list) before the change; save evidence (D3)
- [x] 2.2 Count again after the change; save evidence; state both numbers in the PR

## 3. Tests

- [x] 3.1 Red first (C12): add the removed-only cases (owner and grantee), live+removed, and live-for-named-grantee (e) cases to `DashboardPipelineFedFlagSpec`; commit the red run as .txt before group 1
- [x] 3.2 Add the panel-list parity assertion (removed-only dashboard's output panels all report `outputAccess: "removed"`)
- [x] 3.3 Mutations: drop the predicate splice (red on removed-only), and swap system for user context (red on case (e), C15); record each red
- [x] 3.4 Run the full spec file plus the HEL-1863 and HEL-1646 related specs green; keep every touched file under ~400 lines
