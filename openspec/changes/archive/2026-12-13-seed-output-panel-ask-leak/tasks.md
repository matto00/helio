## Standing Constraints

## 1. Tests: red first

- [x] 1.1 Apply M2 (`AskAccess.panelSnapshot` skips `dashboardGate`); run `ExistenceNotLeakedRoutesSpec` unchanged; save the PASS as `red-0-vacuous-under-m2.txt`
- [x] 1.2 Seed an `output` panel bound to the seeded Output in `seedOwned()`; add `outputPanelId` to `Seeded`
- [x] 1.3 Add `OutputPanelT` target and the `{opanel}` placeholder; add the two Output-panel ask rows (`ownerControl = true`)
- [x] 1.4 `buildApi` passes `claudeConfigProvider = () => Left(...)` so an admitted ask is a deterministic 503
- [x] 1.5 With M2 still applied, run the spec; save the FAIL as `red-1-new-rows-fail-under-m2.txt`
- [x] 1.6 Revert M2 (empty `backend/src/main` diff); run the spec; save the PASS as `green-2-pass.txt`
- [x] 1.7 Mutation 3: seed the new panel unbound/`text`; owner controls FAIL; save as `mutation-3-unbound-panel.txt`; revert
- [x] 1.8 Run `AskPanelScopeSpec` and the other ask route specs; confirm green
- [x] 1.9 Commit test changes and the evidence `.txt` files; copy evidence to the run's evidence dir
