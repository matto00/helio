## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed `d6cc0fa525264c1be5b3f19c41e443235a0127d4` against base `a0e7e124d` (origin/main, resolved live).

The security design holds: I could not break enumeration, token purpose, races, MFA, lockout or session ending.
Two defects stop it shipping. A reset accepts a password that can never sign in, and a new backend spec fails about half the time.

### What I verified (with evidence)

**Defect 1: an all-spaces password (running app and API).** Ten spaces as the password:

| Call | Answer |
| --- | --- |
| `POST /api/auth/register` | `400 email and password are required` |
| `POST /api/auth/password-reset/confirm` | `200 {"status":"reset"}` |
| `POST /api/auth/login` with that password | `400 email and password are required` |

- The link is spent, every session is ended, and the new password can never be used. The page says "Your password has been changed."
- Cause: the blank check is in `validateRegisterRequest`, not in the shared `RequestValidation.passwordProblem`. `ResetPasswordPage.tsx` `passwordProblem` lacks it too.
- This breaks ticket item 3 ("same rules as sign-up") and the spec line "A password that breaks the sign-up rules SHALL get `400` and leave the link usable".

**Defect 2: flaky spec.** `PasswordResetRequestRoutesSpec`, "answer 400 for a malformed address and send nothing", fails with `deadlock detected`.
- It failed in 2 of 5 runs alone, and in the logged 12-suite run. An earlier run of the same 12 suites also exited 1; I did not capture its failing test.
- Cause: the previous test ends with five requests and no `settle()`, so their background jobs are still writing when the next test's `cleanDb()` truncates `users`.
- It is a test race, not a product fault, but it would fail CI.
- Logs: `/home/matt/Development/helio/.concertino/runs/HEL-1716/evidence/.concertino/scratch/HEL-1716/skeptic1/` (`base.log`, `req3.log`, `req5.log`).

**Acceptance criteria**

| AC | Result | Evidence |
| --- | --- | --- |
| AC1 | met, except for defect 1 | `PasswordResetConfirmRoutesSpec` passes |
| AC2 | met | `request` reads only the address shape and configuration before answering. The timing spec passes with `users` locked and with a sender that never answers; the three recorded mutations are red. Live: known and unknown addresses get the same `503` body |
| AC3 | met | used, expired, replaced and tampered codes tested; the refused page with "Request a new link" seen in both themes |
| AC4 | met | two-session spec; removing the session delete turns it red |
| AC5 | met | the MFA challenge is still required; secret, step and backup codes unchanged |
| AC6 | met | log spec read and passing; only the sha256 is stored; request `toString` is redacted |

**Races, live over HTTP.** Eight rounds, each with three old-password sign-ins against one reset: all 8 resets `200`, all 24 sign-ins `401`, 0 sessions left.

**My own mutations (reverted).** Four guards removed together gave 7 failures in the expected tests: the MFA clause of the lockout, the session delete, the purpose filter, and V161's `UPDATE` grant on `users` (run as `helio_privileged`). Log: `mut.log` in the same directory.

**By reading**
- Lock order is `users` first everywhere; the sign-in guards use `FOR SHARE` against the reset's `FOR UPDATE`.
- There is no session cache in the backend.
- An account at its link limit always holds a live link.
- V161 is still free on origin/main.

**Pages.** Eight states in light and dark at 375 and 1280 px, viewed on contact sheets (`sheet-{phone,desk}-{light,dark}.png` in the same directory). They match the existing auth card, with no visual defect. `/reset-password` is served with `no-referrer` and the token leaves the address bar.

**Gates I ran.** The 12 related backend suites: 66 passed, 1 failed (defect 2). 82 related jest tests passed; lint and typecheck clean. I did not repeat the full backend suite or the repo e2e specs.

### Verdict: REFUTE

### Change Requests

1. **Refuse a blank new password at reset, as sign-up does.**
   - Put the `isBlank` rule in `RequestValidation.passwordProblem` (`backend/src/main/scala/com/helio/api/http/RequestValidation.scala`), so sign-up and reset share it. Keep sign-up's current message.
   - Add the same check to `passwordProblem` in `frontend/src/features/auth/passwordReset/ResetPasswordPage.tsx`.
   - Tests, red first: an all-spaces password on `confirm` answers `400`, the link stays unspent and still works, and the sessions survive; a jest test that the page shows the error and sends nothing.
2. **Remove the race in `PasswordResetRequestRoutesSpec`.**
   - Let the first test's background jobs finish before it ends. A bounded wait on their outcome is better than the fixed 400 ms `settle()`.
   - Check the other new specs for a test that ends with an unsettled request or notice before the next `cleanDb()`.
   - Show at least 10 consecutive green runs of that spec.

### Non-blocking notes
- On `/forgot-password`, "The newest link keeps working" can read as "forever"; the sentence before it does say the link expires.
- For the owner, unchanged from the design: access tokens and MCP connections survive a reset.
- Re-check V161 and run the full backend suite again after the last merge from main.
