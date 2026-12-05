## Context

Main at 3a2db43d1. `GoogleProfile` already carries `emailVerified` (HEL-1852, `api/protocols/auth/AuthProtocol.scala`;
only `true`/`"true"` count). `AuthService.completeOAuth` (`services/auth/AuthService.scala`) uses it only for owner
eligibility, then calls `UserRepository.upsertGoogleUser`, which matches on `google_id` and otherwise inserts. An
existing password account with the same email makes that insert hit the `lower(email)` unique index (V148, 23505);
nothing catches it, so `OAuthRoutes.completeOAuthExchange` answers `500` (pinned today by GoogleOAuthRoutesSpec:308).
`register` answers `409 "email already registered"` for any existing email. `ErrorResponse` has a single `message`.
The web client maps every callback failure to `/login?error=oauth_failed`, and the `register` thunk forwards only
`response.data.message`. Owner rulings 2026-12-05: Q1 `refuse-no-link`, Q2 `refuse-all`, Q3 `409-with-google-hint`.

## Goals / Non-Goals

Goals: refuse unverified / email-less Google sign-ins (new and returning) with nothing written; refuse every Google
sign-in whose email belongs to another account with a truthful 409; give password sign-up on a Google email a Google
hint; never 500 on any of these; distinct client messages pinned by a seam test.
Non-goals: linking of any kind; revoking existing sessions of now-refused accounts; HEL-1715; prod data queries.

## Decisions

**D1. One coded error body, scoped to auth.** New `AuthErrorResponse(message: String, code: String)` + `jsonFormat2` in
`AuthProtocol.scala`; `schemas/auth/auth-error-response.schema.json` (`required: [message, code]`, `code` enum,
`additionalProperties: false`). `ErrorResponse` is unchanged. Precedent: `PatchSetAlreadyAppliedResponse` in
`ServiceResponse.completeError`. Codes (status, message, held as constants in one place):
- `GOOGLE_EMAIL_UNVERIFIED` 403: "Your Google account's email address is not verified. Verify it with Google, then try
  again."
- `EMAIL_REGISTERED_WITH_PASSWORD` 409: "An account with this email already exists. Sign in with your email and
  password."
- `EMAIL_REGISTERED_WITH_OTHER_GOOGLE` 409: "This email is already used by a different Google account. Sign in with the
  Google account you used before."
- `EMAIL_REGISTERED_WITH_GOOGLE` 409: "This email is registered with Google sign-in. Continue with Google to sign in."

**D2. Refusal is a separate return type, not a `LoginOutcome` case.** `completeOAuth` returns
`Future[Either[AuthRefusal, LoginOutcome]]`, where `AuthRefusal(kind, code, message)` (defined in `services/auth`, not the API protocol) and `kind` is an HTTP-agnostic
service enum (`Unverified` | `Conflict`), mapped to 403/409 only in `OAuthRoutes` and `ServiceResponse` (services stay
HTTP-agnostic, ServiceError.scala:9-10). `LoginOutcome`, the password login match (`AuthRoutes`) and
`auditLoginOutcome` are untouched; test code that casts `completeOAuth`'s result changes per D10's unwrap bullet.
`OAuthRoutes` completes `Left` with the mapped status and `AuthErrorResponse` and no cookie. `register` gets a new
`ServiceError.AuthRefused(refusal)` mapped in `ServiceResponse.completeError`/`statusCodeFor` (exhaustive match).

**D3. Verification gate runs before any DB access.** `completeOAuth` first requires `profile.emailVerified &&
profile.email.exists(_.trim.nonEmpty)`; otherwise `Left(GOOGLE_EMAIL_UNVERIFIED)` with no repository call. This
covers returning `google_id` users too (Q2), whose `avatar_url`/`tier` stay untouched. The synthetic
`google:<sub>@helio.invalid` fallback is deleted; `ownerEligible` becomes the allowlist check alone. Update the doc
comment above `completeOAuth` (it currently says OAuth never produces `auth.login.failed`).

**D4. Collision check: google_id first, then email, branch on the found row.** `findByGoogleId(sub)` hit → returning
user (existing behaviour, avatar/tier update, MFA gate). Else `findByEmail(normalized)` hit → never link, never write:
the found row has a different non-null `google_id` → `EMAIL_REGISTERED_WITH_OTHER_GOOGLE`; otherwise (a password
account) → `EMAIL_REGISTERED_WITH_PASSWORD`. The branch uses `User.googleId`, already loaded, no new SQL. Else insert.
`upsertGoogleUser` is split (or replaced) into an update for the returning case and an insert for the new case, so the
google_id lookup is not repeated. D3-D5 live in a new `services/auth/GoogleSignInResolver.scala` (gate, lookups,
branch, race recovery) that `completeOAuth` calls, so `AuthService.scala` (314 lines) does not approach 400.

**D5. Race → re-resolve once, never 500.** A 23505 on the new-user insert (concurrent same-sub sign-in, or a concurrent
register) is caught with the existing `AuthService.isUniqueViolation` and D4's lookups re-run once: same `google_id` →
returning-user sign-in; an email row → D4's branch codes (never a code that names the wrong sign-in method). Neither
found (the conflicting row was deleted between the insert and the re-read) → run the whole D4 flow (lookups + insert)
exactly once more. Only a second unique violation on that retry with still no row found falls through to the existing
generic 500 path, exception logged: a row created and deleted twice inside one request is not a supported state, and
the test for D5 covers the two resolvable branches. Any other exception keeps the existing generic 500. Test seam: a
`UserRepository` subclass whose new-user insert method writes the competing row (same sub, a password row, or an
other-Google row) through the real repository before calling `super`, so the real 23505 reaches the recover.

**D6. Register hint.** In `register`, a `findByEmail` hit whose user has `googleId.isDefined` → `AuthRefused(409,
EMAIL_REGISTERED_WITH_GOOGLE)`; otherwise keep `Conflict("email already registered")` (body unchanged). The existing
23505 recover re-reads `findByEmail` and applies the same branch, so a register that races a Google insert still gets
the Google hint. `isUniqueViolation` is widened to `private[auth]` so `GoogleSignInResolver` can use it.

**D7. Audit.** A refused Google sign-in records `auth.login.failed` with `actorUserId = None` and metadata
`{identifier: <normalized email or "">, reason: <code>}`. No token, no `sub`. Spec: MODIFIED
`audit-mutation-instrumentation` requirement "A first-time Google OAuth signup writes an auth.register event" (returning
login is by `google_id` only, `upsertGoogleUser` no longer named, refusal audit scenario). Test: task 4.12.

**D8. Client mapping.** `handleOAuthCallback` rejects with the body's `code` when it is one of the three Google codes,
else the existing generic `"OAuth sign-in failed."` (pinned by `authSlice.preferences.test.ts`). `OAuthCallbackPage`
maps the rejection to `/login?error=google_email_unverified|email_registered_with_password|
email_registered_with_other_google|oauth_failed`; `LoginPage` renders one distinct message per value in the existing
`.auth-error` element; an unknown value renders nothing. The `register` thunk's rejectValue becomes `{message: string,
code?: string}` (code copied from the 409 body); `RegisterPage` shows the Google-hint sentence when `code ===
"EMAIL_REGISTERED_WITH_GOOGLE"` (RegisterPage renders the server's `message`; LoginPage renders client copies keyed
by error value, pinned equal to the fixture messages by the seam test), and otherwise passes `message` through the unchanged `formatAuthError` (so the plain
"email already registered" rewrite still works). Every consumer of the `register` rejectValue is updated.

**D9. Seam.** `shared-test-fixtures/auth-errors/{google-email-unverified,email-registered-with-password,
email-registered-with-other-google,email-registered-with-google}.json` hold `{status, body}`. A new backend seam spec
drives the REAL routes (callback via the `GoogleOAuthRoutesSupport` profile override; register via the real route) and
asserts each body equals its committed fixture and validates against the schema (pattern: `AskSeamSpec`). Frontend
tests read the same files for `OAuthCallbackPage`, `LoginPage` and `RegisterPage`.

**D10. Existing-test dispositions (the evaluator's arbiter; no other existing assertion may change).**
- Flip to the refusal (route specs: 403; AuthServiceSpec: `Left(AuthRefusal(Unverified, GOOGLE_EMAIL_UNVERIFIED, _))`; keep each case; the malformed-value case at :263 is the only malformed-claim coverage):
  AuthServiceSpec :250, :257, :263, :272, :280, :286; GoogleOAuthRoutesSpec :284; GoogleOAuthRoutesCallbackSpec :50.
- Flip to 409 `EMAIL_REGISTERED_WITH_PASSWORD`: AuthServiceSpec :293 (`isFailure`); GoogleOAuthRoutesSpec :308 (500).
- Add `emailVerified = true` (verification unrelated to what they test): AuthServiceSpec :111, :126, :333/:336;
  GoogleOAuthRoutesCallbackSpec :78, :201, :260, :288; GoogleOAuthRoutesSpec :182. :111/:113/:115 and :126 need nothing
  else (they only await or assert `should not be null`).
- Mechanical unwrap of the new `Either` (no assertion change): `AuthServiceSupport.oauthUser` (:94-95) and the inline
  casts at AuthServiceSpec :334 and :337 change from `.asInstanceOf[LoginOutcome.SessionEstablished]` to a match
  `case Right(o: LoginOutcome.SessionEstablished) => o` that fails the test (`fail(...)`) on any other value. Callers of
  `oauthUser` (:224-:289) change only per the flips above.
- No change (never reaches `completeOAuth`; state or token exchange fails first): Callback :131, GoogleOAuthRoutesSpec
  :153. Line numbers are at 3a2db43d1; the PR names each edited test.

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` or hook-invoked script is touched.

## Risks / Trade-offs

- Q2 lock-out set: an account that signs in only through Google and whose Google profile has no verified email AT
  SIGN-IN TIME can no longer sign in. Because the lookup is `google_id` first, a returning account whose stored email is
  synthetic still signs in when Google now reports a verified email. Existing sessions are not revoked. The PR gives an
  upper-bound count for the synthetic subset only (`SELECT count(*) FROM users WHERE google_id IS NOT NULL AND
  password_hash IS NULL AND email LIKE 'google:%@helio.invalid'`); the verification state is not stored, so the real
  set cannot be counted from the DB.
- Distinct codes reveal that an address has an account and how it signs in; registration's 409 already revealed
  existence, and Q3 accepted revealing the method.
- No migration. New tests go in new spec files (4.1-4.6 would push GoogleOAuthRoutesSpec/AuthServiceSpec past 400).

## Planner Notes

- Self-approved: 403 for unverified, 409 for collisions; `EMAIL_REGISTERED_WITH_OTHER_GOOGLE` (skeptic r1 CR1, no link,
  consistent with Q1); the error-query values; the audit shape; the fixture layout.
- CLAUDE.md `HELIO_OWNER_EMAILS` row stays accurate; add a clause that an unverified Google sign-in is refused outright.
