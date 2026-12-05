## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `3a496ac66d47be4cd29c9b705b0a08034f891718` (commits 2a3f8bbef red, 3a496ac66 implementation) against
the review base `3a2db43d132dbd5593a95ce5d3124287b18fdcb6`, which was resolved live.

### Evidence I produced myself (fresh runs, not the executor's report)

- Backend shard A, auth surface: `testOnly com.helio.api.routes.auth.* com.helio.services.auth.*` plus
  ApiRoutesProtectedAndRegisterSpec, ApiRoutesLoginOwnershipSpec, AuditMutationInstrumentation{,BatchAndActor}Spec,
  MfaApiRoutesSpec, MfaServiceSpec, OAuthStateRepositorySpec, UserTierConfigSpec, MalformedBodyNoEchoSpec,
  ApiRoutesCorsErrorHandlingSpec and ExistenceNotLeakedRoutesSpec. Result: 25 suites, 407 tests, 0 failed.
- Backend shard B, the other 21 suites that register users through the auth helpers (AdminUsage, AclAndMe, FirstRun,
  Hook, ProductEvent, Refinement, SourceConfigEdit, Upload, and others). Result: 158 tests, 0 failed.
- Red reproduction: in a throwaway detached worktree at 2a3f8bbef (production code identical to the base, with
  GoogleSignInRaceSpec removed so the test tree compiles), the three route specs gave 1 passed and 12 failed. This
  matches `evidence/red-1-route-specs.txt` exactly; the one pass is the plain-duplicate guard.
- Mutations re-run at HEAD in the same throwaway worktree, which was removed afterwards:
  - M3, other-Google branch disabled: 3 red (route, race, seam).
  - M5, refusal audit disabled: 1 red (the audit test).
  - M4, insert race recover disabled: 3 of 3 race tests red.
  - Unlisted mutation (finding CR1): the register 23505 recover always returns the plain conflict. Result: **192 of
    192 auth tests still green**.
  - I did not re-run M7 and M8. I verified them by reading the code. The callback seam test asserts the per-code
    message and the absence of the generic one. The second register test sends code plus the plain message, so dropping
    the code would render "This email is already registered.".
- Frontend: `npm run lint`, `npm run format:check`, `tsc --noEmit` and `npm --prefix frontend run build` are clean.
  `npm test` (3 workers): root 1288/1288 and frontend 11367/11367 passed.
- Repo checks: check:schemas, check:scala-quality, check:openspec, check:spec-structure, check:tokens,
  check:no-credential-leak and check:repo-integrity are all clean. Every touched file is under 400 lines; the largest is
  authSlice.ts at 367.
- Live server on the lane DB `helio_hel1856`, ports 7288 and 10195, started with start-servers.sh:
  - I seeded a Google-only row. A register with a case-variant email answered `409
    {"code":"EMAIL_REGISTERED_WITH_GOOGLE",...}`. The DB row afterwards: google_id kept, password_hash still NULL, 0
    sessions.
  - A password-vs-password duplicate answered `409 {"message":"email already registered"}` with no code.
  - Residue was deleted by exact id with buildUserDeleteSql; 0 rows remain. The servers were stopped with
    stop-servers.sh.

### Phase 1: Spec Review — FAIL

- AC1 (unverified, absent, malformed or email-less, new or returning, refused with no write and no session): PASS.
  `GoogleSignInResolver.verifiedEmail` runs before any repository call. The route spec checks live users and sessions
  rows, and that a returning user's avatar_url and tier are unchanged. The synthetic `google:<sub>@helio.invalid` path
  is gone.
- AC2 (409 EMAIL_REGISTERED_WITH_PASSWORD with no link and no 500; register gets 409 EMAIL_REGISTERED_WITH_GOOGLE):
  PASS on the main paths. The D5 insert race is covered by GoogleSignInRaceSpec.
- AC3 (red-first, failable by mutation, live DB row checks, distinct client messages pinned by seam tests): partly met.
  The seam works in both directions:
  - AuthErrorSeamSpec drives the real routes, compares them with the committed fixtures and validates against the
    schema.
  - authErrors.seam.test.tsx reads the same four files.
  - LoginPage's client copies are pinned equal to the fixture messages.

  The gap: one new guard in the design has no test (CR1).
- D10 audit of existing-test edits: every changed existing assertion is in D10's list. That covers the AuthServiceSpec
  flips at :250, :257, :263, :272, :280, :286 and :293, the `emailVerified = true` additions at :111, :126 and
  :333/:336, and the Either unwraps at :334/:337 and in AuthServiceSupport.oauthUser. It also covers
  GoogleOAuthRoutesSpec :182, :284 and :308, and GoogleOAuthRoutesCallbackSpec :50, :78, :201, :260 and :288. The
  flips drop assertions that can no longer hold (for example `storedTier` on a row that is never created). They add no
  weakening outside a listed flip. Removing `import scala.util.Success` follows from the :293 flip. No existing
  frontend test was edited. GoogleOAuthRoutesSupport only gains helpers.
- Spec deltas: they match the implementation, except the D8 RegisterPage detail (CR2).
- Scope: no unrelated changes. CLAUDE.md gains one clause in the HELIO_OWNER_EMAILS row (task 3.1).
- Task 5.1 (PR body lock-out statement) is still open. That is correct, because it belongs to the delivery phase.
- CONSTRAINTS: the list is empty, so there is nothing to check.

### Phase 2: Code Review — FAIL

- Gates: all green; see the evidence above.
- Error handling and "no 500": every resolvable refusal returns `Left` and gets a coded 403 or 409 with no cookie.
  `Failure` keeps the generic 500 only for a second unique violation and for unrelated exceptions, as D5 specifies.
- Security: refusal bodies carry no token, no `sub` and no exception text. The audit metadata is exactly
  `{identifier, reason}`, which the test asserts.
- Modularity: GoogleSignInResolver (67 lines) and AuthRefusal (41 lines) are small. Status mapping happens only in
  `ServiceResponse.authRefusalStatus`, so services stay HTTP-agnostic. The upsert split removes the repeated google_id
  lookup.
- Tests: one new code path is not exercised (CR1).

### Phase 3: UI Review — PASS

Checked in the shared Playwright browser. The page was on port 7288 and no dialog was open.
- `/login?error=` with google_email_unverified, email_registered_with_password and email_registered_with_other_google
  each shows its own distinct sentence, identical to the fixture message. `oauth_failed` shows the generic message, an
  unknown value (`bogus_value`) shows nothing, and the form stays usable.
- `/register` with a case-variant email of a Google-only account shows "This email is registered with Google
  sign-in. Continue with Google to sign in.". A password duplicate still shows "This email is already registered.".
- `/auth/callback?code=fake&state=fake` against the real backend redirects to `/login?error=oauth_failed` and shows
  the generic message.
- Console: the only entries are browser network logs for the expected 401 on `/api/auth/me` and the 409 on
  `/api/auth/register`. There were no JS exceptions.
- At 375 px the longest message (other-Google) wraps inside the card with no document overflow. The view was reset to
  1440 px.
- I could not exercise a real Google refusal end to end in the browser, because that would need a real Google call.
  The seam tests cover that path in both directions.

### Overall: FAIL

### Change Requests

1. **Add a test for the register race recover's Google hint (design D6).**
   - The behaviour is in `backend/src/main/scala/com/helio/services/auth/AuthService.scala:148-151`. On a 23505 the
     recover calls `findByEmail` again and applies `registerConflict`, so a register that loses a race to a Google
     insert gets `EMAIL_REGISTERED_WITH_GOOGLE`.
   - No test covers this. I replaced `(registerConflict)` at :150 with `(_ => ServiceError.Conflict(PlainConflictMessage))`
     and all 192 tests in `com.helio.api.routes.auth.*` and `com.helio.services.auth.*` stayed green.
   - The fix: add a test in GoogleSignInRaceSpec, or a new small spec, using the same subclass pattern. Use a
     `UserRepository` whose `insert` (the register insert) first writes a row with a `google_id` for the same email
     through the real DB, then calls `super`. Assert that `register` returns
     `Left(ServiceError.AuthRefused(AuthRefusal.EmailRegisteredWithGoogle))` and that `userCount() == 1`.
   - Add a second case where the competing row is a password row, and assert it returns the plain
     `Conflict("email already registered")`.
   - Record the mutation above as red in `evidence/mutations.txt`.
2. **Make RegisterPage match D8, or record the deviation.** D8 says the RegisterPage "renders the server's `message`"
   for `EMAIL_REGISTERED_WITH_GOOGLE`. The implementation renders a client constant instead
   (`frontend/src/features/auth/ui/RegisterPage.tsx:86`, `setError(REGISTER_GOOGLE_HINT_MESSAGE)`, with the copy in
   `frontend/src/features/auth/utils/authErrorCodes.ts:34`). This deviation is not recorded anywhere. To follow D8:
   - Change :86 to `setError(rejection.message)`, so the message is rendered verbatim and does not go through
     `formatAuthError`.
   - Delete `REGISTER_GOOGLE_HINT_MESSAGE`.
   - Change the second register test in `authErrors.seam.test.tsx` so that it still proves the code selects the
     branch. For example, send `{message: "email already registered", code: "EMAIL_REGISTERED_WITH_GOOGLE"}` and
     assert that "email already registered" is rendered verbatim and "This email is already registered." is absent.

   If the executor prefers the client copy, amend design.md D8 to say so, and state the reason (it matches LoginPage).
   The visible text is identical today, so the user sees no difference either way. The fix is to make the plan and the
   code agree.

### Non-blocking Suggestions

- The doc comment in `GoogleSignInResolver.scala:17-19` says that when neither lookup finds the conflicting row it
  re-runs "the whole flow once more". The code actually runs the lookups once more and then one more insert, with no
  further recover. That is behaviourally what D5 requires (D5's version only adds a redundant lookup), but the comment
  should say exactly that.
- The GoogleOAuthRoutesSpec :284 flip now asserts only `403`. Asserting `code == GOOGLE_EMAIL_UNVERIFIED` and 0 users
  rows would cost one line each. The new refusal spec already covers both.
- `GoogleOAuthRoutesSupport.scala:12-14`: the new imports sit between existing `com.helio.api._` and
  `com.helio.domain...` lines. Group them with their packages.
