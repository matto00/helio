## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 3a2db43d132dbd5593a95ce5d3124287b18fdcb6 (branch bug/google-signin-verified-linking/HEL-1856; the
change dir is untracked planning output). Cold read of ticket.md, proposal.md, design.md, tasks.md and the four spec
deltas, checked against the live tree. No servers or DB were started.

### What I verified (with evidence)

- **The 500 path is real.** `AuthService.completeOAuth` (AuthService.scala:215-231) calls
  `UserRepository.upsertGoogleUser` (UserRepository.scala:75-117). That method matches on `google_id` only and
  otherwise runs `db.run(users += row)` with no recover. `V148__users_email_lower_unique.sql` enforces the
  `lower(email)` uniqueness. `OAuthRoutes.completeOAuthExchange` (OAuthRoutes.scala:151-167) sends every non-upstream
  `Failure` to `500 ErrorResponse("Internal server error")`. An existing test already pins this:
  `GoogleOAuthRoutesSpec.scala:308` ("renders a Google first sign-in colliding with an existing password account as
  the generic 500") asserts `InternalServerError`. `AuthServiceSpec.scala:293` asserts `outcome.isFailure`.
- **The 409 register path is real.** `register` (AuthService.scala:115-117) returns
  `Conflict("email already registered")` for any `findByEmail` hit, and also from its 23505 recover (line 147).
- **The unverified path is real.** `completeOAuth` uses `emailVerified` only for `ownerEligible` (line 219), and
  line 216 still builds the synthetic `google:<sub>@helio.invalid` email. `GoogleProfile.emailVerified` defaults to
  `false` (AuthProtocol.scala:47).
- **The error contract follows existing precedent.** `ServiceError` already has coded variants with their own body
  types: `PatchSetAlreadyApplied` maps to `PatchSetAlreadyAppliedResponse(message, code)` in
  `ServiceResponse.completeError` (ServiceResponse.scala:101-102), and `statusCodeFor` is exhaustive (lines
  124-138). D1/D2 (new `AuthErrorResponse`, a new coded `ServiceError` case, `ErrorResponse` unchanged) fit that
  pattern. `scripts/check-schema-drift.mjs` will pair the new case class with the new schema. The seam layout
  (`{status, body}` fixtures, a real-route backend spec, frontend tests reading the same files) matches
  `shared-test-fixtures/ask/` plus `ask.contract.test.ts`.
- **Frontend.** `handleOAuthCallback` (authSlice.ts:107-117) throws away the response. `OAuthCallbackPage.tsx`
  always goes to `oauth_failed`, and `LoginPage.tsx:39-42` recognises only `oauth_failed`. `httpClient.ts` intercepts
  only 401, so a 403 or 409 from the callback reaches the thunk. `authSlice.preferences.test.ts:54` pins the
  generic `"OAuth sign-in failed."` value, which D8 keeps.
- **Spec deltas.** The MODIFIED requirement headers match the live specs exactly
  (`openspec/specs/{google-oauth-login,email-password-auth,google-oauth-callback-page,oauth-error-display}/spec.md`).
  The "unexpected internal failure" requirement stays valid unchanged.
- **Owner rulings Q1-Q3** are carried into D3/D4/D6, the proposal and the ADDED requirement for the password-account
  case. Q2 covers new and returning users, and the synthetic path is deleted.
- **Race handling (D5).** `users_google_id_idx` (V8, unique WHERE NOT NULL) plus the lower(email) index mean a
  concurrent same-sub insert hits 23505. Re-resolving through `findByGoogleId` first is sound. `isUniqueViolation`
  already exists (AuthService.scala:279).
- **Audit (D7).** The shape matches `auditFailedLogin` plus `reason`, and `auth.login.failed` already has a UI label
  (`actionLabels.ts:43`). The doc comment at AuthService.scala:210-214 ("OAuth never fails with an
  `auth.login.failed`-shaped outcome") becomes false and must be updated (see the notes below).
- **File sizes.** AuthService.scala 314, GoogleOAuthRoutesSpec.scala 329, GoogleOAuthRoutesCallbackSpec.scala 333,
  AuthServiceSpec.scala 345, authSlice.ts 356, ServiceResponse.scala 140, AuthProtocol.scala 96. The design's figures
  are accurate. The plan to put new tests in new spec files is necessary, because the 4.1-4.6 cases would push
  GoogleOAuthRoutesSpec and AuthServiceSpec past 400.

### Verdict: REFUTE

### Change Requests

1. **The collision rule gives a false message for an email held by a different Google identity.** D4 and the ADDED
   requirement ("a verified email that already belongs to a user without this `google_id` (a password account)")
   send every `findByEmail` hit to `EMAIL_REGISTERED_WITH_PASSWORD` with "Sign in with your email and password."
   `findByEmail` also returns a Google-only account (`password_hash` null, `google_id` = another sub), for example a
   Google Workspace address re-created with a new `sub`. That user has no password, so the message is false and the
   code name is wrong. Ruling Q1 covers password accounts only. Revise D4, D5 (its "otherwise" branch) and the ADDED
   requirement to say explicitly what happens when the matched row has a different non-null `google_id`. "Never link,
   no row written" follows from Q1. The message must not tell a user with no password to use one. Options: branch on
   the found row's `googleId` (available on `User`, no new SQL) and use a distinct code and message, or a message that
   is true in both cases. Add a scenario and a test (task 4.x) for it. If you add a code, add it to the schema enum,
   the fixtures and the client mapping.

2. **The existing-test fallout is not enumerated, and D10's single rule would produce make-green edits.** D10 says
   tests that expect success get `emailVerified = true` and "the no-email test flips". Several existing tests build
   an unverified profile on purpose and pin behaviour that Q2 now removes. Adding `emailVerified = true` to those
   would gut them. List every affected test in D10 / task 4.7 with its disposition:
   - **Flip to the 403 refusal (or delete as superseded by 4.1-4.3, saying so):**
     - AuthServiceSpec.scala:250 "NOT grant owner to a new allowlisted user when email_verified is false"
     - :257 "...email_verified is missing"
     - :263 "...malformed email_verified" (number, null, "yes", "TRUE "). This is the only coverage that malformed
       values count as unverified, so keep it as a refusal case.
     - :272 "NOT promote a RETURNING free user when the email is unverified"
     - :280 "never demote an existing owner on an unverified sign-in"
     - :286 "never treat the synthetic google:<sub>@helio.invalid address as owner-eligible"
     - GoogleOAuthRoutesSpec.scala:284 "does not assign owner to an allowlisted email Google reports unverified or
       without email_verified"
     - GoogleOAuthRoutesCallbackSpec.scala:50 (no-email synthetic fallback)
   - **Flip to 409 `EMAIL_REGISTERED_WITH_PASSWORD`:** AuthServiceSpec.scala:293 (`isFailure`) and
     GoogleOAuthRoutesSpec.scala:308 (asserts 500).
   - **Add `emailVerified = true` (the behaviour under test is unrelated to verification):**
     - AuthServiceSpec.scala:111, :126, :333/:336
     - GoogleOAuthRoutesCallbackSpec.scala:78, :201 (MFA), :260, :288 (audit)
     - GoogleOAuthRoutesSpec.scala:182
     - `GoogleProfile("x", None, None, None)` at Callback:131 and GoogleOAuthRoutesSpec:153 is never reached (the
       state or token exchange fails first) and needs no change. Say so.

   The evaluator needs this list to tell a ruled spec flip from a fixture changed to make tests pass.

3. **The register-side frontend mapping has no task, and the current thunk loses the code.** `register`
   (authSlice.ts:91-104) passes only `response.data.message` to `rejectWithValue`, so `code` never reaches
   `RegisterPage`. D8 says RegisterPage keys on the body's `code`, but task 2.1 changes only
   `authService`/`handleOAuthCallback`. Extend task 2.1 (or 2.4) to name the `register` thunk change, for example a
   rejectValue that carries `{message, code?}`. Then confirm that `RegisterPage.formatAuthError` and the existing
   `"email already registered"` rewrite (RegisterPage.tsx:26-30) still handle the plain-conflict body. Or state that
   RegisterPage keys on the message, and pin that with the seam test.

### Non-blocking notes

- D2/task 1.3 hedges between "`LoginOutcome.Refused`" and "an equivalent ADT case". Choose one. Adding `Refused` to
  `LoginOutcome` adds an unreachable case to the password-login match (AuthRoutes.scala:57-63), to
  `auditLoginOutcome` (AuthService.scala:193) and to the `asInstanceOf[SessionEstablished]` test helpers. Scala
  2.13 would raise non-exhaustive-match warnings. A separate return type for `completeOAuth` (for example
  `Either[AuthRefusal, LoginOutcome]`) keeps the password path untouched.
- Update the doc comment at AuthService.scala:210-214, which says OAuth never produces `auth.login.failed`.
- The risk text and the PR wording need correcting. Because the lookup is `google_id` first, a returning account
  whose stored email is synthetic still signs in when Google now reports a verified email. The locked-out set is
  "accounts whose Google profile has no verified email at sign-in time", not every synthetic account. The proposed
  count query is an upper bound for the synthetic subset only. Phrase the PR body accordingly (ruling Q2 requires
  plain wording).
- D5: say what happens when the re-resolve after 23505 finds neither row (the conflicting row was removed
  meanwhile). "Otherwise 409" is acceptable if that is intended. Say it, and ensure it never surfaces as 500.
- D4 wording "keeping `upsertGoogleUser` a pure persistence helper (or splitting it into find/insert)": either is
  fine. Note that calling `upsertGoogleUser` after `findByGoogleId` repeats the lookup.
