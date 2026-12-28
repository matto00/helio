## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 6c2a8d73f (plan files staged, not committed). Branch `task/faster-self-tests/HEL-2298` was read through git objects.

### What I verified (with evidence)

- **Prior reports:** `prior-reports.sh` printed `READY count=0`.
- **AC coverage:** all four "Done when" points have a task and an acceptance signal. No task adds scope. The strict reading of removals follows the driver note, so I did not judge it.
- **Gate-Chain Implications Checklist:** all five questions are present, in the wording `concertino-orchestrator.md` lines 798-804 uses. The environment answer is incomplete (request 4).
- **CI base:** `frontend` checks out at depth 1 and runs root `npm ci`, so `typescript` is available. `HEAD^1` at `fetch-depth: 2` is right for a PR merge commit and for a squash commit on main. HEL-2298 uses the same method in `backend-compile`.
- **Labels:** Playwright filters only on `/@prod-build/` (`playwright.config.ts` 175, 183), so the new tags change no project.
- **HEL-2298:** I read its `.husky/pre-commit`, `precommit-scope.mjs`, `check-precommit-ci-parity.mjs` and CONTRIBUTING text. Result: request 1.
- **Test readers against the tree:** I compared D4's patterns with `jest.config.cjs`, `frontend/jest.config` and the ScalaTest styles in use. Result: requests 2 and 3.
- **`removed-tests.json` location:** I ran `check-openspec-hygiene.mjs` on a throwaway repository. Result: request 5.
- **Texts:** a search of DESIGN.md, MISTAKES.md, CONTRIBUTING.md and e2e/README.md for themes, sizes and file naming found the contradictions the design names, and one more (see the notes).

### Stated selection criterion

"A check of the whole tree would be red on day one, so the check must judge the change, not the tree."
Goals line: "four checks that judge only what a change adds or removes; under 10 s in total with the self-test; every false alarm answerable in one line; no silent pass."

### Verdict: REFUTE

The approach is sound. The requests below are gaps against the design's own "no silent pass" goal and against the branch it lands on. Each is a small edit to the artifacts.

### Change Requests

1. **D10 and task 1.6: say where the hook lines go, and add the check to `ALWAYS_RUN`.**
   - HEL-2298's CONTRIBUTING text is binding once it lands: "A new hook check that reads `openspec/changes/` goes above the exit and into `ALWAYS_RUN` in `scripts/check-precommit-ci-parity.mjs`."
   - This check reads `openspec/changes/**/removed-tests.json`, and `.json` counts as a report file in `precommit-scope.mjs`. Placed below the exit, a commit that adds or edits only that file skips the check that reads it.
   - The parity check does not catch the misplacement. D10's "covers them, before and after HEL-2298's allow-list" hides the problem.
   - Required: `check:test-rules` above the exit and in `ALWAYS_RUN`; the self-test line below the exit; and a task to do this on top of HEL-2298, with the parity self-test re-run.

2. **D4: the jest pattern misses `.spec` files.**
   - The root `jest.config.cjs` matches `**/?(*.)+(spec|test).[tj]s?(x)`. D4 collects only `*.test.*`.
   - `scripts/lib/rateWindowReset.spec.ts` is a live jest file with tests. Deleting it would pass with nothing reported.
   - Required: cover both suffixes outside `e2e/`, with a self-test case for a removed `.spec.ts` jest test.

3. **D4: the Scala reader misses two forms that exist today, so their removal passes silently (against C2).**
   - `test("title") { ... }` in the two `AnyFunSuite` files, `backend/src/test/scala/DevEnvSpec.scala` and `ScalaTestSummaryGuardSpec.scala`. `DevEnvSpec` guards that secrets don't reach the test environment, which is a protected subject.
   - `name in { ... }` with a variable title, in `PipelineSchedulerServiceDetachedRetentionSpec.scala:48` and `PipelineSchedulerServiceMaintenanceHooksSpec.scala:41`.
   - Required: read `test("...")`. For titles that are not literals, either read them by source text (as D4 already does for TypeScript) or list them in D8 as something the check can't see.
   - Also required: a fail-closed rule for a changed or deleted `*Spec.scala` or jest file in which the reader finds no test, or a D8 line saying why not.

4. **D3, D9 and the checklist: name the variables that choose the mode, and isolate the self-test from them.**
   - D3 selects CI mode with `GITHUB_ACTIONS`. The checklist's environment answer mentions only `GIT_*`.
   - `nonGitChildEnv` strips only `GIT_*`, so in CI the self-test's local-mode cases would inherit `GITHUB_ACTIONS=true` and run in CI mode. They would pass on the desktop and break in CI.
   - D3 also requires two parents "on a pull request" but does not say how the script knows it is on one.
   - Required: name the variable (for example `GITHUB_EVENT_NAME`), list both in the checklist, and state that every self-test child sets or clears them itself.

5. **D8: "in its own folder under `openspec/changes/`" does not work for a PR without an OpenSpec change.**
   - Probe: a folder holding only `removed-tests.json` makes `check:openspec` fail with `change "just-json" has no tasks — finish the proposal or remove the directory`. The same folder under `openspec/changes/archive/2026-12-27-just-json/` passes.
   - Rule 6 says "any ticket may remove a test", so the author would answer one failing check and hit another.
   - Required: state the path for a PR with no change folder, and have the failure message and the CONTRIBUTING text print it.

6. **D1 rule 2: keep the reviewer sentence out of the owner's rule.**
   - "Reviewers still look at the running app in both themes, at 1280 and 390 px" is not in the ticket's six rules. D1 says the section holds "exactly these six rules" and C1 says "no rule added".
   - It also puts back, inside the rule that ends it, the grid wording that plan.md names as the source of the growth.
   - Required: move it to the text below the rules, worded as a note that a visual review is not a test, or drop it. The same goes for "until that run exists (HEL-2306), leave them out", which is a status note and not the owner's rule.

### Non-blocking notes

- **Entry that matches no removed test:** D8 does not say what happens when an entry names a test the change did not remove, for example a stale entry re-read when its folder moves. Say whether it fails or is ignored.
- **Cross-file title matches:** 255 literal backend titles occur more than once in the tree (604 of 12,325). A removed test can therefore pair with an unrelated new one of the same title. D8 admits this. Matching title plus body before title alone, and printing pairs whose bodies differ, would let a reviewer see it cheaply.
- **Size loops:** "two or more numbers from 320 to 2560" also matches HTTP status lists such as `[400, 404, 500]`, and heights or waits. I found no status list in an e2e loop today. The D9 replay should watch for it.
- **Replay set:** add HEL-2298 to D9. It deletes 17 test files, which makes it the best real sample for the removal check. HEL-2299's branch has no diff against main yet, so replay it once it has commits.
- **Stacked branch:** HEL-542 holds HEL-2288's files, so its replay against main will report both.
- **Another copy of the old wording:** the comment at `playwright.config.ts:34` also says "tags itself `@prod-build` (and nothing else)". Correct it with the other two.
- **Self-tests:** `*.selftest.mjs` cases are not one of the three kinds. Add that to the "can't see" list.
