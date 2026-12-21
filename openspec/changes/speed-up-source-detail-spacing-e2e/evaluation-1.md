## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD 3ad6e8e1e562564f2b609576079f3a36db5e8e0e against the base d8260a94772ba6ca4579c0c0edfe515b79185792. The base was resolved live with resolve-review-base.sh. The commits are f017aa995 (plan + red) and 3ad6e8e1e (spec split).

### Phase 1: Spec Review — PASS
Issues: none.

- **AC1: time spread over steps, no stall.** step-breakdown.txt and trace-summary.txt are committed. They show page loads dominating and no single request or render stalling. No product finding was raised.
- **AC2: cheaper tests, no test.slow().** The :145 test is split per theme (one `test` per viewport x theme, spec.ts:146-247). The throwaway `/sources` visit plus `setTheme` was replaced by a `page.addInitScript` call before `registerAndLogin` (spec.ts:152). The split tests carry no `test.slow()` or `test.setTimeout`. The only `test.slow()` is the unchanged :243 sibling (spec.ts:256).
- **AC3: every assertion and every M| line kept.** Checked with `git diff -w`: the measurement body is byte-identical. Only the try/finally boundary and the theme setup moved. Every `near`/`expect` survives inside the per-theme body, including `near(sqlActions, restActions)` at spec.ts:211, so the REST and SQL measurements are still compared within one test.
  - M-line set from the before-run vs my own fresh run: the same 72 lines, labels and values identical (`diff` empty).
  - Executor's after run: the same 72 labels.
- **AC4: CI timings.** Task 3.3 is intentionally open (post-PR), as the orchestrator said. Not judged here.
- **AC5: no product code, file length.** Only `e2e/hel2010-source-warning-spacing.spec.ts` plus change-dir artifacts changed. The file is 359 lines (under ~400).
- **Constraint C1 (lane DB):** my own runs exported the lane DATABASE_URL (helio_hel2184) and DB_USER in the same command as start-servers.sh and as each Playwright run.
- **Constraint C2 (T rule).**
  - The three before runs gave :145 durations of desktop 13.7/13.6/13.5 s and phone 11.4/11.8/12.0 s, so the minimum is 11.4 s.
  - 0.75 x 11400 = 8550, floored to 500 ms = **8500 ms**. That matches the "Measured T" line in design.md.
  - The design.md line and red-scaled-timeout.txt were both committed in f017aa995, before the spec edit in 3ad6e8e1e.
  - The red output runs the OLD titles at `:145:9`, and both viewports fail with "Test timeout of 8500ms exceeded" (each 8.7 s, cut off after the light pass).
- **tasks.md:** 1.1-3.2 are checked and match the work. 3.3 is open by design.

### Phase 2: Code Review — PASS
Gates, run fresh by me in WORKTREE_PATH. No frontend/** or backend/** files changed, so jest/build/sbt are not triggered. Lint, format and typecheck were run because they were requested.

- `npm run lint`: exit 1, 24 errors. **All 24 are in `scripts/concertino/**/*.cjs`.**
  - Affected files: agent-guard, follow-up-policy, lib/ci-rollup, lib/follow-up-rules, lib/gate-verdicts, lib/guard-paths, lib/guard-shell, lib/merge-settings, lib/ticket-lookup.
  - The directory is gitignored (`.gitignore:107:/scripts/concertino/`).
  - `npx eslint --max-warnings=0 e2e/hel2010-source-warning-spacing.spec.ts` gives exit 0.
  - The executor's CON-313 claim is **verified**.
- `npm run format:check`: pass. `prettier --check` on the spec and the change-dir .md files: pass.
- `npm run check:e2e-types` (tsc -p e2e/tsconfig.json): exit 0. `npm run typecheck`: exit 0.
- **Skipped hooks (CON-185):** both commits used `-n`, and both commit messages disclose it with the CON-313 reason. They also say jest was not run (no jest-covered code changed), which holds for this test-only diff. The PR body must also state it (C-constraint); that is for the orchestrator/auditor.
- **Mutations.** Executor evidence, cross-checked by failure line. I did not re-run them because I do not modify code.
  - mutation-a: the 4 failures all point at spec.ts:176 (`near(restActions, 12)`, "expected 20, measured 12"), all 4 tests red.
  - mutation-b: the 4 failures all point at spec.ts:211 only (`near(sqlActions, restActions + 3)`, "expected 15, measured 12"), one per test. The two `near(x, 12)` checks did not fire, so this mutation does target the same-theme REST-vs-SQL comparison.
  - The committed spec has the original `near(sqlActions, restActions)` and `near(restActions, 12)`, so both mutations were reverted.
- **Quality.**
  - `setTheme` is still used by :243 and :300, so it is not dead code.
  - The new comments carry the reason, which meets the CONTRIBUTING.md ticket-ref rule.
  - Per-test users (label `p<width><l|d>`) keep the per-user request budget unshared.
  - Cleanup DELETEs remain in a `finally` per test.
  - No over-engineering.

### Phase 3: UI Review — N/A
No trigger paths changed (frontend/**, ApiRoutes.scala, schemas/**, openspec/specs/**). As the orchestrator asked, I still re-ran the spec file against the live app:

- **Full file, default timeout, 1 worker, lane DB:** 8 passed (1.2 m).
  - Split tests: desktop light 7.5 s, desktop dark 5.7 s, phone light 5.7 s, phone dark 5.7 s.
  - The old combined test took 13.5-13.7 s (desktop) and 11.4-12.0 s (phone) locally.
  - :243 took 17.2/11.8 s; :300 took 8.3/7.7 s.
- **`--timeout=8500 --grep "source detail panel"`:** 4 passed (6.1/5.6/5.6/5.6 s), where the old test failed at both viewports.
- **The init-script theme takes effect.** My run's desktop-dark-rest-open.png renders dark and desktop-light-rest-open.png renders light.
- Servers were started via start-servers.sh (assert-phase PASS) and stopped with stop-servers.sh (`STOPPED ports=7616,10523`, both ports 000 afterwards).

Raw outputs, in /home/matt/Development/helio/.concertino/scratch/HEL-2184/eval1/:
- full-default.txt
- scaled-T.txt
- lint.txt
- m-before-values.txt
- m-mine-values.txt

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- In my run, desktop-dark-rest-open.png shows the connector as a raw id (`817426d3-...`), while the light shot shows `hel2010-conn-... (rest_api)`. The connector name had not resolved when the screenshot was taken. No assertion depends on it and the gaps are identical, but the evidence screenshots are not uniformly settled. Optional: wait for the connector label before `shot()`. Not required by this ticket.
- Task 3.3 / D4: report all four PR-CI timings, and escalate if any is over 20 s.
