## Evaluation Report — Cycle 2 (evaluation-2.md)

**Reviewed:** HEAD 709dbcd2eaf8f2d8401cbb42bbbe6e9a04090629. That is the merge of origin/main adf06228a into the branch.

**Review base:** resolved live to adf06228a.

**Commits since cycle 1:**
- 90c119477: 390 px measurement.
- fac22470e: runner-captured red jest output.
- 709dbcd2e: merge of origin/main.

**Effect of the merge:** I checked every branch file from 2a037e2bb..fac22470e against HEAD.
- The merge changed none of them.
- main's changes touch none of the surfaces this PR edits.

**main has moved again:** origin/main is now 043f27138 (HEL-2178, which commits the Concertino sync's `.claude/settings.json` changes). The branch is one commit behind and needs one more merge from main before the final gate.

### Phase 1: Spec Review — PASS

#### Cycle-1 change request 1: verbatim red evidence

Resolved within what the owner ruled.

**The owner rulings, as recorded in `.concertino/runs/HEL-1875/events.jsonl`:**
- Line 31: `escalation.answered`, answer `capture-with-redirect`, `answer_source: human`, id HEL-1875-1797506510533-1c9708.
- Line 35: `escalation.answered`, answer `accept-jest-red`, `answer_source: human`, id HEL-1875-1797531490718-23d11f.
- Line 34: an `answer_discarded` for the second escalation, 27 ms after it was raised and before the human answer. I read it as clearing a stale answer.
- I can verify only these event records. `answer_source` is written by the orchestrator.

**`red-jest.txt` is now runner output.**
- 1332 lines, with raw ANSI colour codes, full DOM dumps and stack frames.
- It ends with jest's own lines: `Ran all test suites matching ...` and `Test results written to: ../openspec/changes/ai-disclosure-assistant-surfaces/red-jest.json`.

**`red-jest.json` agrees with `red-jest.txt`:**

| | Suites failed | Tests failed | Tests passed | Tests total |
|---|---|---|---|---|
| `red-jest.json` | 6 | 13 | 3 | 16 |
| `red-jest.txt` summary | 6 | 13 | 3 | 16 |

- `red-jest.json` has `success: false`.
- The per-test results in the JSON match the FAIL blocks in the text.
- The 3 passing tests are the intended guards:
  - the assistant loading state shows no sentence;
  - an insight that is not yet rendered shows no label;
  - the `AI_STEP_RESULT_NOTE` constant.

**Both files match the red commit bf3f5dbb8, not HEAD:**
- The stack frames cite the red commit's pre-Prettier test files. `AiStepConfigs.aiNotice.test.tsx:32:19` is the `getAllByText` expect at bf3f5dbb8. At HEAD, line 32 is `);`. `ActiveConversationPanel.aiNotice.test.tsx:21:27` is `getByText(AI_CONVERSATION_NOTICE)` at bf3f5dbb8.
- `AiNotice.test.tsx` fails 2 of its 3 tests. That only happens with the red-phase stub that renders `null`.

**Playwright red:** there is no runner-captured file. The owner accepted the jest red in its place (`accept-jest-red`). As instructed, this is not a failure. The PR body must say that the Playwright red exists only as the condensed record in bf3f5dbb8.

#### Cycle-1 change request 2: tasks 4.5/4.6 and D6 match the work

Resolved.
- The tasks and D6 now describe a separate 390 px size test. It asserts nothing about the notice, so it runs unchanged on main and on the branch.
- The numbers are recorded in `.concertino/runs/HEL-1875/evidence/measurements.md`. That is the durable evidence directory, so it survives worktree cleanup.

**I corroborated the numbers from content, not from file times.**
- `e2e-evidence/HEL-1875/size-main.json` and `size-branch.json` match the table in measurements.md.

| Measurement at 390 px | main | branch |
|---|---|---|
| Composer | 300 × 57.19 | 300 × 57.19 |
| Transcript (message area) | 300 × 2119 | 300 × 2119 |
| Refine field | 366 × 96.38 | 366 × 96.38 |
| Empty panel | 491 | 566 (+75) |
| Loaded panel | 2341 | 2412 (+71) |

- My own cycle-1 stand-in measurement agrees with the main numbers. I hid the notice by script and got an empty panel of 491 px.
- My cycle-2 run of the size test on the merged HEAD rewrote `size-branch.json` with byte-identical values. That is an independent reproduction.
- **Result:** the composer, the message area and the Refine field keep their size at 390 px. The only growth is the notice itself, in the scrolling panel.

#### Everything else from cycle 1 still holds

- AC1 and AC2 are met, as found in cycle 1.
- No scope creep. No backend, schema or migration change.
- The one workflow-state CONSTRAINT, C1, is honoured within the owner rulings above.

### Phase 2: Code Review — PASS

All gates were run fresh on the merged HEAD, after `npm ci`.

**Lint**
- `npm run lint` fails with 24 errors. All 24 are in the gitignored `scripts/concertino/*.cjs` files, as in cycle 1 and as on main. This is the CON-313 hook bypass.
- `npx eslint . --max-warnings=0 --ignore-pattern 'scripts/concertino/**'` reports 0 problems.

**The other pre-commit hook steps**
- I read the steps from the current `.husky/pre-commit` after the merge. All 34 non-lint steps exit 0.
- They include:
  - typecheck and e2e-types;
  - format:check;
  - openspec and spec-structure;
  - no-credential-leak, which also scans the new 1332-line `red-jest.txt`;
  - e2e-evidence-paths, e2e-user-cleanup and boot-wait;
  - tokens and api-url-guard.

**Tests and build**
- `npm test`, root suite: 134/134 suites, 1382 tests passed.
- `npm test`, frontend suite: 1325/1325 suites, 13349 tests passed.
- `npm --prefix frontend run build` passes.

**Code changes since cycle 1:** the only code change is the new size test in `e2e/hel1875-ai-disclosure.spec.ts`.
- It is typed and uses the existing helpers.
- It writes through `evidencePath`.
- The spec file is 161 lines, well under the ~400-line limit.

### Phase 3: UI Review — PASS

**How I ran it**
- Started the servers with `start-servers.sh`, with the lane `DATABASE_URL` for helio_hel1875 exported in the same command. `assert-phase servers` passed.
- Stopped them with `stop-servers.sh` afterwards.

**Result**
- `e2e/hel1875-ai-disclosure.spec.ts` on the merged HEAD: 5/5 passed.
  - 4 disclosure tests: light and dark, at 1280 and 390 px.
  - 1 size test at 390 px.
- The merge changed no AI-disclosure surface, so the cycle-1 running-app and keyless Ask/insight results (21/21 passed) still apply.

### Overall: PASS

### Non-blocking Suggestions

- **Merge origin/main again before the final gate.** origin/main is now 043f27138 (`.claude/settings.json` only).
- **Commit the evaluation reports.** `evaluation-1.md` is untracked in the change dir, and this report will be too. Commit them with the change if the run's convention keeps evaluation reports in the change dir.
- **The size test is a measuring tool that now runs in CI on every build.**
  - Its assertions are loose floors: composer height > 40, widths > 250, Refine field height > 60.
  - It adds a user, a seeded world and two page loads to the e2e shard.
  - Its real value is the main-vs-branch numbers, which are already recorded. Consider trimming it or tagging it once the PR merges. Not a blocker.
- **Carried from cycle 1:**
  - `AiNotice`'s `className` prop has no caller.
  - At 390 px, Refine wraps "AI-" / "generated" at the hyphen. This is a judgment call for the skeptic.
  - terms.html section 5 does not name "Refine with AI" or "Ask about this panel". This is a candidate MINOR follow-up.
