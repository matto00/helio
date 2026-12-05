## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 3a2db43d132dbd5593a95ce5d3124287b18fdcb6. The change dir is untracked, so I read the artifacts from
the worktree. Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/google-signin-verified-linking/HEL-1856`.
I read the lane constraints first and opened no .env file.

### What I verified (with evidence)

- **The owner rulings are implemented faithfully.**
  - Q1 refuse-no-link: D4 finds an email row and returns a 409 without writing anything. The password-account code is
    `EMAIL_REGISTERED_WITH_PASSWORD`, with the message "Sign in with your email and password". This message is
    correct for the case: today, a Google-only row is never given a password_hash (`register` never sets google_id;
    `upsertGoogleUser` never links), so no row has both.
  - Q2 refuse-all: D3's gate (`emailVerified && email.exists(_.trim.nonEmpty)`) runs before any repository call. It
    therefore covers returning `google_id` users, and the synthetic fallback at AuthService.scala:209 is deleted.
  - Q3: D6 adds the Google-hint 409. The 23505 recover (AuthService.scala:146-148) re-reads the row, so a register
    that races a Google insert still gets the hint.
- **The cause of the current 500 is what the design says.** `upsertGoogleUser` (UserRepository.scala:74-117) inserts
  without a recover, and `OAuthRoutes.completeOAuthExchange` sends every other `Failure` to a 500
  (OAuthRoutes.scala:162-166). The returning-user update writes only `avatar_url` and `tier`, never `email`. So
  splitting update and insert (task 1.6) cannot add a new unique-violation path.
- **D4 needs no new SQL.** `findByGoogleId` and `findByEmail` exist (UserRepository.scala:48-54). `findByEmail`
  compares `lower(email)`, so a case-variant email is found.
- **The D2 / `ServiceError.AuthRefused` change has a contained blast radius.**
  - `statusCodeFor` (ServiceResponse.scala:124-139) is the only exhaustive production match on `ServiceError`.
  - The one test match, DraftPreviewPlannerSpec:46-47, has a `case other` arm, so it still compiles.
  - `completeOAuth` callers are exactly the ones D10 lists: OAuthRoutes:148, AuthServiceSupport:95, and
    AuthServiceSpec :296/:333/:336, plus the `oauthUser` callers.
- **I spot-checked the D10 line citations.** AuthServiceSupport:94-95 is the cast. AuthServiceSpec:292-298 is the
  collision test with `isFailure`. AuthServiceSpec:333-337 are the casts on unverified profiles.
  GoogleOAuthRoutesSpec:305-315 is the case that pins the 500.
- **The frontend plan matches the tree.**
  - `handleOAuthCallback` (authSlice.ts:107-117) swallows the error into a generic value.
  - OAuthCallbackPage.tsx:50 hardcodes `oauth_failed`.
  - LoginPage.tsx:39-42 knows only `oauth_failed` and already renders nothing for an unknown value.
  - The `register` rejectValue is consumed only by RegisterPage.tsx:76-80 and the reducer case at authSlice.ts:299.
- **Every spec delta modifies a requirement that already exists.** I found each requirement name in openspec/specs:
  google-oauth-login:15, email-password-auth:8, google-oauth-callback-page:44, oauth-error-display:6 and
  audit-mutation-instrumentation:219. The round-3 audit delta is present: returning login is matched by `google_id`
  only, `upsertGoogleUser` is no longer named, and there is a refusal scenario.
- **Round 3's change request and notes were all addressed.**
  - Audit delta plus task 4.12, with the audit mutation added to 4.11.
  - Task 5.1 for the PR body.
  - `isUniqueViolation` widened to `private[auth]`.
  - `AuthRefusal` moved under `services/auth`.
  - D8 wording tightened.
  - The register race re-reads the row.
- **No placeholders, contradictions or scope drift.** No TODO or TBD remains. The tasks map one-to-one onto D1-D10.
  Linking, session revocation and HEL-1715 are explicitly excluded. Every AC as ruled (AC1-AC3) is covered by
  tasks 1.4-1.10, 2.x and 4.1-4.12.

### Verdict: CONFIRM

### Non-blocking notes

- **D5's same-sub race recovery.** When the race resolves to "returning-user sign-in", the design does not say
  whether the avatar/tier update runs. Either way is harmless, because the competing request just wrote the same
  values. The executor should pick one, and the evaluator should not treat that choice as a defect.
- **Service-level flips in AuthServiceSpec.** D10's "flip to the refusal" means a `Left(AuthRefusal(...))` at the
  service level, which carries no status. The evaluator should read it that way.
- **`ServiceError.AuthRefused` needs a `message`.** It must implement `message`, for example by delegating to
  `refusal.message`. The fall-through `case _` in `completeError` must not catch it before the dedicated
  `AuthErrorResponse` arm.
