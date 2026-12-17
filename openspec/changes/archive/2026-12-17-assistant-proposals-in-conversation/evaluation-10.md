## Evaluation Report — Cycle 10 (evaluation-10.md)

Reviewed commit: `9e7a3d0f107ec7418558031fe19e374fc2a0aacb` (HEAD, verified). Live review base `22acce0707fd27c80b05e2d9e74e1e39c8c0baf9`
(origin/main, from `resolve-review-base.sh`; origin/main is an ancestor of HEAD). Change since evaluation 9: `7ba51fccf` (skeptic-final-3
CR1 and CR2) and `9e7a3d0f1` (merge of main with HEL-1716, outcomes migration renumbered to V162). Everything below comes from my own
runs unless marked "cited".

Summary: both skeptic-final-3 change requests are fixed in code and tests, and the fixes are proven red by mutation. Every gate is green.
Two documentation items remain. Both are narrow and doc-only: one sentence in the API-contract skill and two table cells in
`refresh-matrix.md`. I return FAIL only because of them.

### Phase 1: Spec Review — FAIL (doc-only)

**Skeptic-final-3 CR1 (the all-Outputs list stays stale after an apply or an Undo): FIXED.**
- `refreshListsForEdits.ts:43` now dispatches `refreshAllOutputs()` for pipeline, step, Output and data source edits (apply "all" and
  Undo) when `outputs.allStatus !== "idle"`. `allOutputsThunks.ts` never sets `loading` over a list that is already shown. Only the
  newest read of either thunk writes (`allRequestId`), and a failed re-read keeps the list.
- `useDashboardMeta.ts` subscribes to `subscribeOutputRefresh`, with sequence guards for each Output and each pipeline.
- Mutation M1 (I applied it, then restored it with `git checkout`; the tree is clean afterwards): I removed the `refreshAllOutputs`
  dispatch.
  - jest `refreshListsForEdits*`: **5 of 11 failed**.
  - e2e (`HELIO_REFRESH_MATRIX=1`): **4 of 4 failed**, all on their real assertions:
    - `hel2043-card-output-names` failed on `card.getByText('Fresh out card-names')`.
    - The palette cells `output-update`, `output-create` and `output-delete` failed on `outputRows(...)` `toHaveCount`.
  - With the code restored, all of them pass in the full run below.

**Skeptic-final-3 CR2 (the palette tests could not fail): FIXED in the tests. Its doc part is only half done.**
- `e2e/support/hel2043-palette.ts` `outputRows` excludes the `Ask the assistant` row. `searchPalette` waits until that row is visible
  and then settles before checking that a name is absent. A deleted-Output cell was added.
- Probe (a temporary spec, deleted after the run, tree clean), run on a nonexistent name `Zq ghost output never made 7741`:
  - The new locator with `toHaveCount(1)` **FAILED**: it finds no row for a name nobody made.
  - The old locator `getByRole("option", { name })` with `toBeVisible` **PASSED**. That reproduces the skeptic's finding: the old
    check could not fail.
- The doc part: the skeptic asked for `refresh-matrix.md` lines 254 and 268 to be corrected. They still say "green before and after:
  its index follows the pipeline list refresh" (254) and "as expected (no change needed)" (268). A correction was added further down,
  at lines 419-423 ("The earlier statement here that the palette needed no change was wrong"). It is not on the rows themselves, so a
  reader of the cell table still gets the wrong claim. A row for the dashboard card's Output names was added to the cycle-11 survey
  (line 390). See CR2 below.

**The V162 renumber.**
- The migration file is a 100% rename (`V162__assistant_proposal_outcomes.sql`). origin/main has no V162 (`git ls-tree` after a fresh
  fetch). V161 on main is `V161__password_reset_grants.sql`. `check:migration-versions` exits 0.
- These name the table's version as V162: `RlsPolicyGuardSpec.scala:127`, `AssistantProposalOutcomeRlsSpec.scala:18,65`,
  `AssistantProposalOutcomeRepository.scala:25`, `design.md` D1, `tasks.md` 1.1/3.1, `proposal.md:9` and `workflow-state.md`.
- **Still V161: `.claude/skills/helio-api-contract/SKILL.md:13`** ("table `assistant_proposal_outcomes`, V161"). That file was last
  touched by the merge commit `9e7a3d0f1` itself. It is the tracked, canonical endpoint reference ("read it before changing or calling
  a route"), and V161 is now HEL-1716's migration. See CR1 below.
- `files-modified.md:3` also still says V161. That is the executor's historical handoff, so it is non-blocking.

**Other Phase 1 checks:**
- Acceptance criteria, task items, schemas and the non-retired CONSTRAINTS (C1-C13): no regression since evaluation 9.
- C13: the card-names and palette screens are now real cells in the opt-in grid.
- `tasks.md` 5.14 describes what was built.

### Phase 2: Code Review — PASS

Gates, all run by me on `9e7a3d0f1`:

| Gate | Result |
|---|---|
| Full jest (`npm test`: root, then frontend; 3 workers; lane DB exported) | root 134 suites / 1378 tests; frontend **1297 suites / 13087 tests**, all passed, exit 0 |
| `lint`, `format:check`, `typecheck`, `npm --prefix frontend run build` | all exit 0 |
| `check:migration-versions`, `check:openspec`, `check:spec-structure`, `check:schemas`, `check:e2e-types`, `check:scala-quality`, `check:tokens`, `check:repo-integrity`, `check:api-url-guard` | all exit 0 |
| Backend shard 1 (`nice -n 19 sbt -J-Xmx3g testOnly com.helio.api.routes.assistant.* *AssistantProposal* *RlsPolicyGuardSpec *V119OwnerFkMigrationSpec *FlywayMigration*`, lane DB) | 21 suites, **303 passed**, 0 failed |
| Backend shard 2 (`testOnly com.helio.api.ApiRoutes* *PasswordReset* *DashboardAuthoringRoutes* *RefinementRoutes* *AskRoutes*`: the route tree split and the merged HEL-1716 routes) | 34 suites, **300 passed**, 0 failed |
| Full `sbt testFull` | not rerun. Cycle 10 changed no backend behaviour (a route move plus a rename), and evaluation 9 cited the full suite green at `da54b2421` |

Code:
- `AssistantRouteGroup.scala` is a faithful move. It uses the same classes, constructor arguments and order. The outcome service is
  built once, as before. The two `concat` groups are mounted where the six routes used to be, so the tree is behaviour-preserving.
  `ApiRoutesTree.scala` is now 381 lines.
- `outputsSlice.ts`: the `fetchAllOutputs` cases moved into `allOutputsThunks.ts` without change, apart from the added `allRequestId`
  guard. The comment about pagination and dedupe is kept.
- `useDashboardMeta.ts`: the effects are now keyed on `refreshTick`, with sequence checks for each Output and each pipeline. The
  existing `eslint-disable` comments are carried over (they were already present).
- File sizes: every changed source file is at most 391 lines.
- No `any`, no dead code. No hook bypass on `7ba51fccf` ("No -n").
- `useDashboardMeta` mutation red (3 of 4): cited from `evidence/cycle11-jest-red-meta.json`, not rerun.

### Phase 3: UI Review — PASS

- Servers came up through `start-servers.sh` on 7475/10382 with the lane DB exported and no model key. `assert-phase servers` returned
  PASS.
- Full hel2043 + hel2042 + hel666 set with `HELIO_REFRESH_MATRIX=1` and 2 workers: **181 passed, 0 failed, 0 flaky, 1 skipped**. The
  skip is the expected `dashboard-delete | late answer ... follows the link` cell (the outcome has no link). The run took 12.6 min.
  These suites cover each proposal kind, apply, reject, failure and refresh at 390 and 1280 px in both themes.
- Cycle 10 adds no new UI surface. It only changes when data is re-read, so I did no manual breakpoint sweep. The visual states were
  accepted by skeptic-final-3.
- I stopped the servers with `stop-servers.sh` and confirmed both ports are free.

### Overall: FAIL

The code and the tests pass. The FAIL comes only from the two doc-only change requests below.

### Change Requests

Both are narrow and doc-only. Neither changes behaviour, and together they are one small round.

1. **`.claude/skills/helio-api-contract/SKILL.md:13`**: change "table `assistant_proposal_outcomes`, V161" to "V162". After the merge,
   V161 is `V161__password_reset_grants.sql` (HEL-1716), so the canonical contract now names the wrong migration for this table.
   Optional: also fix `files-modified.md:3` (`V161__...` to `V162__...`).
2. **`openspec/changes/assistant-proposals-in-conversation/refresh-matrix.md:254` and `:268`**: the skeptic asked for these rows
   themselves to be corrected.
   - Row 254, "Covered by": replace "cell 10 (green before and after: its index follows the pipeline list refresh)" with the truth:
     not refreshed before cycle 11, now re-read by `refreshAllOutputs` in `refreshListsForEdits`, and covered by the three palette
     cells and `hel2043-card-output-names`.
   - Row 268, "Actual before": replace "as expected (no change needed)" with "stale (the old check matched the assistant row and could
     not fail; red `cycle11-e2e-red-palette.json`)". Add the delete case to its Cell or Test column.

### Non-blocking Suggestions

- The CR1 card and palette e2e cells are opt-in only (`HELIO_REFRESH_MATRIX=1`). In the default CI run, the regression guard for CR1
  is the jest file `refreshListsForEdits.allOutputs.test.ts`, which went red under M1. That is acceptable, but worth knowing.
- `searchPalette` uses a fixed `waitForTimeout(800)` before checking that a name is absent. A failure is still caught, because a
  `toHaveCount(0)` that runs early can only pass wrongly on a list that has not rendered yet. A wait on the debounced results would be
  firmer.

### Critical Path (final cycle)

The only blockers are the two documentation edits above, both doc-only, plus a re-check by grep. No code or test change is needed.
Recommendation for the owner: approve one narrow, no-behaviour-change round under the small-extra-rounds rule. Then go straight to
delivery: re-check `git ls-tree origin/main` for V162 immediately before the merge.

### Process notes

- **Mutation edits in the delivery worktree.** M1 was written into `refreshListsForEdits.ts` with Write and restored with
  `git checkout`. The probe spec was created and then deleted. `git status` was clean after each.
- **Gate output outside the lane scratch folder.** The gate-loop output went to the session scratchpad
  `/tmp/claude-1000/s/763503473032/scratchpad/gate.out`, not the lane scratch. That file holds only gate stdout. Every later output went
  to `.concertino/scratch/HEL-2043/eval10-*`.
- **Nothing left running.** No process I started is still running: the servers were stopped, the sbt runs finished in the foreground,
  and no background job is left. The sbt process seen at the end belongs to another lane (different `testOnly` arguments) and was not
  touched.
