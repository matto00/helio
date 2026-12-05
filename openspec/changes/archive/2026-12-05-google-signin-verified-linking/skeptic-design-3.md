## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 3a2db43d132dbd5593a95ce5d3124287b18fdcb6 (the change dir is untracked; the planning artifacts were read
from the worktree). Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/google-signin-verified-linking/HEL-1856`.

### What I verified (with evidence)

- **Owner rulings are implemented faithfully.**
  - Q1 refuse-no-link: D4 never writes on an email hit and returns `EMAIL_REGISTERED_WITH_PASSWORD`. The 409 message is
    "Sign in with your email and password". The current 500 comes from the unhandled insert in
    `UserRepository.upsertGoogleUser` (UserRepository.scala:75-117) plus the generic `Failure` arm in
    `OAuthRoutes.completeOAuthExchange` (OAuthRoutes.scala:144-167). It is pinned today by GoogleOAuthRoutesSpec:308.
  - Q2 refuse-all: the D3 gate runs before any repository call, covers returning `google_id` users, and deletes the
    synthetic path at AuthService.scala:216.
  - Q3: D6 adds the Google-hint 409. The password-vs-password body stays unchanged, which matches
    AuthService.scala:117 and RegisterPage.test.tsx:105.
- **D4 needs no new SQL, as claimed.** `findByGoogleId` and `findByEmail` already exist (UserRepository.scala:48-54).
  `findByEmail` compares `lower(email)` to the normalized email, so a case-variant collision is found. `User.googleId`
  is loaded (UserAndTokenModels.scala:22).
- **D5's race premise holds.** `users_google_id_idx` is unique on non-null values (V8). The `lower(email)` index is
  V148. `UserRepository` is a non-final class (UserRepository.scala:14), so the D5 subclass test seam works.
  `isUniqueViolation` is `private` to `object AuthService` (AuthService.scala:279); see the notes below.
- **The D2 `Either` return touches only the callers D10 names.** A tree-wide grep finds `completeOAuth` called only in
  OAuthRoutes.scala:148, AuthServiceSpec :113/:115/:126/:296/:333/:336, and AuthServiceSupport:95. `upsertGoogleUser`
  is called only at AuthService.scala:221. Nothing else uses `ServiceError.PatchSetAlreadyApplied` /
  `TooManyRequests` in a match that a new `AuthRefused` would break, beyond ServiceResponse.scala:76-139 and the
  patch-set files, which match specific cases.
- **The D10 dispositions are correct line by line.** I read every cited test:
  - AuthServiceSpec :250/:257/:263/:272/:280/:286 drive unverified, absent or malformed claims, or no email, and must
    flip.
  - :293 is the collision case.
  - :111/:126/:333/:336 build a default `emailVerified=false` profile.
  - GoogleOAuthRoutesSpec :182/:284/:308 and Callback :50/:78/:201/:260/:288 match their stated buckets.
  - The tests D10 leaves alone are unaffected. Callback :153 fails in `fetchGoogleProfileImpl` and never reaches
    `completeOAuth`. GoogleOAuthRoutesSpec :214/:240 are already verified.
  - Outside these files, PublicRouteOwnerIdLeakApiSpec:370-371 fails on state first, and e2e/auth-cookie-migration.spec.ts:141
    stubs the callback at 200. Neither is affected.
- **The frontend plan matches the tree.**
  - `handleOAuthCallback` (authSlice.ts:107-117) swallows the error today.
  - `OAuthCallbackPage.tsx:51` hardcodes `oauth_failed`, and `LoginPage.tsx:39-42` knows only `oauth_failed`.
  - The only consumers of the `register` rejectValue are `RegisterPage.tsx:79-80` and the `register.rejected` reducer
    (authSlice.ts:299, which ignores the payload). RegisterPage tests mock at the service layer, so the rejectValue
    shape change does not break them.
  - httpClient.ts intercepts only 401, so the new 403/409 reach the thunk.
- **The spec deltas match the baseline requirement names.** "Google OAuth callback — successful login", "User
  registration", "OAuthCallbackPage handles backend exchange failure" and "Login page reads error query parameter" all
  exist in openspec/specs. The round-2 contradiction ("google_id is not the profile's sub") is fixed: the scenario now
  says "whose `google_id` is null".
- **The schema location is valid.** `schemas/auth/` exists, and `npm run check:schemas` (scripts/check-schema-drift.mjs)
  checks schemas against the case classes under api/protocols, so D1's case class plus schema pair falls under the
  existing drift gate.

### Verdict: REFUTE

### Change Requests

1. **A contract delta is missing: `audit-mutation-instrumentation` will contradict the shipped behaviour, and the new
   D7 audit behaviour has no spec and no test.**
   - `openspec/specs/audit-mutation-instrumentation/spec.md:219-233` ("A first-time Google OAuth signup writes an
     auth.register event") defines the returning case as "a Google OAuth exchange ... for an **email**/googleId that
     already has an account". For that case it requires "exactly one login-outcome event" (`auth.login` /
     `auth.login.challenged`). It also names `upsertGoogleUser`, which task 1.6 splits or replaces.
   - After this change, an email that already has an account is refused (Q1). Per D7 that writes `auth.login.failed`,
     not a login-outcome event. An unverified sign-in for an existing `google_id` is also refused.
   - This change touches no artifact that covers this. Archived as is, the spec would state the old "match on email =
     returning login" behaviour that Q1 forbids.

   Required:
   - (a) Add `specs/audit-mutation-instrumentation/spec.md` with a MODIFIED delta of that requirement. It should define
     a returning Google login by `google_id` only, and stop naming `upsertGoogleUser` (name `completeOAuth` creating a
     user instead).
   - (b) In that delta, add a scenario for D7: a refused Google sign-in (each of the three codes) writes exactly one
     `auth.login.failed` event with a null actor and metadata `{identifier, reason}`. It writes no `auth.register` and
     no `auth.login` / `auth.login.challenged`, and no token or `sub`.
   - (c) Add a task under group 4 that asserts (b) against the live `audit_events` rows (pattern:
     GoogleOAuthRoutesCallbackSpec :257/:285 with `withAudit = true`). Include it in the 4.11 mutation list (refusal
     audit removed shows red). Today task 1.10 implements D7, but no test anywhere would fail if it were dropped or
     wrote the wrong shape.

### Non-blocking notes

- **Register race asymmetry (D6 compared with D5).** D5 takes care that a Google-side race returns the code that
  names the right sign-in method. D6 keeps the plain `Conflict("email already registered")` when a register races a
  Google insert (AuthService.scala:146-148). The spec's "Registration for an email held by a Google account" uses
  SHALL. In that narrow race the response carries no Google hint. The message is truthful, but it falls short of the
  SHALL. The cheapest fix is a `findByEmail` re-read inside the recover that applies D6's branch. The alternative is
  to qualify the scenario.
- **PR-body obligation (ruling Q2 plus the driver note).** No task carries this obligation. The PR body must say
  plainly which accounts are locked out, and must give the count query from design Risks. Add a delivery line (for
  example "5.1 PR body: lock-out statement plus the synthetic-subset count query, not run") so the orchestrator cannot
  drop it.
- **`isUniqueViolation` visibility.** It is `private` in `object AuthService`, which `GoogleSignInResolver` cannot
  reach. Widen it to `private[auth]` or move it. This is mechanical.
- **Where `AuthRefusal` lives.** Task 1.1 puts `AuthRefusal` in `AuthProtocol.scala` (api/protocols), but D2 calls it
  a service-level, HTTP-agnostic value, and `ServiceError.AuthRefused` will reference it. The services→api.protocols
  dependency already exists (AuthService.scala:8), so this is not a layering break. Defining `AuthRefusal` under
  `services/auth` and keeping only `AuthErrorResponse` in the protocol would match D2's wording.
- **D8 wording.** The parenthetical "the client renders the SERVER's message for every coded refusal" is immediately
  qualified by "LoginPage holds client copies". A tighter phrasing would be: "RegisterPage renders the server's
  message; LoginPage renders client copies pinned equal to the fixtures".
- **Service-level flips.** D10's "flip to the 403 refusal" for AuthServiceSpec means
  `Left(AuthRefusal(Unverified, GOOGLE_EMAIL_UNVERIFIED, _))` at the service level, which has no status. The evaluator
  should read it that way.
- **Weak existing assertion.** AuthServiceSpec:126 (`should not be null`) is weaker after the change, because a `Left`
  is also non-null. With `emailVerified = true` added it still exercises the success path, so this is acceptable.
- **Unreachable message for rows with neither credential.** A row with neither `password_hash` nor `google_id` (the
  V10 system user) would get the "sign in with your email and password" message. That address is not a realistic
  Google email, so no action is needed.
