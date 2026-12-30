## Standing Constraints

- [C1] Red evidence (`evidence/hel2335/`) was taken before the repair; never edit it. Runner output is saved verbatim, never retyped.

### Tests

- [x] 1.1 Add `e2e/support/chartReady.ts` with `waitForChartCanvas(scope)` per design D1.
- [x] 1.2 Use it in the six places of design D2; in `cases.ts` scope it to the dialog and keep the height poll; in the chart-entrance spec it replaces the table-row wait and its comment.
- [x] 1.3 Forced probe through the helper, both themes, with the delays of `forced.txt` (6.5 s each) and of `forced-code-never-in-time.txt` (code 12 s): green; save the output.
- [x] 1.4 The three "can fail" runs of the Proof section: each red at its own step; save the output.
- [x] 1.5 One-core cold runs, 3 rounds of light and dark, with the script used before the repair, plus 2 rounds of the nightly cells of the `hel1584` surface matrix and `hel1774` pipeline editor specs (pass `dark` to `cold-run.sh`, which is what turns the nightly cells on; each output must count 4 tests): no failure at `waitForChartCanvas`; any other failure recorded with its cause (design, Proof); save the table.
- [x] 1.6 Nightly copies of the affected files (`hel1774-modal-scroll-pipeline-editor` included) at normal speed, 3 times, and their pull-request cells once: all green; save the output.
- [x] 1.7 `npm run lint`, `npm run typecheck` (and the e2e type-check, if separate), format check, `check:test-rules`.
- [x] 1.8 No probe file is left in `e2e/`; servers stopped.
- [x] 1.9 Anchor the three ignore patterns of `jest.config.cjs` (design D4), in its own commit with the hooks on.
- [x] 1.10 Prove D4 as the design's Proof section says: file lists old and new, for the main checkout's path and four worktree paths; save the output.
- [x] 1.11 Run the hook's check steps from a `backend/`, a `docs/` and an `e2e/` path; repair a hit only if it blocks the hook and is as small, else report it; save the result; remove the throwaway worktrees.
