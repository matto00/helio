## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed commit: `a99c9b29b6c58d3314477298adedc077504dc116`, base `b564d151748dfc544a2d449204c9c8ce9a9fe021` (resolved live).
Scope: `git diff db4f57969..HEAD`, on top of the cycle 1 review.

### Phase 1: Spec Review — PASS

**Cycle 1 change request 1 (C3): resolved.**
- A late-`200` test was added. I repeated both mutations in a detached worktree. Removing the success-path check fails exactly
  that test (`user-b` expected, `user-a` received; 1 failed, 14 passed). Replacing the epoch rule with `false` fails 7 of 15.
  Both match `mutations-cycle2.txt`.
- The two deleted supersede conditions are unreachable. I traced this in the code:
  - `rehydrateAuth` has two callers. `App.tsx` dispatches only on `idle`; nothing returns the status to `idle`, and every
    `clearAuth` sets `unauthenticated`, so the epoch is still 0.
  - Retry needs `unavailable`, which `setUnavailable` writes only from `loading` after a check that was not superseded. That
    is again epoch 0.
  - `login`, `register` and `handleOAuthCallback` all call `discardEarlierSession`, which bumps the epoch at 0, the
    MFA-challenge answer included. `verifyMfa` needs a challenge, so the epoch has already moved.
  - The only other `setAuth` dispatch (beta-code redeem, `settingsThunks.ts`) belongs to a signed-in user and is
    epoch-gated itself.
  - Login, MFA and sign-out during a check therefore all change the epoch. design.md D5 now says this.

**Cycle 1 change request 2 (C4): satisfied.** The constraint asks for raw runner output, not summaries.
- `red-unit.txt` now carries every failing case separately, with its assertion, values, code frame and the runner's totals. The
  only omissions are two trailing stack lines, which the file discloses.
- `red-browser.txt` carries each failure in full with its call log.
- `red-unit-protectedroute.txt` replaces the DOM dump and stack lines of its last two cases with "same body as above", and says
  so. No assertion, value or count is lost.
- The files are hand-saved, so I checked them against a run of my own: the two specs on the base commit, with type
  diagnostics off, gave 27 failed and 3 passed of 30. The committed files add up to the same (21 + 6 failed).

### Phase 2: Code Review — PASS

| Gate | Result |
| --- | --- |
| lint, format check, frontend typecheck, frontend build | exit 0 |
| `npm test` | root 134 suites / 1377 tests; frontend 1243 suites / 12719 tests; all pass |
| `sbt testFull` | not repeated: no backend file changed since the cycle 1 run |

- The epoch-only rule is simpler, and the thunk no longer needs a state type. `authSlice.ts` is 384 lines.
- The cycle 1 suggestions on comments and spacing were applied.

### Phase 3: UI Review — PASS

- `e2e/hel1577-session-check-failure.spec.ts`: 5 of 5 pass.
- I repeated the cycle 1 browser probe (isolated Chromium, port 7009; 390, 768, 1100, 1280 and 1440 px, light and dark): no
  overflow, no movement between the error and retrying states, no page errors, no unexpected console errors.
- Per-frame recording of failing, `200` and `401` retries again shows no wrong frame. One tab sends exactly 5 requests.

### Overall: PASS

### Non-blocking Suggestions

- `ProtectedRoute.tsx`: changing the new `(retrying && checking)` back to `retrying` leaves all 278 auth and App tests green. It
  affects at most a frame of display, not sign-out, so I do not treat it as a C3 guard. Add an assertion, or soften "must not
  show for even a frame".
- `mutations-cycle2.txt`: the header says "verbatim stdout", but the closing note admits shortened frames and a wrong line
  number (149 for 148). Correct the number and drop "verbatim".
- `red-unit.txt` says the three passing tests are "the three 401 cases". They are two `401` cases and the `200` case.
- After a failed Retry, keyboard focus is on `<body>`. This comes from the shared `PageStatus` pattern and is not new here.
