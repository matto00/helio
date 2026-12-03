## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: 2a91f91ca670f4fd7aef9df445abbd2973788965. Diff base was resolved live with resolve-review-base.sh: 89dc47139079a4386b635c859ada990ceb1ae1b5.
My scratch output is in /home/matt/Development/helio/.concertino/scratch/HEL-1768/skeptic1/.

### What I verified (with evidence)

- **Spawn guard.** assert-cwd.sh returned `READY ambient=/home/matt/Development/helio branch=feature/mcp-panel-layout-patch/HEL-1768`.
- **Diff scope.** One commit. It touches helio-mcp only: movePanels.ts and movePanelsHandler.ts (new), placements.ts, placementsHandlers.ts, writeDeletesLayout.ts, apiTypes/panels.ts, server.test.ts, README.md, the seam script, two spec files, and the change dir. No backend, frontend or schema changes. There is no UI, so step 4 does not apply.
- **AC1 (only the named panels change, and the result carries the new version): MET.** `buildPatch` copies each named breakpoint as stored and overwrites only the fields that were named. Breakpoints that are not named are never added to the PATCH body. The backend keeps unsent breakpoints (`DashboardWrites.applyUpdate` / `LayoutPolicy.resolveOnLive`). I re-ran the live seam myself on lane DB helio_hel1768, ports 10107/7200 (seam.txt): RESULT GREEN on all 19 checks, including "one PATCH sent, lg only", "B and C untouched" and "result carries the new layoutVersion". The throwaway user was deleted by exact id.
- **AC2 (a concurrent edit is never silently overwritten): MET. This was the area I scrutinised hardest.**
  - Every PATCH sends `expectedLayoutVersion = base.layoutVersion`. The backend `LayoutCasRetry.run` refuses any mismatch immediately when `expected` is set, and the repository write is `WHERE layout_version = expected`. So a layout resolved against a stale read cannot be stored at all.
  - On a retry the base becomes `err.current`, which is the 409 body's dashboard, and only the named changes are re-applied to it.
  - `changedNamed` compares every named panel, in every named breakpoint, between the previous base and the conflict's layout. A move, resize, delete or add all count as a change, and any change returns `named_panel_changed` with no further PATCH.
  - The attempt bound is 3.
  - Mutations I ran myself, each reverted with `git checkout` (worktree left clean):
    - The evaluator's M1, guard disabled (`changed.length > 99`): reproduced exactly. 2 failed / 21 passed. The failures are "concurrent move of a named panel is surfaced" and "concurrent delete of a named panel is surfaced" (mut-m1.txt).
    - A new stale-base mutation that removes `base = err.current`: 1 failed, "a concurrent move of another panel survives the retry" (mut-stale.txt).
  - The live seam proves the case end to end against a real backend. The rival writes through a second client that does not use the wrapped fetch, so the first move_panels PATCH gets a genuine 409. After that, the rival's C placement survives the retry, and the rival's A placement stays stored with `named_panel_changed` surfaced.
- **AC3 (create_content_panel takes w/h): MET, with a spec caveat (see CR2).** `placementsHandlers.ts` creates the panel and then runs a single-item `autoLayoutDashboard`. The result carries the pack's `layoutVersion`, and a pack 409 is reported through `PlaceOutputsPackConflictError`. Live check: "sized panel is 12x6 in lg" and "A (existing) kept its placement".
- **AC4 (descriptions): the pointers are MET, but the cap claim in the spec is false (CR1).** I measured every registered tool through a real MCP client (desclen.mts). The descriptions this change touches are well under the cap: move_panels 1550, update_dashboard_layout 1631, place_outputs 1725, auto_layout_dashboard 1804, create_content_panel 2007. However, **8** pre-existing tools exceed 4096: add_pipeline_step 25427, propose_pipeline 8176, apply_combined_proposal 6908, analyze_pipeline_proposal 6747, create_pipeline 6347, update_output 6277, add_output 6054 and apply_patch_set 5510. (The evaluator listed 9; apply_pipeline_proposal is actually 4075, which is under.) This PR does not grow any of them.
- **AC5 (file length): MET.** The largest created or grown source file is 264 lines (the handler test); the handler itself is 257.
- **Gates, re-run fresh by me:**
  - `npx jest --maxWorkers=3 helio-mcp`: 112 suites / 1157 tests passed, exit 0.
  - helio-mcp `npm run typecheck`: exit 0.
  - `eslint helio-mcp --max-warnings=0`: exit 0.
  - `prettier --check` on helio-mcp and the change dir: exit 0.
- **Evidence items:**
  - red-run.txt is a real pre-implementation red: compile failure, then 9 failed / 1 passed with "Tool move_panels not found".
  - mutations.txt: I independently reproduced M1.
  - live-seam-transcript.txt matches my own re-run.
  - The red run was not committed separately (there is only one commit). The evaluator recorded that the pre-commit typecheck refuses it, which lane rule C12 allows when the .txt is kept.
- **Evidence integrity.** No verdict here depends on mtimes or directory placement. Everything rests on command outputs, mutation results and line citations.

### Verdict: REFUTE

The code is sound and AC2 holds under mutation and against a live backend. The refutation is about the spec delta. It will be archived into `openspec/specs/` as binding truth, and two of its statements are false against the shipped system. Both fixes touch artifacts and wording only.

### Change Requests

1. **`specs/mcp-panel-composition-tools/spec.md:72` and `:77` state an invariant that is false at HEAD.** They say "Every tool description SHALL stay within 4096 characters" and "no description exceeds 4096 characters", but 8 registered tools exceed 4096 (measured above). The test that backs the claim (`movePanelsSeam.test.ts:224`) checks only the five layout tools.
   - Narrow the requirement and the scenario to what is true and tested: the descriptions of `move_panels`, `place_outputs`, `create_content_panel`, `update_dashboard_layout` and `auto_layout_dashboard` stay within 4096.
   - Make the same correction to `tasks.md:18` (3.2 is ticked but claims "a 4096-char test covering every registered tool") and to `design.md:73`.
2. **`spec.md:62` ("sizes exactly that panel at 12x3") is false for the stored geometry.** For `type: "markdown"` the backend clamps the height to minH 5 (`PanelPacker.scala` Bounds: Markdown/Image/Form minH 5). The executor hit this in the live seam: h:3 was stored as h=5.
   - Reword the scenario so it asserts what is actually true: the auto-layout request carries 12x3, and the stored size is subject to the kind's minimum. Alternatively, use a size that is not clamped.
   - Add one clause to the `create_content_panel` description (`placements.ts`) saying sizes are clamped to the kind's readable minimum, as `auto_layout_dashboard` does. Otherwise an agent that asks for h:3 is silently given h:5, and the result does not report the stored size.

### Non-blocking notes

- AC4's literal wording ("every tool description stays within the cap") assumed all tools were already under the cap, which was never true. I read it as "this change pushes no description over the cap", and the change meets that. The 8 over-cap descriptions are a follow-up candidate for the orchestrator to raise under the triage policy; this PR did not cause them.
- `scripts/movePanelsSeam.ts:41` has an `any` eslint-disable with no stated reason.
- In the README, the inline code span "currentLayoutVersion, dashboard, nextStep}" wraps to column 0 inside a bullet. This is cosmetic.
- Design observation, not a defect: a retry's live-panel check relies on `changedNamed` plus `verifyWritten`, because the 409 body carries no `panels`. A named panel deleted concurrently is caught as `named_panel_changed`, and the mutation run confirms it.
