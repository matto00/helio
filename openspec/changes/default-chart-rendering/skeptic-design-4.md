## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Scope: the AC6 / D8 / task section 7 / `specs/panel-appearance-settings/spec.md` widening (escalation
HEL-1566-1797489557884-2cd9a1, answer fix-here-keep-existing), re-reviewed against the four change requests in
`skeptic-design-3.md`. The charts part already passed its final gate and is out of scope.

Reviewed state: HEAD `b9d3ab2ae86d408bfa191ded7a864e4967100119` plus the **staged, uncommitted** planning edits (un-archive
rename, edits to design/proposal/tasks/ticket, the new panel-appearance delta, and the two already-applied deltas deleted).
A commit of these edits will have a different SHA from the one reviewed.

Spawn-cwd guard, reported as it happened: `pwd -P` printed the HEL-1716 worktree
(`.../worktrees/feature/password-reset-by-email/HEL-1716`). `assert-cwd.sh` with that path printed
`FAIL cwd-mismatch: ambient=... is inside a different worktree`. The orchestrator's brief told me this was expected and
told me to `cd` into WORKTREE_PATH for every command. I re-ran `assert-cwd.sh` from inside WORKTREE_PATH, and it printed
`READY ambient=.../hel-1566 branch=bug/default-chart-rendering/hel-1566`, which confirms that the target worktree exists
and is on the correct branch. I took the brief as the launcher's direction and went ahead. Every command used absolute
paths under WORKTREE_PATH. My only writes outside it were a temporary detached trial worktree and a patch file under
`.concertino/scratch/HEL-1566/` (both removed, and `git worktree list` confirms the trial worktree is gone), plus this
report's persisted copy.

### What I verified (with evidence)

**CR1 (create scenario unachievable): resolved in substance.** D8 now chooses option (a). On create, only `legend` becomes
optional, while `seriesColors`/`tooltip`/`axisLabels` stay required, so a create without them is still a 400. Widening
create to accept a partial chart is declared out of scope. The ADDED scenario "Creating a panel with a partial chart stores
no legend" now sends all three plus `chartType`, which is achievable under `jsonFormat5` once `legend` is an `Option`.
Single and batch create are both named, and task 7.1 lists "POST create and POST batch create". The two create schemas
(`create-panel-request.schema.json:25` and `create-panels-batch-request.schema.json:33`) `$ref` `panel-appearance.schema.json`,
so dropping `legend` from `required` there (`:23`) covers them. helio-mcp's two completion bases keep the three required
fields and lose only `legend`, so `place_outputs` (batch create) and `create_content_panel` still decode.

**CR2 (undo/rollback cannot remove a legend): resolved, and the fix is correct in every prior state.** D8 and tasks
7.1 and 7.7 have both inverse builders (`PatchSetApplyRollback.scala:284-294` and `PatchSetUndoInverse.scala:27-35`) add an
explicit `null` for each `Option` chart field (`legend` and `chartType`) that the prior chart lacks. 7.1 adds a red test per
builder. I checked this against the actual merge code:
- `ChartAppearance.Patch.decode` maps `null` to `Some(None)` for both fields (`ChartAppearance.scala`).
- `applyPatch` maps `legend: Some(None)` to `Default.legend`, which becomes `None` under D8, so the result is absent. It
  maps `chartType: Some(None)` through `identity` to `None`, so the result is absent.
- Prior chart `Some`, field present: the real value overrides the null default, which is correct. Field absent: the explicit
  null clears whatever the forward edit set, which is correct. Prior chart `None`: the builders already emit `chart: null`,
  and no nested nulls are involved, which is correct. A current chart of `None` with a prior `Some`: the patch merges over
  `Default.copy(chartType = None)`, and the explicit nulls keep both fields absent, which is correct.
- `PanelAppearanceResponse.fromDomain` (`PanelProtocol.scala:231-237`) passes the *stored* chart, not a resolved display
  chart type. A journal-built undo therefore never writes a derived `chartType`.
- The patch schema already accepts `null` for both (`panel-appearance-patch.schema.json`).
- These two builders are the only places in `backend/src/main/scala` that build an appearance patch from prior state (grep
  for `chartAppearanceFormat` gives these two plus the format definition). No existing test pins the inverse JSON's
  `chartType` (grep of the patch-set specs), so this also fixes the old `chartType` gap without breaking a golden.

**CR3 (vacuous drift-check signal): resolved.** The drift-check claim is withdrawn, and the design says plainly why it
does not guard this. The named guard follows a pattern that really exists in the repo: `shared-test-fixtures/dashboard-background/`,
`backend/src/test/scala/com/helio/api/routes/dashboards/DashboardBackgroundSeamSpec.scala` (reads
`../shared-test-fixtures/dashboard-background`) and `frontend/src/features/auth/services/preferences.contract.test.ts`
(Ajv2020 against `schemas/`). Both mutations can fail the guard. Putting `legend` back into `required` makes Ajv reject the
legend-less fixture. A backend that fills in a legend breaks the backend route spec, which pins the stored shape exactly.
The route spec reading back a legend-less row also covers the decoder side.

**CR4 (archive plan): resolved, and I ran it end to end.** I created a detached worktree at HEAD in scratch, applied the
staged diff with `git apply --index` (exit 0), and ran `openspec archive default-chart-rendering --yes` (OpenSpec 1.10.0).
Output: `Specs to update: panel-appearance-settings: update ... + 1 added ~ 1 modified ... Specs updated successfully.
Change 'default-chart-rendering' archived as '2026-12-16-default-chart-rendering'`. The only spec diff was to
`openspec/specs/panel-appearance-settings/spec.md` (+36/-4). It contained exactly the MODIFIED requirement (the chartType
"one field-level exception" clause is kept verbatim) and the ADDED requirement. After the archive, all three checks passed
in the trial tree: `check-openspec-hygiene.mjs` printed "openspec/ is clean", `check-spec-structure.mjs` printed "608
canonical specs, 0 issues", and `openspec validate --specs --strict` printed "611 passed, 0 failed". The archive name does
not collide because the staged state already removes the old `archive/2026-12-16-default-chart-rendering/`. In the live
worktree (staged state), `check-openspec-hygiene.mjs` passes, `check-spec-structure.mjs` passes, and
`openspec validate default-chart-rendering --strict` prints "Change 'default-chart-rendering' is valid".
`workflow-state.md` in the change dir is excluded through `.git/info/exclude`, so it is not a stray-file finding.

**Round-3 non-blocking notes, all taken up:** restored chartType clause; rollback wording (panel rows, export files,
journals); stale-comment list; `== null` in both frontend checks; `PanelAppearanceWireGoldenSpec` listed as a deliberate
edit; first-run persona charts mentioned; `withCompleteChartAppearance` keeps its other defaults and loses only `legend`.

**New-issue sweep:**
- Writers. In backend main, `ChartLegend`/`ChartAppearance.Default` appear only in the model, the protocol format and
  `PanelAppearance.scala:84`. In frontend `src`, the only legend default is render-time (`chartAppearance.ts:192`). helio-mcp
  fills in a legend only at `placementAppearance.ts:24` and `panels.ts:32`, the two bases D8 names.
- AC6, D8, the delta and tasks 7.1-7.8 agree with each other. I found no placeholders or TBDs.

### Verdict: CONFIRM

### Non-blocking notes

- `proposal.md` "Modified Capabilities" still lists `echarts-chart-panel` and `chart-reference-lines`, but the change dir
  no longer carries their deltas. Validation and archive are unaffected (verified). Consider annotating them as "applied by
  the first archive, 90091ce9e" so the reader is not confused.
- The ADDED scenario "helio-mcp sends no legend it was not given" names `update_panel_appearance` and `place_outputs` but
  not `create_content_panel`. D8 and task 7.1 do cover it. Adding it to the scenario would make the spec match the task.
- Task order in section 7 reads 7.1-7.5, 7.7, 7.8, 7.6. This is cosmetic, but executors tend to work top to bottom, and
  7.6 is the gate run.
- The re-archive's dated folder will no longer contain the two already-applied deltas. They remain in `90091ce9e` and in
  `openspec/specs/`. The PR body should say so.
