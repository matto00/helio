## Evaluation Report — Cycle 6 (evaluation-7.md)

Scope: commit 641c6e2b6 "Fix the stale legend e2e assertion and the section 7 evidence". It answers the change requests in evaluation-6.md.
Reviewed HEAD: 641c6e2b643c4e8202b19509e486b6f7a65dd297. Review base, resolved live: 22acce0707fd.

The commit touches only test and documentation files:
- `e2e/hel1566-chart-labels-edge.spec.ts`
- `frontend/src/features/panels/ui/panelAppearanceLegend.contract.test.ts`
- `design.md`, `mutations.md`, `tasks.md`, `red-run.txt` and the new `red-backend-8e59facea.txt`

No production source changed in `backend/`, `frontend/src`, `helio-mcp/src` or `schemas/`.

### What was re-run, and why

- **Re-run:**
  - `npm run lint`: exit 0
  - `npm run format:check`: clean
  - frontend `npm run typecheck`: exit 0
  - `panelAppearanceLegend.contract.test.ts`: 4/4 passed
  - both HEL-1566 e2e specs (`hel1566-chart-labels-edge`, `hel1566-chart-defaults`): **14/14 passed**. Run with 2 workers on the lane DB `helio_hel1566`, servers on 6998/9905 started with `start-servers.sh` and stopped with `stop-servers.sh`. No other Playwright test run was active. Evidence: `/home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/eval7-e2e-hel1566.txt`. This agrees with the executor's `e2e-hel1566-cycle6.txt` (14 passed).
- **Not re-run:**
  - **sbt suite and frontend build:** no backend or production frontend source changed since cycle 5. In cycle 5, at 83f3a0364, all 1183 backend suites and the build were green (evaluation-6.md).
  - **Full frontend jest:** only one test file changed, and I re-ran it. The executor's commit hook also ran the full jest suite.

### Phase 1: Spec Review — PASS
- CR1 is done. The `:94-95` assertion now expects `false` and cites D8, and the stale comments at `:36` and `:94` are fixed. Both specs pass 14/14.
- CR3 is done. Task 7.9 now names both e2e specs and the 14/14 result.
- CR4 is done. `design.md:21` now says `chart.legend: null` clears the legend back to the automatic one.
- CR5 is done. M14 is split into 14a and 14b, which cite my per-builder runs.
- The constraint C1 / owner red-evidence rule is met. See Phase 2.

### Phase 2: Code Review — PASS
- **Red evidence (CR2):**
  - The helio-mcp and frontend blocks in `red-run.txt` are now complete, unfiltered jest output: failure bodies, diffs, code frames and summary lines. They come from a detached scratch worktree at 8e59facea that holds only the section-7 tests.
  - The backend block points to `red-backend-8e59facea.txt`. That file is byte-identical (`cmp`) to my raw run, `eval6-red-backend.txt`, which has 867 lines and no filtering. Running the same command against the pre-implementation code gives 3 succeeded and 10 failed.
  - **Ruling:** this meets the owner rule. The rule asks for the raw runner output of the red run, committed verbatim. The file is exactly that, and `red-run.txt` says it came from the evaluator's run rather than the executor's. The executor reran the same command at the same code state and reports the same result, with the same ten failing names. Who ran it does not change that this is raw red output from the pre-implementation code.
  - I scanned the file for credentials and URLs with a password: nothing found. It names only missing environment variables, never their values.
- **Contract test:** it now renders the fixture as stored (`buildDefault(NAMES, { chart })`), which was the cycle-5 suggestion.
- No regressions. Lint, format and typecheck are clean.

### Phase 3: UI Review — PASS
- The section-7 seam is shown live on the real routes:
  - A single-series chart PATCHed without a legend draws no legend (edge spec `:77`).
  - Stored hidden legends and stored side legends are kept (`:124`, `:148`).
- Every other HEL-1566 case passes in light and dark at 1440x720 and 390x844.
- This cycle changes no interactive element and no UI state.

### Overall: PASS

### Non-blocking Suggestions
- `mutations.md`: the two prose lines added after row 14b sit in the middle of the table. Rows 15 and 16 now come after a paragraph, so Markdown no longer renders them as part of the table. Move the two lines below row 16.
- `evaluation-6.md` is untracked in the worktree. The orchestrator should commit it with this report, if the change dir is meant to keep every evaluation.
