## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 75f6ffe97ce6c66bda054f4818cc2f235cc30c0c against a live-resolved base 3a2db43d132dbd5593a95ce5d3124287b18fdcb6
(`resolve-review-base.sh`, exit 0). Spawn-cwd guard: READY.

### What I verified (with evidence)

- **AC1, refuse-all (unverified, absent claim, no email; new or returning).** `GoogleSignInResolver.resolve` calls
  `verifiedEmail(profile)` before any repository call. It returns `None` unless `emailVerified` is true and the normalized
  email is non-empty, and `None` returns `Left(GoogleEmailUnverified)`. The synthetic `google:<sub>@helio.invalid`
  fallback is deleted from `AuthService.completeOAuth`. `OAuthRoutes` completes `Left` with 403/409 and
  `AuthErrorResponse` inside no `setCookie`. I ran `GoogleOAuthRefusalRoutesSpec` myself and it passed. It checks the live
  DB for zero user rows, zero `user_sessions` and no Set-Cookie on the new, absent-claim and no-email paths. On the
  returning `google_id` path it checks that `avatar_url` and `tier` are unchanged (allowlist configured) and that the
  session count stays the same.
- **AC2, refuse-no-link.** `lookup` checks `google_id` first, then `findByEmail`, which filters on lower(email)
  normalized. A holder with a different `googleId` gives `EMAIL_REGISTERED_WITH_OTHER_GOOGLE`. Any other holder gives
  `EMAIL_REGISTERED_WITH_PASSWORD`. Neither branch writes. `updateReturningGoogleUser` runs only on a `google_id` hit and
  writes only `avatar_url` and `tier`, never `google_id`, so nothing can link. Register gives
  `EMAIL_REGISTERED_WITH_GOOGLE` when the holder has a `googleId`. Otherwise it keeps the plain
  `Conflict("email already registered")`, which `RegisterGoogleHintRoutesSpec` pins.
- **No 500 on a refusal path.** Insert 23505 leads to `flow(insert)`, a single re-resolve. A same-sub race resolves to a
  returning sign-in, and a password or other-Google race resolves to its code (`GoogleSignInRaceSpec`, 3 cases). The
  register 23505 recover re-reads the winning row and keeps the Google hint (2 cases). The one remaining 500 needs a
  second 23505 with no row visible both times. Design D5 accepts that and documents it in the resolver scaladoc. A
  refusal can never be thrown as an exception: refusals are values on `Left`.
- **Coded bodies, schema and fixtures agree.** The `AuthRefusal` constants match the 4 fixtures in
  `shared-test-fixtures/auth-errors/`. `AuthErrorSeamSpec` drives the real callback and register routes and asserts
  `status`, body equality and schema validation for both the produced body and the fixture body. The schema has
  `required [message, code]`, a code enum and `additionalProperties: false`.
- **Frontend distinct messages.** `authErrorCodes.ts` maps the 3 Google codes to distinct `?error=` values and messages,
  and keeps `oauth_failed` generic. RegisterPage shows the server message verbatim for `EMAIL_REGISTERED_WITH_GOOGLE`.
  `authErrors.seam.test.tsx` reads the same fixtures. Each callback refusal shows its own message and none of the others.
  Fresh run of `npx jest src/features/auth`: 14 suites, 143 tests passed. `npm run typecheck` is clean. `eslint
  --max-warnings 0 src/features/auth` exits 0. The `register` rejectValue has no other consumer: the only
  `register.rejected` reducer ignores the payload.
- **Audit (D7).** On `Left`, `completeOAuth` writes `auth.login.failed` with actor None and metadata `{identifier:
  normalized email or "", reason: code}`, with no sub and no token. The audit test in the refusal spec checks exactly one
  new row per case, the key set, the null actor, no "sub-audit" in the metadata, and no `auth.register` or `auth.login`
  rows.
- **Backend gates (fresh run).** I ran these with the permitted sbt shape: GoogleOAuthRefusalRoutesSpec,
  GoogleSignInRaceSpec, AuthErrorSeamSpec, RegisterGoogleHintRoutesSpec, GoogleOAuthRoutesSpec,
  GoogleOAuthRoutesCallbackSpec and AuthServiceSpec. Result: `Tests: succeeded 69, failed 0`.
- **Mutation evidence.** `evidence/mutations.txt` records M1 to M10, each red, covering the gate, the email branch, the
  other-Google branch, the 23505 recover, the audit, the register hint, the register race recover, and both client
  mappings. I read these as claims. They agree with what each test I read actually asserts.
- **D10, existing-test edits.** I compared the diffs of AuthServiceSpec, AuthServiceSupport, GoogleOAuthRoutesSpec and
  GoogleOAuthRoutesCallbackSpec line by line against D10's dispositions. The flips are to 403 or `Left(Unverified)`. The
  password collision becomes a 409 code. `emailVerified = true` is added only where D10 lists it. The unwrap is the
  prescribed `Right(...)`/`fail`. I found no other assertion changed. The added live-row checks (`userCount() shouldBe 0`,
  `sqlCount ... shouldBe 0`) only strengthen the tests.
- **CLAUDE.md `HELIO_OWNER_EMAILS` row.** It adds that an unverified or email-less Google sign-in is refused with
  `403 GOOGLE_EMAIL_UNVERIFIED` and creates or changes no account. That matches the code. The owner-promotion text is
  still accurate, because `ownerEligible = isOwnerEmail(verifiedEmail)`.
- **File length.** Every file the PR creates or grows is at most 367 lines: AuthService.scala 328, AuthServiceSpec 360,
  authSlice.ts 367, and all new files 164 or fewer.
- **UI.** I started the servers with start-servers.sh (assert-phase PASS). I visited
  `/login?error=google_email_unverified` and `?error=email_registered_with_other_google` in the default dark theme, saved
  screenshots to the main checkout's `.concertino/scratch/HEL-1856/skeptic-login-*.png`, and looked at both. The messages
  render in the existing `.auth-error` box and the longest wraps to 3 lines cleanly. The only console error is the
  expected unauthenticated `/api/auth/me` 401. No CSS or markup changed, only the string source, so these screenshots
  carry no weight for the verdict and I did not persist them. I stopped the servers with stop-servers.sh. I wrote nothing
  to the lane DB, so there is no residue: the specs use embedded Postgres.

### Verdict: CONFIRM

### Non-blocking notes

- `isGoogleSignInErrorCode` uses `value in LOGIN_ERROR_VALUE`, which also matches inherited keys such as `"toString"`.
  The server only ever sends enum codes, so this cannot be reached today. `Object.hasOwn` would be stricter, and it is
  what `loginErrorMessage` already does.
- Ruling 2 requires the PR body to say that an account whose only sign-in is an unverified or synthetic Google identity
  can no longer sign in. It should also carry the upper-bound count query from design.md Risks. Delivery should check
  this when the PR is opened, because there is no PR yet to review.
- In AuthServiceSpec, the unverified-refusal assertions match `refusal.message` against itself, so the message text is
  pinned only by the seam spec. That is acceptable because the seam covers it.
