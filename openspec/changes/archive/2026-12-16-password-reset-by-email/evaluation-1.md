## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed `320cc8633ce80d4c57fed99c5f4c76a3d9adbe45` against base `a0e7e124d` (origin/main, no drift; V161 still free there).

The reset itself is sound: I found no security or behaviour defect in the backend. The FAIL rests on small, named items:
two page states that mislead the user, one silent form action, one dead method, and documentation or evidence gaps.

### Gates (all run by me in the worktree)

| Gate | Result |
| --- | --- |
| Backend, 8 shards, each under 600 s | 1173 suites (= the 1173 `*Spec.scala` files), 13374 passed, 0 failed, 16 canceled |
| jest, root + frontend | 1377 + 12861 passed |
| lint, typecheck, format:check, frontend build | clean |
| schemas, openspec, spec-structure, scala-quality, e2e-types, e2e-user-cleanup, e2e-evidence-paths, tokens, no-credential-leak, test-temp-dir-hygiene, e2e-guard-boot-wait, api-url-guard, repo-integrity | exit 0 |
| e2e `hel1716` + `hel1715` (3 files) | 38 passed |
| e2e `auth-cookie`, `hel1577`, `hel2161` | 30 passed |

- Shards used `testOnly` with package globs, since `testFull` does not accept them; the suite count proves full coverage.
- The 16 canceled tests are opt-in measurements. The auth one is `LoginTimingMeasurementSpec`. I ran it with
  `HELIO_LOGIN_TIMING=1`: unknown 177.9 ms, wrong password 181.7 ms, Google-only 181.4 ms (medians); it passes.
- The backend reported `{"available":false}` before any e2e ran, so no mail could be sent.

### Phase 1: Spec Review — FAIL

AC1 to AC6 are implemented and tested. Read in code and confirmed: one reset transaction under the `users` lock; the
guarded session, challenge and `mfa/verify` writes; lockout kept for MFA accounts; purposes kept apart; nothing about the
account awaited by the answer.

Issues:
- Constraint C2 ("every guard has a named mutation that turns it red") is not met for `PasswordResetLogSpec` and
  `PasswordResetCsrfRoutesSpec`. The executor says so too. (CR 5)
- Design D1/D10 say a failed send logs "A password reset email could not be sent" plus the failure class. No such line
  exists, and adding it would break `PasswordResetLogSpec`. (CR 6)
- Design D3/D9 require the page to state the request limit; it states only half of it. (CR 2)
- The frontend red evidence is condensed, against the owner's raw-output rule. (CR 7)

### Phase 2: Code Review — FAIL

Issues:
- Dead code: `MfaRepository.deleteChallenge` lost its last caller in this change. (CR 4)
- A contract comment names a schema file that does not exist. (CR 8)

No `CONTRIBUTING.md` or `DESIGN.md` [mechanical] violation found. Every touched code file is at or under 400 lines (largest 389).

### Phase 3: UI Review — FAIL

Checked with a separate Playwright script and the e2e screenshots (a sample viewed, not all 41):
- Retry after a network failure keeps token and password.
- A reset in the account's own browser leads to `/login`, and `/home` then redirects there.
- A failed availability check still shows the link and the form.
- No horizontal overflow on `/forgot-password` at 1440, 1100, 768 and 320 px.
- Console errors were only the expected network ones (my aborted request, the 401 re-check).

Issues:
- The success page says "You were signed out everywhere" above a "Continue to Helio" button. (CR 1)
- An empty "Send reset link" submit does nothing visible. (CR 3)

### Overall: FAIL

### Change Requests

1. `frontend/src/features/auth/passwordReset/ResetPasswordPage.tsx`, done state: when `stillSignedIn` is true the text is
   false for this browser. Word that case separately, for example "Every browser signed in to that account was signed out.
   You are still signed in here with a different account." Assert both texts in `ResetPasswordPage.test.tsx`.
2. `ForgotPasswordPage.tsx`, sent state: "You can ask for a new one a minute later" is untrue after three links in an hour,
   when a request sends nothing but still shows "a message is on its way". State both limits in general terms, for example
   "You can ask again after a minute, up to three times an hour; the newest link keeps working." Assert it.
3. `ForgotPasswordPage.tsx` `handleSubmit`: `if (email.trim() === "") return;` with `noValidate` gives no feedback (probe: no
   request, card unchanged). Show an error such as "Enter your email address." and test it.
4. `MfaRepository.scala:171`: remove `deleteChallenge`. No caller remains in main or test code since
   `exchangeChallengeForSession` replaced it.
5. Record named mutations, with raw red output in `evidence/`, for:
   - `PasswordResetLogSpec`, secrets test: for example, log the address in the job's WARN.
   - `PasswordResetLogSpec`, "same log" test: it keeps only lines containing "reset", and with the recording sender I
     expect both sides to be empty (by reading, not run), so it can pass on nothing. It also compares only a verified
     account with an unknown one. Compare all lines from the reset and email classes, add the unverified and Google-only
     accounts, then mutate by logging the branch.
   - `PasswordResetCsrfRoutesSpec`: for example, mount the routes outside the CSRF directive.
6. `design.md` D1 and D10: make them match the code. The sender itself already logs a refused or failed send without naming
   the feature or the address (`HttpResendEmailSender`), which fits the spec's "which case applied" rule better than D1's
   line. I recommend correcting the design text, not adding the log line.
7. `evidence/red-frontend-specs.txt`: replace the summary with verbatim runner output. It calls itself the first 150 lines
   but holds about 35 rewritten ones. It can be regenerated in a detached worktree at `5ad725d2e` with the new test files.
8. `AuthProtocol.scala`, doc of `PasswordResetStatusResponse`: it cites `schemas/auth/password-reset-response.schema.json`;
   the file is `password-reset-status-response.schema.json`.

### Non-blocking Suggestions

- The sent page says the link works "for one hour", but an unverified account receives a 24-hour verification link. The page
  cannot say which without revealing the account; "The link works once and expires" would be true for all.
- Local password errors on `/reset-password` are not announced or tied to the field (`role`, `aria-describedby` absent).
  `/register` has the same pattern.
- `PasswordResetService.sendNotice`: the `case Failure(e) => throw e` branch is unreachable, as `Try` does not catch fatal errors.
- `evidence/red-backend-specs.txt` also omits log noise and says so; its result lines are complete.

### For the owner (not a defect)

Personal Access Tokens and MCP connections survive a reset (design D6). The notice mail and the success page say so.
