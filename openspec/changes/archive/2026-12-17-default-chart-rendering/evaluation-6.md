## Evaluation Report — Cycle 5 (evaluation-6.md)

Scope: commit 83f3a0364 "Store no legend for a partial chart appearance write" (tasks.md section 7, design D8, AC6).
Reviewed HEAD 83f3a0364e1355a46e20a00c8b36e1f287a4f8f2; review base resolved live: 22acce0707fd (origin/main = merge-base).
Fresh evaluator: the earlier evaluator was lost when the machine rebooted.

### Gates (run by this evaluator, in WORKTREE_PATH, after `cd frontend && nice -n 19 npm ci`)

| Gate | Result |
| ---- | ------ |
| `npm run lint` | exit 0 |
| `npm run format:check` | exit 0 |
| root jest (helio-mcp + scripts), 3 workers | 134 suites / 1382 tests passed |
| frontend jest, `--shard=1/2` and `2/2`, 3 workers | 638 + 637 suites, 6159 + 6936 tests, 0 failed |
| `npm --prefix frontend run build`, `npm run typecheck`, helio-mcp typecheck, `npm run check:schemas` | all exit 0 |
| backend, `nice -n 19 sbt -J-Xmx3g testOnly` in 7 package shards plus a shard of every spec that names the legend | 1183 suites run, 0 failed, 0 aborted. That is every `*Spec.scala` under `backend/src/test/scala` (I counted 1183), so the shards add up to a full testFull |
| e2e `hel1566-chart-labels-edge.spec.ts` + `hel1566-chart-defaults.spec.ts`, 2 workers, lane DB, servers on 6998/9905 | **13 passed, 1 failed** (see Phase 2 issue 1) |

Persisted evidence:
- e2e run: `/home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/eval6-e2e-hel1566.txt`
- independent raw backend red: `/home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/eval6-red-backend.txt`
- per-builder mutations: `.../eval6-mutA.txt` (rollback only), `.../eval6-mutB.txt` (undo only), same directory

### Phase 1: Spec Review — FAIL

- AC6 is met in the code. I checked every backend writer and reader of a chart appearance in `backend/src/main/scala`:
  - `ChartAppearance.applyPatch` (PATCH and updateBatch through `PanelAppearance.applyPatchJson`, called from `PanelServiceHelpers` and `PanelMutationRepository`)
  - create and batch create (`chartAppearanceFormat`, `jsonFormat5` with `Option` legend)
  - snapshot/import (`DashboardSnapshotRepository:178` and `DashboardProtocol:261` pass `chart` through unchanged)
  - the two patch-set inverse builders
  - first-run persona charts (`FirstRunDashboardService:173` PATCHes `{chartType}` only)

  Proposals no longer build a chart appearance: no `ChartAppearance` reference under `services/proposals`, and the proposal schema's chart fields are "decoded but never applied". No SQL or resource reads `legend`; the only resource hit is the V117 output-config migration, which is unrelated. In helio-mcp, exactly two completion bases exist, and both dropped `legend`. The schemas that inline the chart (`create-panel-request`, `create-panels-batch-request`, `panel.schema.json`) all `$ref` `panel-appearance.schema.json`, so removing `legend` from its `required` list covers them.
- No migration is needed. Stored rows with a legend decode and write back byte for byte, which the new `PanelAppearanceWireGoldenSpec` case proves. No ESCALATION.
- **Issue (planning artifacts and tasks):** task 7.9 is ticked "affected jest and e2e", but no e2e was run, and the affected e2e now fails (Phase 2 issue 1). Task 7.5 is ticked as well. The live run below in fact proves the without-legend half of the 7.5 seam, but the committed spec asserts the opposite.
- **Issue (planning artifact):** `design.md:21` (D1) still says "`chart.legend` cannot be cleared to absent today". D8 made `legend: null` clear it.
- The constraint C1 (driver brief) is not fully honored in the red evidence. See Phase 2 issue 2.

### Phase 2: Code Review — FAIL

1. **A committed e2e fails because of this change.** At `e2e/hel1566-chart-labels-edge.spec.ts:94-95`, the test PATCHes `stored("Endpoint")` (no `legend`) through the real route and asserts `expect(named.legend).toBe(true)`, with the comment "The server stores a top legend with any chart appearance". After D8 the server stores no legend, the single-series chart correctly draws none, and the test fails: `Expected: true, Received: false` (see the persisted e2e run). This failure would turn the PR's e2e CI leg red. `e2e/hel1566-chart-labels-edge.spec.ts:36` has the same stale claim ("the server adds a top legend unless `legend` is given"). The behaviour is right and the test is wrong.
2. **The red evidence is not in the required form.** In `red-run.txt`'s section-7 block:
   - the sbt block went through grep, with the Flyway lines and stack frames removed;
   - the helio-mcp block replaces the failure bodies with a summary line ("every failure received ...");
   - the frontend block has no Ajv error.

   The owner triage rule (2026-12-14, in the driver brief) asks for raw runner output saved verbatim, not a condensed summary. In substance the red holds. My own raw re-run against 8e59facea's `backend/src/main` plus the four pre-change test files gives the same result exactly: 10 failed and 3 passed, with the same failing names (persisted `eval6-red-backend.txt`). So this is a form defect, not a false claim.
3. **M14 is checked per builder (my run, scratch `git worktree add --detach`, removed afterwards):**
   - Emptying only `PatchSetApplyRollback.fullChartPatch`'s `Seq` fails only the rollback test.
   - Emptying only `PatchSetUndoInverse.fullChartPatch`'s `Seq` fails only the undo test.

   So each builder is failable on its own. The section-7 red for `PatchSetLegendlessChartRestoreSpec` failed on decoding ("missing required member 'legend'"), not on builder logic. That is why the per-builder mutation is the real proof, and it holds.
4. Other checks:
   - File lengths: `PatchSetApplyRollback.scala` grew 383 -> 391, `buildChartOption.ts` is 392. Both are under the ~400 limit.
   - The two `fullChartPatch` copies are a deliberate, documented duplication: the inverse builders are kept independent on purpose.
   - Lint and format are clean, there is no dead code, and type safety holds (`Option` throughout, `== null` on the client).
   - The regression check on sections 1-5: `buildChartOption.ts` changed one operator (`=== undefined` to `== null`), and `theme/appearance.ts` changed only a comment. The full frontend jest is green, and so are the 13 other HEL-1566 e2e tests.

### Phase 3: UI Review — FAIL

Triggers matched (`frontend/**`, `schemas/**`). I started the servers with `start-servers.sh` on the lane DB `helio_hel1566` (DATABASE_URL exported in the same command) and ran the two HEL-1566 e2e specs: 2 workers, no other Playwright run active, own Chromium. I did not use the shared Playwright MCP browser. I stopped the servers with `stop-servers.sh`, and ports 6998 and 9905 are free.
- The without-legend seam holds live: a chart PATCHed through the real route without a legend renders with no legend on a single series. The 7.5 behaviour is right, but the committed assertion (issue 1) says the opposite and fails.
- The stored-legend seam holds live: the side-legend cases (`stored(..., {show:true, position:"left"|"right"})`, edge spec :148) and the hidden-legend cases pass.
- Light and dark 1440x720 and 390x844 pass for every other HEL-1566 test.
- This change touches no new interactive elements and no new loading, empty or error states.

### Overall: FAIL

### Change Requests
1. `e2e/hel1566-chart-labels-edge.spec.ts:94-95`: change the assertion to `expect(named.legend).toBe(false)`, and change the comment to say that a stored chart appearance without a `legend` keeps the automatic legend (D8), so this single-series chart draws none. Fix the `stored` doc comment at `:36` the same way ("no legend is stored unless `legend` is given"). Then re-run both HEL-1566 e2e specs (2 workers, lane DB) and confirm 14/14.
2. `openspec/changes/default-chart-rendering/red-run.txt`, section-7 block: replace it with verbatim runner stdout, saved with Write, for all three runs:
   - the sbt run, Flyway and stack lines included;
   - the helio-mcp jest run with its failure bodies;
   - the frontend jest run with its Ajv failure.

   Re-run them against the pre-implementation code in a `git worktree add --detach` scratch copy (8e59facea's `backend/src/main`, the helio-mcp completion files and the schema, with the new tests). Do not condense or filter the output. Long is acceptable; filtered is not.
3. `openspec/changes/default-chart-rendering/tasks.md` 7.9: tick it only after the e2e run in CR 1. Name the e2e specs that were run.
4. `openspec/changes/default-chart-rendering/design.md:21` (D1): replace "(`chart.legend` cannot be cleared to absent today; `chart: null` clears all of it)" with a sentence saying that `chart.legend: null` now clears it (D8).
5. `openspec/changes/default-chart-rendering/mutations.md`, row 14: record each builder separately (rollback only fails the rollback test, undo only fails the undo test). This evaluation reproduced both splits.

### Non-blocking Suggestions
- `frontend/src/features/panels/ui/panelAppearanceLegend.contract.test.ts:69` renders `{ ...chart, legend: undefined }`, which overrides the fixture rather than rendering it as stored. Render `buildDefault(NAMES, { chart })` directly. The test above it already pins that the fixture has no legend, so the override only weakens what the test claims it does.
- The frontend `== null` branch is not mutation-checked: no test sends `legend: null` to the client. This is harmless, because the backend omits `None`.
