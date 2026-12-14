## Context

`ExistenceNotLeakedRoutesSpec` sends each row's request as a stranger twice (real foreign id, random id) and requires an
identical `404`; with `ownerControl` the owner's request must not be `404`/`403`. `seedOwned()` creates one dashboard,
one `text` panel, a pipeline, a step and an Output (`OutputRepository.insertInternal`), fresh per row.

The panel ask route (`AskRoutes`) runs `AskAccess.gate(PanelScope(dash, panel))` first. `panelSnapshot` runs
`dashboardGate` (the access check) and then `dashboardSnapshot` (`accessAlreadyGranted = true`), which keeps only
`OutputPanel`s whose Output is live (`outputRepo.liveOutputIds`, HEL-1863), and picks the requested panel. Any miss is
`unknownDashboard` (404). After the gate: no model client -> `503 Ask is not configured`; then body validation; then the
tier gate (`403`). No model call happens before the tier gate, and the seeded users have no tier (free).

Why the current rows are vacuous under M2 (`panelSnapshot` skipping `dashboardGate`): the requested panel is either
`AnyUuid` or the `text` panel, so `dashboardSnapshot` never finds it, and both arms are the same 404.

`buildApi` does not pass `claudeConfigProvider`, so `ApiRoutes` uses `ClaudeConfig.fromEnv()`: the post-gate outcome
for an admitted caller depends on whether the ambient process has `ANTHROPIC_API_KEY` (503 without, 403 tier with).

## Decisions

D1. Seed an Output panel in `seedOwned()`: a `panels` row with `kind = 'output'` and `output_id` = the seeded Output
(the insert must come after the Output exists), owned by the owner, on the seeded dashboard. Add its id to `Seeded`
(`outputPanelId`). Use the column set of `services/patchsets/PatchSetUndoBoundOutputPanelsSpec.scala:233-235`
(the existing text-panel insert plus `output_id`, `kind = 'output'`). Also update the "POST dashboard ask" row's comment
to say its owner control is deterministic because of D3. Seeding it for every row is acceptable only if the full spec stays green; if any
other row changes outcome, seed it only for rows that opt in (a `Row` flag) instead, and record which in Planner Notes
of the executor's commit message.

D2. Add a `Target` `OutputPanelT` (resolves to `seeded.outputPanelId`) and a path placeholder `{opanel}` substituted in
`request()`. Two new rows, both `ownerControl = true`, sites `Set("AskAccess.scala")`, body `{"question":"q"}`:
- "POST panel ask, Output panel (dashboard probed)": `/api/dashboards/{id}/panels/{opanel}/ask`, target `Dashboard`.
  Under M2 the foreign arm resolves the live Output panel and reaches the 503; the random-dashboard arm is 404.
- "POST panel ask, Output panel (panel probed)": `/api/dashboards/{dash}/panels/{id}/ask`, target `OutputPanelT`.
  Under M2 the foreign arm reaches 503; a random panel id is 404.
The existing two text-panel rows stay; update their comment to say they pin the non-Output refusal and that the
Output-panel rows below guard the access check.

D3. Make the spec hermetic: `buildApi` passes `claudeConfigProvider = () => Left("no model client in tests")` to
`ApiRoutes`. Then an admitted caller is a deterministic `503` (never a model call, never the tier gate), so the new
owner controls prove the Output panel is live and reachable, and the M2 failure is a 503-vs-404 mismatch. This is not
stubbing past the access check: the access check runs before the client check (`AskRoutes` order). Every row must still
pass; any row whose outcome changes is a finding to report, not to paper over.

D4. Red-first sequence (mutation never committed):
1. M2 applied to `AskAccess.panelSnapshot` (skip `dashboardGate`, go straight to `dashboardSnapshot`), spec unchanged:
   `ExistenceNotLeakedRoutesSpec` PASSES -> `red-0-vacuous-under-m2.txt`.
2. Test changes in, M2 still applied: the spec FAILS on the new rows (foreign 503 vs nonexistent 404) ->
   `red-1-new-rows-fail-under-m2.txt`. Record which rows failed and why.
3. M2 reverted (`git diff` of `backend/src/main` empty): spec PASSES -> `green-2-pass.txt`.
4. Anti-vacuity of the seeding: also run with the Output panel seeded as `text` (or its `output_id` null) and M2 off:
   the new owner controls FAIL (owner gets 404) -> `mutation-3-unbound-panel.txt`; revert.
Evidence `.txt` files live in the change dir and are committed; copies go to the run's evidence dir.

## Planner Notes

- Self-approved: test-only, no new dependency, no API change; `skip_specs: true`.
- The tier gate and the model client are both after the access check, so no row needs a model call.
- File lengths: rows file 289 and spec 339 lines; the additions keep both under ~400.
