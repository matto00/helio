## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: `db4f579697e2114723546bfa696d824222760e55`, base `b564d151748dfc544a2d449204c9c8ce9a9fe021` (resolved live; the
branch is level with origin/main).

The product behaviour is correct in every flow I ran. The FAIL rests on two binding standing constraints that are not met:
C3 (a guard with no test that can fail) and C4 (evidence that is not raw runner output).

### Phase 1: Spec Review — FAIL

- All four ticket acceptance criteria and the driver additions are implemented. No scope creep: D7 (backend `503`) and D5a/D5b
  are justified in design.md and covered by spec deltas.
- **C3 not honoured** ("every guard is shown red by a mutation"). See change request 1.
- **C4 not honoured** ("Raw runner output (not summaries)"). `evidence/red-unit.txt` has a "2196 characters truncated by the
  tool" gap. It is also hand-condensed outside that gap: merged cases ("also for "-3", "1.5", "soon", """), dropped stack
  frames and code frames, and three failures merged under one expectation. `evidence/red-browser.txt` is trimmed too (one
  code frame for four failures, no call logs). Both files say they are trimmed, which is honest, but tasks 1.1 and 1.2 are
  ticked as "raw". `evidence/red-backend.txt` reads as complete sbt output and is acceptable. See change request 2.

### Phase 2: Code Review — FAIL

Gates, run by me in the worktree:

| Gate | Result |
| --- | --- |
| `npm run lint`, `npm run format:check`, frontend typecheck | pass |
| frontend build | pass |
| `npm test` | root 134 suites / 1377 tests; frontend 1243 suites / 12718 tests; all pass |
| `sbt testFull`, 10 shards | all 10 pass, 0 failed. Shard 6 exited 1 with no test summary on its first run (cause not captured); its rerun passed, 1245 tests |
| `e2e/hel1577-session-check-failure.spec.ts` | 5 of 5 pass |

Issues:

- **Untested guard on the success path** (change request 1). In a detached worktree I changed
  `sessionCheck.ts` `return deps.isSuperseded() ? { kind: "superseded" } : { kind: "user", user };` to
  `return { kind: "user", user };`. All 287 tests under `features/auth`, `httpClient` and `App.*` still passed. The guard
  stops user A's late `200` from replacing user B, who signed in while A's request was in flight. M3 and M4 cover only the
  other two `isSuperseded()` calls.
- Removing the `mfaChallenge !== null` condition, or the `status === "authenticated"` condition, from `isSuperseded` in
  `authSlice.ts` also leaves all 287 green. Removing the epoch condition turns one test red.

Points I was asked to judge:

- **Existing tests weakened? No.** The fixtures that meant "signed out" now reject with a real `401`, which is stricter. The two
  changed status assertions (`unauthenticated` to `idle`) follow D5b, and the login one gained two assertions.
- **Window between the thunk settling and `retrying` clearing: harmless.** I recorded every animation frame. A failing Retry
  went `err+Retrying` to `err+Retry`; a `200` went from the error state straight to the shell; a `401` went to the login form.
  No spinner, blank or wrong frame appeared.
- **Request volume: fine.** One tab under StrictMode on a fast-failing backend sent exactly 5 requests in 10.6 s. The
  five-tab exhausted-bucket figures in measurements.md are the executor's; I did not repeat that run.
- **Comments:** accurate and useful. One overlong line, below.
- File sizes: every touched source file is under 400 lines (`authSlice.ts` is 385).

### Phase 3: UI Review — PASS

Isolated Chromium on port 7009 (not the shared MCP browser), `/api/auth/me` stubbed.

- Delayed text, error and retrying states rendered at 390, 768, 1100, 1280 and 1440 px in light and dark: no horizontal
  overflow, and the title does not move between error and retrying. I viewed three of the 30 screenshots.
- Retry works from the keyboard. The URL, query string included, survives a successful Retry.
- A wrong password against the real backend shows "Invalid email or password" inline, the email is kept, and there is no
  navigation, both with the session check unresolved and after a `401`.
- No page errors and no console errors, apart from the browser's own "Failed to load resource" lines for the stubbed failures.

### Overall: FAIL

### Change Requests

1. **Make the supersede guards failable (C3).**
   a. In `frontend/src/features/auth/state/sessionCheck.supersede.test.ts`, add a test beside "a sign-in that lands while the
      FIRST request is in flight is not undone by that request's 401": hold `getMeRequest` pending, sign B in, then resolve
      the pending request with `userA`. Expect `currentUser.id` to be `user-b` and status `authenticated`. Show it red with
      the success-path mutation quoted above and add that run to `evidence/mutations.txt`.
   b. For `status === "authenticated"` and `mfaChallenge !== null` in `rehydrateAuth`'s `isSuperseded`
      (`authSlice.ts`), either add a test that fails when each is removed, or delete the condition if the epoch makes it
      redundant and correct D5 to match. `makeStore()` from `authSliceFixtures` has no epoch middleware, so a login or an MFA
      challenge during a waiting check should exercise each condition alone.
2. **Commit raw red output (C4, tasks 1.1 and 1.2).** Regenerate `evidence/red-unit.txt` and `evidence/red-browser.txt` from
   the unfixed code (a `git worktree add --detach` at the base with the new specs checked out into it) and save the runner's
   stdout verbatim. If one run is too long for the tool result, split it with `--testNamePattern` and commit every part; do
   not shorten it. Put reading notes in measurements.md or clearly after the raw block. The new mutation runs from request 1
   must be raw too.

### Non-blocking Suggestions

- After a failed Retry, keyboard focus is on `<body>`, because the button was disabled while it had focus. This comes from the
  shared `PageStatus`/`EmptyState` pattern and is not new here.
- `keptDraft.ts` line 158: the updated comment is about 165 characters on one line; wrap it.
- `sessionCheck.ts`: add a blank line between `MAX_TOTAL_WAIT_MS` and `SessionCheckResult`.
- `discardEarlierSession.ts`: "Until now every sign-in was preceded by one" will date; describe the rule, not the history.
