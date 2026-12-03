## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `a6acee73b378a20508dedc7e7c56f4fef70f20f6`. The live base is `aa05383c4e199e9897f770e60bce6a84a6a831d1`, resolved with `resolve-review-base.sh` (exit 0). The spawn-cwd guard returned `READY`.

### What I verified (with evidence)

**Diff scope.** 29 files. The code changes are all in `helio-mcp/src/**` plus `docs/agent-native.md`. The rest is the change dir. `git diff --name-only BASE...HEAD | grep -E '^(backend|frontend|schemas)/'` returns nothing (exit 1), so there is **no backend change**. The largest changed helio-mcp file is 266 lines (`writeEdits.ts`), so nothing has grown past about 400 lines.

**Gates (run fresh in WORKTREE_PATH).**
- `helio-mcp npm ci`: exit 0.
- `npm run typecheck`: exit 0.
- `npx jest helio-mcp --maxWorkers=3`: 106 suites and 1077 tests passed.
- `npx eslint helio-mcp --max-warnings=0`: exit 0.
- `prettier --check` on the changed ts/md files: clean.

**Independent real-backend probe.** Servers were started via `start-servers.sh` on the lane DB `helio_hel1312`, and `assert-phase.sh servers` printed PASS. The probe ran the REAL MCP server (in-memory client) over the real `HelioApi` as usera. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1312/evidence/.concertino/scratch/HEL-1312/skeptic-probe-out.txt`, script `.../skeptic-probe.mts`. The probe's dashboard and dataset were deleted afterwards. Results:
- **HEL-1312 AC1.** One `place_outputs` call created 3 panels on the "bar out" Output (`config.chartType` bar):
  - `{background, chart: null}` was stored as `{background:"#abcabc", color, transparency}`, with no chart.
  - `{transparency:0.4, chart:{chartType:"bar", legend}}` was stored with the full default chart, plus `chartType: bar` and the legend overlay.
  - A plain item was stored with the default appearance.
  - A batch with one item carrying an invalid `chartType` returned `isError` `HelioApiError (status 400) ... panel 2 ('bad'): Invalid chartType`. The panel count was 3 before and after, so the batch is atomic.
  - The evaluator's transcript separately shows "chart objects EQUAL: true" against place-then-`update_panel_appearance`. I read the code: `placementAppearance.ts` uses the backend `ChartAppearance.Default.copy(chartType=None)` values (`ChartAppearance.scala:27-41`), which match its base exactly.
- **HEL-1312 AC2.**
  - A valid form via `create_content_panel` `type:"form"` was created with `submit.writeMode: "append"`.
  - A `select` field without options is a typed `isError` `HelioApiError (status 400) ...: select field requires options`.
  - The evaluator's transcript covers the other invalid cases (400 and 404), and I checked them against `FormPanel.scala:37-42,153,218,330-366`.
- **HEL 883 AC1.** `update_dashboard {appearance:{background:"#010203", gridBackground:"  "}}` returned and `get_dashboard` read back `{"background":"#010203","gridBackground":"transparent"}`. That matches the description's "blank means transparent", and the name was preserved. An extra appearance key and an empty `name` are both rejected by the schema.
- **Description lengths** (from the live `listTools`): place_outputs 1603, create_content_panel 1712, update_dashboard 1008. All are within 4096.

**HEL 883 AC2 (UI parity).**
- By code, the MCP tool PATCHes the same `PATCH /api/dashboards/:id` `appearance` field (`UpdateDashboardRequest`, `DashboardProtocol.scala:83-89`). It reads back from the same `GET /api/dashboards` list record (`helioApi/dashboards.ts:27`). So there is a single source of truth by construction.
- The evaluator's real-browser evidence covers both directions:
  - `eval-ui-parity.txt`: an MCP write rendered as the expected blended CSS vars in both themes, and the UI "Forest" preset saved and read back via MCP.
  - `eval-ui-mcp-set-dark.png`.
- I viewed the screenshot. The grid background visibly carries the MCP-set colour blended over the dark base. I did not repeat the browser round-trip. The claim rests on that evidence, which is self-authenticating (computed CSS values against the `appearance.ts` blend), plus my code trace.

**HEL 883 AC3 (no backend change).** Confirmed by the diff, as above.

**HEL 883 AC4 (enumeration).** I read `mcp-surface-enumeration.md`. Its durable copy is under `.concertino/runs/HEL-1312/evidence/openspec/...`.
- It states its method, which can be re-derived.
- It names the excluded groups with reasons.
- It marks every unexposed field ADDRESSED or DEFER-n with a reason.
- Cross-check against all 67 `*Routes.scala` files: every user-callable route file maps to a row or an excluded group.
- Spot-checks against the case classes held:
  - `UpdateDashboardRequest` has `name, appearance, layout, expectedLayoutVersion`.
  - `UpdatePipelineStepRequest` has `type, config, position, enabled`. `enabled` is correctly marked deferred.
  - `UpdateDataSourceRequest` has `name` only.
  - `CreatePanelBatchItem.appearance` exists.
  - These routes exist as cited: `/dashboards/:id/update`, `/panels/updateBatch`, `/home-summary`, `/distinct-values`, `/pipeline-schedules`, `/validate-expression`, `/steps/order`.

**HEL 883 AC5 (description drift guard).** `placementsToolSchema.test.ts` derives `update_dashboard`'s accepted keys from the registered schema (`listTools` `properties`). It asserts that each key, and the appearance `required` keys, are named in the description. `scheduleTools.test.ts` pins the replace semantics, the return shape and that layout is not accepted.

**HEL-1312 AC3 (descriptions updated).**
- place_outputs documents per-item `appearance`, no invented chartType, and that null is treated as omitted. It does not claim "one request".
- create_content_panel documents the form wire `config.dataSourceId`, the closed `fields`/`submit` keys, that `control` is REQUIRED, the 8 controls, and the 400/404 split. All of this is consistent with `FormPanel.scala`.
- update_dashboard documents its fields, replace semantics, the get_dashboard read-before-partial-change advice and its return shape.

**Red-first.**
- `red-run.txt` is committed in `6bfc85b92` together with the implementation, as the C12 fallback.
- It shows `scheduleTools.test.ts` failing on behaviour (the old description).
- Some other suites fail at compile time (TS errors on the new `appearance`/`form` types). That is weaker red evidence, so I added my own mutations.

**My own mutations.** These were run in a throwaway detached worktree, which I removed afterwards. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1312/evidence/.concertino/scratch/HEL-1312/skeptic-mutants.txt`, runner `skeptic-mutate.sh`. I applied 9 mutants, and 8 were killed:
- M1 no null-key filter: KILLED.
- M2 base chart carries `chartType:"line"`: KILLED.
- M3 no neither-supplied check: KILLED.
- M4 always send appearance: KILLED.
- M5 `form` dropped from the enum: KILLED.
- M6 handler drops appearance: KILLED.
- M7 the API drops appearance: KILLED.
- M8 `strictObject` changed to `object` for the update_dashboard appearance: **SURVIVED** (see notes).
- M9 old normalizer, i.e. appearance sent raw: KILLED.

**Servers.** Stopped with `stop-servers.sh` (`STOPPED ports=6744,9651`).

**UI design judgment (step 4).** N/A: no `frontend/**` change. The only UI-facing claim is AC parity, covered above.

### Verdict: CONFIRM

### Non-blocking notes
- **M8 survived.** No test pins that an unknown key inside `update_dashboard.appearance` is rejected rather than silently stripped. The live probe shows the strict behaviour works today (`Unrecognized key: "extra"`), and the description does not promise rejection. A one-line assertion in `placementsToolSchema.test.ts` would pin it.
- **The create_content_panel form doc omits some backend structural rules.** It does not mention: `select` requires `options`, `required` may not be `false`, `step` only applies to number/counter, and control-to-type fitness. All of these surface as typed 400s with clear reasons, so this is not a defect.
- **Small enumeration gaps.**
  - It does not list `GET /api/connectors/:id`.
  - It does not map which route the `add_/update_/remove_output_control` tools ride (`PATCH /api/outputs/:id` config).
  - Neither gap changes an addressed or deferred status.
- **Delivery reminders.** The PR body should state the C12 red-run fallback and summarise the DEFER-1..17 list as the follow-up triage escalation (the driver's instruction). The hosted connector needs an owner MCP redeploy.
