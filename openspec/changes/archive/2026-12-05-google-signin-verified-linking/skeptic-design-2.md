## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 3a2db43d132dbd5593a95ce5d3124287b18fdcb6 on branch bug/google-signin-verified-linking/HEL-1856. The
change dir is untracked planning output. I read the lane constraints and ticket.md first, then proposal.md, design.md,
tasks.md, the four spec deltas and skeptic-design-1.md (which I treated as a set of claims). Every conclusion below
comes from the live tree. No servers or DB were used, and no .env file was opened.

### What I verified (with evidence)

- **The owner rulings are carried faithfully.**
  - Q1 refuse-no-link: D4 never links and never writes. The ADDED requirement in `google-oauth-login` and the
    `EMAIL_REGISTERED_WITH_PASSWORD` code carry it.
  - Q2 refuse-all: D3 gates before any DB access and covers returning `google_id` users. The synthetic
    `google:<sub>@helio.invalid` path (AuthService.scala:216) is deleted. The proposal marks the change BREAKING, and
    the Risks section words the lock-out set correctly.
  - Q3 409-with-google-hint: D6 and the `email-password-auth` delta carry it. The password-vs-password body stays
    `"email already registered"`. That literal string is matched only by RegisterPage.tsx:27 and AuthService.scala:117
    and :147.
- **Round-1 CR1 (a different Google id holds the email) is resolved.** D4 branches on `User.googleId`
  (UserAndTokenModels.scala:22, already loaded by `findByEmail`), and `EMAIL_REGISTERED_WITH_OTHER_GOOGLE` is a new
  code. It extends Q1's no-link rule and does not override it.
- **Round-1 CR3 (the register thunk loses `code`) is resolved.** Task 2.4 widens the rejectValue to
  `{message, code?}`. RegisterPage.tsx is the only consumer of `register`'s payload (grep for `register(` in non-test
  code). `formatAuthError` (RegisterPage.tsx:26-30) keeps working on `message`. The existing RegisterPage.test.tsx:105
  mocks `{response: {data: {message}}}` with no code, so it stays valid.
- **The returning-user path cannot open a new collision.** `upsertGoogleUser`'s returning branch
  (UserRepository.scala:81-88) updates only `(avatarUrl, tier)` and never the email. D4's split into update + insert
  keeps that.
- **D5 race handling.** `isUniqueViolation` exists (AuthService.scala:279; private on the companion, so the class can
  reach it). Re-resolving `google_id` first, then email, gives the correct code for each index that could fire. The
  "neither found, retry once, then generic 500" rule is stated.
- **Layering and contract.** `services/auth/*` already imports `com.helio.api.protocols.auth` (AuthService.scala:8,
  MfaService.scala:5), so `ServiceError.AuthRefused(AuthRefusal)` adds no new layer direction. The existing precedent
  for a coded error body is `PatchSetAlreadyApplied` -> `PatchSetAlreadyAppliedResponse(message, code)`
  (ServiceError.scala:53, ResourceProtocol.scala:23). No OpenAPI document covers `/api/auth/*` (the grep finds only
  `schemas/auth/mfa-required-response.schema.json` and `openspec/config.yaml`), so the new schema plus the seam
  fixtures are the full contract update.
- **Frontend.** `handleOAuthCallback` (authSlice.ts:107-117) keeps its `string` rejectValue, so D8 stays type-stable.
  OAuthCallbackPage.tsx:51-53 is the only failure branch to change. LoginPage.tsx:39-42 recognises only
  `oauth_failed` today. The provider-param branch (`error !== null`, OAuthCallbackPage.tsx:26-29) stays
  `oauth_failed`, which matches the spec. e2e/auth-cookie-migration.spec.ts:141 stubs a 200 callback and is
  unaffected.
- **D10 line numbers are checked against the tree.**
  - AuthServiceSpec :250 :257 :263 :272 :280 :286 :293 :111 :126 :333/:336 match their named tests.
  - GoogleOAuthRoutesSpec :153 :182 :284 :308 match. :214 and :240 already use `stubProfile(..., Some(JsBoolean(true)))`
    and need nothing.
  - GoogleOAuthRoutesCallbackSpec :50 :78 :131 :201 :260 :288 match.
  - Callback :153 (the generic-500 leak test) fails in `fetchGoogleProfileImpl` before `completeOAuth`, so it needs no
    change. D10 does not list it.
  - PublicRouteOwnerIdLeakApiSpec:370-371 hit only bad-state paths and are unaffected.

### Verdict: REFUTE

Both defects are small, and both are text fixes to the artifacts. They are blocking because each one gives the
executor or evaluator a false or self-contradicting instruction. That is exactly the gap that round-1 CR2 asked D10
to close.

### Change Requests

1. **D2 and D10 misstate the test fallout of the `Either` return type. Following D10 literally fails at runtime.**
   D2 says "`LoginOutcome`, the password login match, `auditLoginOutcome` and the `SessionEstablished` test helpers
   are untouched". That is false. `completeOAuth` will return `Future[Either[AuthRefusal, LoginOutcome]]`, but:
   - `AuthServiceSupport.scala:94-95` (`oauthUser`) does
     `await(service.completeOAuth(profile)).asInstanceOf[LoginOutcome.SessionEstablished]`. Scala 2.13.15 compiles
     that cast unchecked, so every caller throws `ClassCastException` (`Right` is not `SessionEstablished`). The
     callers are AuthServiceSpec :224, :231/:232, :239, :247, :252, :259, :268, :274/:275, :282/:283 and :289.
   - AuthServiceSpec.scala:334 and :337 do the same cast inline. D10 lists :333/:336 as "Add `emailVerified = true`
     **only**". That instruction is wrong: those lines also need the cast changed to unwrap the `Right`.

   Revise D2 to drop the claim about the test helpers. Add a D10 bullet named, for example, "mechanical unwrap of the
   new `Either`". It should name `AuthServiceSupport.oauthUser` and AuthServiceSpec:334 and :337, and give the
   prescribed form, for example `.toOption.get` or a `case Right(o: LoginOutcome.SessionEstablished)` match. That lets
   the evaluator tell these edits apart from an assertion change. Also say that :111/:113/:115 and :126 need no
   unwrap: they only await, or assert `should not be null`.

2. **Two ADDED scenarios in `specs/google-oauth-login/spec.md` contradict each other for one input.** In the scenario
   "Google sign-in meets an existing password account", the WHEN reads: the email "belongs to an existing user whose
   `google_id` is not the profile's `sub`". A row whose `google_id` is a *different non-null* value matches that WHEN
   (THEN `EMAIL_REGISTERED_WITH_PASSWORD`). It also matches the next scenario, "...held by a different Google
   identity" (THEN `EMAIL_REGISTERED_WITH_OTHER_GOOGLE`). This looks like round-1 wording that was not updated after
   the other-Google branch was added. The requirement bullet above it already says "whose `google_id` is null (a
   password account)", and D4 agrees. Change the scenario's WHEN to "whose `google_id` is null". This text gets
   archived into `openspec/specs/` and is what the evaluator traces task 4.4 against.

### Non-blocking notes

- AuthService.scala is 314 lines. The D3/D4/D5/D7 additions (gate, two-lookup branch, race re-resolve with one retry,
  refusal audit) could push it toward 400. Under the lane's fix-in-PR rule, the executor must split it in this PR if
  it grows past that. Planning a small extracted helper now, for example a `GoogleSignInResolver` holding D4 and D5,
  would avoid a split late in the cycle.
- Task 4.6 does not say how the 23505 race is induced. Once D4 splits the upsert into update + insert, the obvious
  seam is a `UserRepository` subclass whose Google-insert method writes the competing row before calling `super`.
  Stating this would stop a test that never reaches the recover, and make task 4.11's "recover removed" mutation
  meaningful.
- D8 does not say whether RegisterPage's Google-hint sentence is a client constant or the server's `message`. Either
  works. The frontend seam test (task 4.10) should pin the chosen one.
- `AuthRefusal(status, ...)` lives in a service-layer value. Keep `status` an HTTP-agnostic value (an Int, or a small
  enum mapped in `ServiceResponse`/`OAuthRoutes`) to follow the comment on ServiceError.scala:9-10 ("Services are
  HTTP-agnostic").
