## Skeptic Report — final gate (round 3, skeptic-final-3.md)

Reviewed HEAD: 9ce89674c76f42f228556d33417dc0c41b825a43 (it merges origin/main 7107956d3).
Review base, resolved live with `resolve-review-base.sh`: 7107956d3fcbbfaf3478423955a0f23936fc17fc. origin/main has not moved since.
Scope: the whole PR, with emphasis on section 7 (D8 / AC6): commits 8e59facea, 83f3a0364, 641c6e2b6 and bd22f5067, plus the merge of main.

### What I verified (with evidence)

**The merge of main**
- The merge has no conflict resolutions: `git show --remerge-diff 9ce89674c` is empty.
- HEL-2043 (7107956d3) has no reference to `ChartAppearance`, `legend` or `seriesColors` in the files it touches. The proposal and patch-set code it adds does not build a chart appearance. On the frontend, HEL-2043 changed only `OutputPanelContent.tsx` (a table `refreshSeq` prop) under panels/ui. helio-mcp `apiTypes/panels.ts` has no legend type.
- The lockfiles have not changed since `npm ci`. The installed `frontend/node_modules` matches the lockfile exactly; the only packages missing are platform-optional ones.

**Gates I re-ran myself on HEAD, after the merge**
- Backend, run with `nice -n 19 sbt -J-Xmx3g testOnly` on the lane DB:
  - 9 suites, 69 tests, 0 failed: PanelLegendOptionalRoutesSpec, PanelLegendSeamSpec, PatchSetLegendlessChartRestoreSpec, PanelAppearanceWireGoldenSpec, PanelAppearanceMergeSpec, ApiRoutesAppearancePatchSpec, ApiRoutesImportRoundTripSpec, PatchSetUndoInverseSpec and PatchSetApplyServiceSpec.
  - 7 suites, 91 tests, 0 failed: HEL-2043's AssistantPatchProposalOutcomeSpec and AssistantPatchProposalLinksSpec, plus five patch-set undo, rollback and parity specs.
  - Both runs compiled the whole test tree against the merged main source.
- Frontend:
  - `npm run typecheck`: exit 0.
  - Root `npm run lint`: exit 0. `format:check`: clean.
  - jest on panels/ui, utils, theme and adminUsage: 308 suites, 3746 tests passed.
  - jest on assistant, patchSets, dashboards, outputHistory, outputEditor, panels/state, panels/hooks and shared/session: 282 suites, 2546 tests passed.
- helio-mcp: jest 123 suites, 1300 tests passed. `tsc --noEmit`: exit 0.
- Schemas and specs:
  - `npm run check:schemas`: clean.
  - `openspec validate default-chart-rendering --strict`: valid.
  - `npm run check:openspec`: clean.
- e2e: `hel1566-chart-labels-edge` and `hel1566-chart-defaults`, 2 workers, lane DB, servers on 6998/9905 started with `start-servers.sh` and asserted, **14/14 passed** after the merge. No other Playwright test run was active. I did not use the shared MCP browser.

**AC traces**
- **AC1 to AC5** were traced and CONFIRMed in skeptic-final-2 at an earlier head. Since then:
  - the frontend chart code has changed only `chartAppearance.ts` (`chart.legend ?? {show:true, position:"top"}`, `:192`) and a comment in `theme/appearance.ts`;
  - the chart jest folders above and the 14 e2e tests are green after the merge.
- **AC6: backend**
  - `ChartAppearance.legend` is `Option[ChartLegend]` and `Default.legend = None` (`ChartAppearance.scala:14,34`).
  - A patch uses `_.orElse(Default.legend)`, so `legend: null` makes the legend absent (`:171`).
  - The json format (`PanelProtocol.scala:266`, jsonFormat5, no NullOptions) omits an absent legend.
  - Reading every `legend`/`ChartAppearance` reference in `backend/src/main/scala` turns up no other writer that fills one in.
- **AC6: routes.** `PanelLegendOptionalRoutesSpec` covers PATCH, a second PATCH, updateBatch, create and batch create with no legend stored. It also covers create still answering 400 without seriesColors, tooltip and axisLabels, `legend: null` clearing the legend, and a stored legend kept through an unrelated PATCH.
- **AC6: patch-set undo and rollback.** Both inverse builders add an explicit `null` for a missing `legend` or `chartType` (`PatchSetApplyRollback.scala:299-302`, `PatchSetUndoInverse.scala:41-44`). `PatchSetLegendlessChartRestoreSpec` covers both paths. evaluation-6 mutated each builder on its own, and each mutation failed only its own test.
- **AC6: helio-mcp.** Both completion bases dropped `legend`. The tests cover:
  - `place_outputs` with no legend and with `legend: null`;
  - `create_content_panel`;
  - `update_panel_appearance` sending exactly what it is given.
- **AC6: contract**
  - `panel-appearance.schema.json` no longer lists `legend` as required.
  - The patch schema documents `null`.
  - The api-contract skill documents the change.
  - Seam fixtures exist and are pinned on both sides: by `PanelLegendSeamSpec` on the backend and by `panelAppearanceLegend.contract.test.ts` on the frontend.
- **AC6: existing data is kept**
  - A stored row with a legend round-trips byte for byte (`PanelAppearanceWireGoldenSpec`, new case).
  - Import keeps a stored legend (`ApiRoutesImportRoundTripSpec:358`).
  - There is no migration in the diff.
- **AC6: end to end.** e2e `hel1566-chart-labels-edge.spec.ts:77` PATCHes a chart with no legend through the real route, then reads `legend.show` from the live ECharts instance: false. The `:148` cases keep a stored side legend.
- **Rollback note.** `design.md` D8 has the "cannot be rolled back to a backend that requires `legend`" paragraph, and `proposal.md` (Impact) says the same.
- **Spec delta.** The MODIFIED "Panel appearance chart merges partially" requirement keeps every scenario from the main spec and adds the legend parts. The other two deltas were applied by the first archive (task 7.8).
- **File length.** `PatchSetApplyRollback.scala` is 391 lines, under the ~400 limit.

**UI judgement.** Section 7 adds no new UI. Its only visible effect is that a panel written without a legend draws none on a single series. I looked at the screenshots from my own e2e run, light and dark at 390 px:
- the single-series bar chart has no legend, and its labels wrap or end in an ellipsis evenly;
- the Goal label sits inside the canvas in dark.

Both match the CONFIRMed look from skeptic-final-2. Evidence:
- `/home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/e2e-evidence/HEL-1566/phone-light-bar5.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/e2e-evidence/HEL-1566/phone-dark-goal.png`

No mtime-ordering claims are relied on.

### Verdict: CONFIRM

The code, contract, tests and spec for the whole PR ship at 9ce89674c, and the merge of main broke nothing I could find.

### Delivery preconditions (the orchestrator, not the executor, owns these; the auditor should check them before merging)
1. **The PR body on GitHub is stale and contradicts AC6.** PR #1517's head on GitHub is still b9d3ab2ae: six commits are unpushed. The body was written before section 7 (scratch `pr-body.md`, 2026-12-16 21:40). Rewrite it when pushing. In the current text:
   - "with nothing stored changing" is wrong;
   - "The backend and helio-mcp complete a partial chart write with that same default legend, so panels placed that way keep it too" is now false;
   - there is no rollback statement.

   The rewrite must describe D8:
   - partial writes through the API and helio-mcp store no legend;
   - `legend: null` returns a panel to the automatic legend;
   - existing stored legends are kept, with no migration;
   - **a release with this change cannot be rolled back to an older backend**, as the owner accepted.

   It must also list section 7's tests and the deliberate `PanelAppearanceWireGoldenSpec` golden changes, and update the review history: design REFUTE/CONFIRM rounds 3 and 4, evaluation 6 FAIL and 7 PASS, and this gate.
2. Archive the change again before merging. The change dir is back under `openspec/changes/`, and the hygiene check reports it as "complete but in flight". Only the panel-appearance-settings delta remains to apply.

### Non-blocking notes
- `tasks.md` section 7 skips 7.6 (7.5 is followed by 7.7).
- `mutations.md`: the prose lines after row 14b break the Markdown table (also noted in evaluation-7).
- The frontend `== null` branch for a client-side `legend: null` is still not mutation-checked. This is harmless, because the backend never sends `null`.
