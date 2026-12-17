## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Scope: the AC6 / D8 / task section 7 / `specs/panel-appearance-settings/spec.md` widening (escalation
HEL-1566-1797489557884-2cd9a1, answer fix-here-keep-existing). The charts part already passed its final gate and was not re-reviewed.

Reviewed state: HEAD `b9d3ab2ae86d408bfa191ded7a864e4967100119`, with the planning edits **staged and not committed**
(the archive dir renamed back to `openspec/changes/default-chart-rendering/`, plus edits to design/proposal/tasks/ticket and the new
panel-appearance delta). A commit of these edits would carry a different SHA from the one I reviewed.

Spawn-cwd guard: the ambient cwd was the HEL-1716 worktree (the orchestrator flagged this as a known harness condition for this run).
`assert-cwd.sh` was run with the HEL-1566 worktree as the captured path and printed
`READY ambient=.../hel-1566 branch=bug/default-chart-rendering/hel-1566`. Every command ran with `cd` into WORKTREE_PATH. Nothing
outside that worktree was written except this report's persisted copy.

### What I verified (with evidence)

- **Backend model.** `ChartAppearance.scala:11-17`: `legend: ChartLegend` is required. `:27-41`: `Default.legend = {true, "top"}`.
  `:166-172`: `applyPatch` maps `legend: null` to `Default.legend`. `PanelAppearance.scala:84`: a chartless panel's patch merges over
  `Default.copy(chartType = None)`, and that merge is where a PATCH invents the legend. D8's "before" description is accurate.
  When `Default.legend` becomes `None`, the existing `_.getOrElse(Default.legend)` already turns `legend: null` into absent. No new
  special case is needed, so this is the general null-resets-to-Default rule and not a second exception.
- **Persistence and wire.** `PanelRepository.scala:270-273` stores the appearance column as spray JSON, read with
  `convertTo[PanelAppearance]`. `PanelProtocol.scala:262-266` uses `jsonFormat5(ChartAppearance.apply)`. `NullOptions` is not mixed
  in anywhere (grep of backend/src/main/scala), so a `None` legend is omitted on write and never sent as `null`. An optional legend
  decodes old rows unchanged.
- **Create path.** `CreatePanelRequest` and `CreatePanelBatchItem` carry `appearance: Option[PanelAppearancePayload]`, whose
  `chart: Option[ChartAppearance]` is decoded by `jsonFormat5` (`PanelProtocol.scala:102-108, 140-145`).
  `normalizeAppearancePayload` (`PanelServiceHelpers.scala:53-64`) passes `p.chart` through untouched. Today **every** field of
  the chart except `chartType` is required on create. helio-mcp's own comment says so (`helioApi/panels.ts:12-20`: "A bare `{ chartType }` therefore fails
  `entity(as[CreatePanelRequest])`"). See CR1.
- **Patch-set inverses.** `PatchSetApplyRollback.scala:284-294` and `PatchSetUndoInverse.scala:27-35` build the undo/rollback
  appearance patch with `chartAppearanceFormat.write(prior.chart)`. The surrounding comments name the failure mode: an absent key
  in a patch means "keep the current (post-forward-edit) value". See CR2.
- **Other writers.** Duplicate copies the domain value. Export/import (`DashboardSnapshotRepository.scala:174-178`) uses
  `entry.appearance.chart` as is. Patch-set preview (`PatchSetPreviewPanelProjection.scala:46`) goes through
  `resolveCreateAppearance`. First-run (`FirstRunDashboardService.scala:119-125, 166`) sets the chart type with a PATCH, so after D8
  the persona sample charts store no legend. That is the intended effect, but D8 does not list it. Proposals: no current code
  uses `ChartAppearance.Default` (grep: its only main-source user is `PanelAppearance.scala:84`). The doc comment at
  `ChartAppearance.scala:21-26` that says proposals use it is stale. None of these writers fills in a legend.
- **Readers.** In the backend, the only `.legend` reads are the decode and `applyPatch` (grep). In the frontend,
  `chartAppearance.ts:192` (`chart.legend ?? {show:true, position:"top"}`) and `buildChartOption.ts:168`
  (`chartAppearance.legend === undefined`) handle an absent legend. `panelChart.ts:26-27` already has `legend?:`. The web app
  writes no `appearance.chart`: the frontend grep for `chart:` finds only render-time spreads and test support.
  `panelsSlice.ts:45-50` passes partial patches through. No reader assumes a legend is present.
- **`legend: null` against existing callers.** helio-mcp `placementAppearance` drops null chart keys before create
  (`placementAppearance.ts:32-44`), so no current create caller sends `legend: null`. A PATCH caller that sends `legend: null` today
  gets `{show:true, top}` and will get "automatic". That is a documented behaviour change and not a conflict:
  `PanelAppearanceMergeSpec.scala:118-122` asserts `Default.legend`, which becomes `None` and stays consistent. The
  `update_panel_appearance` description (`tools/write.ts:170-180`) says null "clears a field back to its default", which stays true.
- **helio-mcp writers.** These tools write appearance: `update_panel_appearance` and `update_panel` (raw passthrough, with no
  completion), `place_outputs` (`placementAppearance`, base at `:13-27`) and `create_content_panel` (`withCompleteChartAppearance`, base at
  `panels.ts:21-38`). D8's "two completion bases" covers both create tools. Task 7.1's red test names only
  `update_panel_appearance`/`place_outputs`, and the first of those has no completion, so on the client side its test is green
  from the start.
- **Schemas and drift check.** `panel-appearance.schema.json:23` lists `legend` as required. The patch schema
  (`panel-appearance-patch.schema.json:32-34`) already accepts `legend: null`. `scripts/check-schema-drift/case-classes.mjs:91-94`
  SKIPs `PanelAppearance` and `PanelAppearancePatch`. `checkSchemaFiles` compares only property **names** and never `required`.
  `ChartAppearance` lives in `domain/model` and is not a protocol case class. See CR3.
- **api-contract skill.** `.claude/skills/helio-api-contract/SKILL.md` contains no "legend" today (grep). Task 7.4 adds it.
- **Delta spec MODIFIED block.** I compared it with `openspec/specs/panel-appearance-settings/spec.md:189-224`. It copies the
  requirement, all four scenarios and their wording verbatim, with three deliberate edits: the requirement adds "and `legend` absent"
  and the `legend: null` sentence; the chartless-panel scenario adds "and no legend"; and one new scenario covers `legend: null`.
  It also makes one **unannounced** edit: the chartType-null scenario drops the trailing clause ", which is the one field-level
  exception to the general 'null resets to Default' rule". With `Default.legend = None` that clause stays true, so dropping it loses
  information but contradicts nothing (see notes). The header matches the main spec exactly, so the MODIFIED block will resolve.
- **Archive mechanics.** Commit `90091ce9e` already archived this change and applied its echarts-chart-panel and
  chart-reference-lines deltas to `openspec/specs/` (`git show --stat 90091ce9e`: +22 and +75 lines). The staged un-archive moves
  those same deltas back, `## ADDED` headers included. The installed OpenSpec CLI throws on that:
  `dist/core/specs-apply.js:358`, `ADDED failed for header ... - already exists`. See CR4.
- **Rollback statement.** It is accurate. The old backend's `jsonFormat5` cannot decode a chart with no legend, and the failure is
  in the column mapper, so the old backend cannot read any panel row (and therefore load any dashboard) holding such a chart. The
  same applies to export files and patch-set journals written after the release. See the notes on wording.

### Verdict: REFUTE

### Change Requests

1. **The REST create scenario is unachievable as written (spec contradicts D8).** `specs/panel-appearance-settings/spec.md`,
   ADDED scenario "Creating a panel with a partial chart stores no legend", creates with `appearance.chart = {"chartType": "bar"}`.
   D8 makes only `legend` optional. `seriesColors`, `tooltip` and `axisLabels` stay required in `jsonFormat5`, so that request
   still fails decoding with a 400 (`PanelProtocol.scala:102-108, 266`; confirmed by `helioApi/panels.ts:12-20`). Pick one
   option and make design, spec and tasks agree:
   (a) The scenario sends a chart with `seriesColors`/`tooltip`/`axisLabels` and no `legend` (what helio-mcp actually sends after
   7.3). D8 then says create still requires the other three fields.
   (b) D8 widens create to merge a partial chart over `Default.copy(chartType = None)`. That is a larger contract change
   (`create-panel-request` schema, batch create, the patch-set create projection).
   Either way, task 7.1 must also cover **batch create** (`POST /api/panels/batch`, `CreatePanelBatchItem`). That is the route
   `place_outputs` actually uses, and 7.1 currently lists only "PATCH and POST create, plus batch update".
2. **Patch-set undo and rollback cannot remove a legend once `legend` is optional (new instance of a known bug class).**
   `PatchSetApplyRollback.fullPanelAppearancePatch` (`:284-294`) and `PatchSetUndoInverse.fullPanelAppearancePatch` (`:27-35`)
   encode the prior chart with `chartAppearanceFormat.write`. That write omits a `None` legend, and the patch merge treats the absent
   key as "keep the current value". Undo or rollback of an edit that added a legend to a legend-less chart would therefore leave the
   legend in place. Both files already document this exact failure for `chart` and for Option config fields (`nullDefaults`).
   D8's "patch sets ... pass an absent legend through" covers only the forward direction. Add to D8 and to task 7.2 that both
   inverse builders emit an explicit `"legend": null` when the prior chart has none. Add a test per builder: apply a patch set
   that sets a legend on a legend-less chart, undo it, and assert the stored legend is absent. (The same omission already affects
   `chartType`, which is `Option` and is omitted when `None`. That is pre-existing; see notes.)
3. **The schema-drift acceptance signal is vacuous.** D8 says "`scripts/check-schema-drift` must agree with the Scala case
   class", and task 7.4 lists the drift check. But the check SKIPs `PanelAppearance`/`PanelAppearancePatch`
   (`case-classes.mjs:91-94`), compares only property names and never `required` (`:108-121`), and never sees `ChartAppearance`
   (in `domain/model`). It passes whether or not `legend` leaves `required`. Either name a guard that fails when the schema and the
   decoder disagree (for example, a backend or seam test that validates a legend-less stored chart response, and a legend-bearing
   one, against `panel-appearance.schema.json`), or delete the drift-check claim and say plainly that the schema edit is
   documentation with no mechanical guard.
4. **Plan how the change gets archived again.** The echarts-chart-panel and chart-reference-lines deltas were already applied to
   `openspec/specs/` by `90091ce9e`, and the un-archived change dir still carries them as `## ADDED`. `openspec archive` will throw
   `ADDED failed ... already exists` (`specs-apply.js:358`). Add a task, before delivery, stating how the archive will work. One
   way: keep only the panel-appearance delta live and leave the two already-applied deltas out of the change dir (they are
   preserved in git history and the main specs). Another: archive with spec application skipped and apply the panel-appearance
   delta by hand. Either way, the OpenSpec hygiene hook must pass on the result.

### Non-blocking notes

- The design and the MODIFIED block frame `legend: null` as replacing "null resets to the default" for this field. With
  `Default.legend = None` it is the general rule, and chartType stays the one exception. Consider restoring the dropped
  chartType clause verbatim so the MODIFIED block stays a faithful copy plus additive edits only.
- Rollback wording: say that the old backend fails reading the panel rows themselves (so any dashboard containing such a
  panel fails to load), as well as post-release export files and patch-set journals. That makes the rollback cost visible to
  whoever cuts the release.
- Pre-existing, outside AC6: the inverse builders also cannot clear a `chartType` that a forward edit set on a chart whose
  `chartType` was `None` (same omission). If CR2's fix is generic (explicit nulls for every Option chart field), it fixes both in
  one place. Otherwise raise it as a BUG follow-up through the driver.
- After D8 these comments go stale and are cheap to fix in the same edit: `theme/appearance.ts:39-41` ("the backend still
  completes a stored appearance with `legend`"), `ChartAppearance.scala:21-26` (proposal-base claim; already stale),
  `helioApi/panels.ts:12-20` and `placementAppearance.ts:10-12` (both name the legend as required/completed), and the
  `place_outputs` description "A partial `chart` is completed with the backend defaults" (`tools/placements.ts:57-58`).
- `withCompleteChartAppearance` (create_content_panel) also injects `chartType: "line"` and literal "X Axis"/"Y Axis" labels.
  That is pre-existing and harmless for content panels, but task 7.3 should not copy that base into anything chart-bearing.
- Frontend hardening: `buildChartOption.ts:168` checks `=== undefined` while `chartAppearance.ts:192` uses `??`. Today the backend
  never sends `legend: null`, so the two agree. Using `== null` in both would make them agree by construction.
- `PanelAppearanceWireGoldenSpec.scala:26` pins `ChartAppearance.Default` with a legend. It will change deliberately, so list it
  among the intended test edits.
- First-run persona sample dashboards (`FirstRunDashboardService` setChartType PATCH) will store no legend after D8. That is
  desirable for HEL-1591's recapture, and the PR should mention it.
