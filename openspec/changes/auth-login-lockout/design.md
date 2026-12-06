## Context

See proposal.md and the owner rulings in ticket.md. Ground truth on `main` (fa79bf151):

- `AuthService.login` (`services/auth/AuthService.scala`): unknown email runs `isBcryptedBounded(DummyHash)` and returns
  `ServiceError.Unauthorized()`; an account whose `getPasswordHash` is `None` returns `Unauthorized()` with NO bcrypt
  (the timing gap); a wrong password returns `Unauthorized()`; a correct one goes to `finishLogin` (session or
  `LoginOutcome.MfaRequired`). Failures call `auditFailedLogin` (`auth.login.failed`, `{identifier: raw email}`).
- `MfaService.verifyLogin` (`services/auth/MfaService.scala`): looks up the challenge (5 attempts, 5 min), verifies the
  code, establishes the session; failures record `auth.login.failed` with `{userId}`.
- `ServiceError.TooManyRequests(retryAfterSeconds, reason)` already exists and `ServiceResponse.completeError` already
  sends it as `429` + `Retry-After` + `ErrorResponse(reason)`. No change to either file is needed.
- Pre-identity tables follow `V105__oauth_states.sql`: deny-all RLS (ENABLE + FORCE), explicit GRANT to the privileged
  role, every access through `DbContext.withSystemContext`.
- DB-backed limiter pattern: `PipelineRunGuardRepository` (V109) with `cleanupOldWindows` on the
  `PipelineSchedulerService` tick.
- CORS (`ApiRoutesServiceWiring.corsSettings`) exposes no headers, so a cross-origin browser cannot read `Retry-After`.
- Frontend `authSlice` login/verifyMfa thunks already pass `err.response.data.message` through to the page error area.

HEL-1856 (bbd25d47c, merged into this branch) added a coded auth refusal contract (`AuthRefusal`,
`schemas/auth/auth-error-response.schema.json`, `shared-test-fixtures/auth-errors/`) for Google sign-in and register
`403`/`409` only. It did not change the login or verify thunks (both still surface `data.message`) or the no-hash
branch of `AuthService.login` (still no bcrypt; the file is now 328 lines). The lockout does NOT join that coded
contract: it is the generic `ServiceError.TooManyRequests` `{message}` body, which needs no client code, so the schema
and its fixtures are unchanged (D7 has its own seam fixtures).

## Goals / Non-Goals

Goals: the spec in `specs/auth-login-lockout/spec.md`. Non-goals: those in proposal.md, plus the Google OAuth callback
itself does not read or reset the counter. Consequence (owner ruling 5 applied as written): a locked user WITHOUT MFA
can still sign in with Google; a locked user WITH MFA cannot, because `completeOAuth` issues its challenge through the
same `finishLogin`, and the verify step is throttled on the account's email whatever the primary sign-in was. A
Google sign-in that establishes a session through verify resets the count like any other session.

## Decisions

**D1. Table `login_attempts`, keyed by a hash of the normalized email.** Columns: `email_key TEXT PRIMARY KEY`
(unsalted sha256 hex of `EmailNormalizer.normalize(email)`: obfuscation only, reversible by guessing, not a
protection claim), `failure_count INT NOT NULL`, `window_started_at TIMESTAMPTZ NOT
NULL`, `locked_until TIMESTAMPTZ NULL`. Deny-all RLS as V105 (copy its header rationale; additive only), with
`GRANT SELECT, INSERT, UPDATE, DELETE ON login_attempts TO helio_privileged` (V105 grants no UPDATE; this table needs
it, and a missing grant only shows in prod). Why a hash: the row exists for unknown emails too, and the audit store (access-controlled, owner ruling 7) is
the one place a raw email belongs. Alternative rejected: raw email column (stores arbitrary attacker-supplied emails
in clear in a second table). The V number is taken from origin/main right before the final gate (other lanes add
migrations); verify with `ls backend/src/main/resources/db/migration | sort -V | tail -1` after merging main.

**D2. Charge before checking, refund a challenge (atomic admission).** A check-then-record design lets K concurrent
requests all pass the check before any failure is written, so guesses beyond N slip through. Instead
`LoginAttemptRepository.admit(emailKey, now, cfg)` runs ONE transaction on the privileged pool: `INSERT ... ON
CONFLICT DO NOTHING`, `SELECT ... FOR UPDATE`, then in Scala:
- `locked_until > now` → `Refused(retryAfter = ceil(locked_until - now), min 1)`; no write.
- window expired (`window_started_at + window <= now`) or a past lock (`locked_until <= now`) → reset to count 0,
  `window_started_at = now`, `locked_until = NULL`, then continue.
- charge: `count += 1`; if `count >= max` set `locked_until = now + cooldown`. `UPDATE`, return `Admitted(count)`.
The attempt then runs. Outcomes: session established → `reset(emailKey)` (DELETE the row); MFA challenge issued →
`refund(emailKey)` (one transaction: `count -= 1`, and `locked_until = NULL` if `count < max`); failure → nothing more
(the charge stands), and if the admitted count was `>= max` record `auth.lockout` once (D5). Net effect: the stored
count equals failures; attempt `max + 1` is refused; concurrency can never exceed `max` attempts in flight.
Alternative rejected: in-memory per instance (owner ruling 4).

**D3. Where it hooks.** A `LoginThrottle` service (`services/auth/LoginThrottle.scala`) owns config, admission, the
`429` message and audit/log of lockouts. `AuthService` takes `loginThrottle: Option[LoginThrottle] = None` (the
existing optional-dependency style, `preferenceRepo`); `None` keeps today's behavior so unrelated specs are untouched.
`login` validates the request, then admits on the normalized email BEFORE `findByEmail` (no lookup, no bcrypt when
refused), then runs the existing flow and applies the D2 outcome. `MfaService.verifyLogin` takes the same optional
throttle: after the challenge lookup resolves a user, it admits on that user's email BEFORE verifying the code; an
unknown/expired/capped challenge stays the uniform `401` it is today (no email to key on; the challenge token is
random). `ApiRoutesCoreWiring` constructs one `LoginThrottle` from `DbContext` and passes it to both. Time comes from
the existing `domain.util.Clock` (`SystemClock` in prod, a fixed clock in tests) so window expiry and cooldown are
deterministic in tests.

**D4. Uniform failure timing.** In `AuthService.login`, the `getPasswordHash` → `None` branch runs
`isBcryptedBounded(DummyHash)` like the unknown-email branch. All three failure paths then do one bcrypt; the remaining
difference (one extra indexed query for an existing account) is sub-millisecond against ~200 ms of bcrypt. Proof is a
measurement, not an argument: a test-scope harness (`LoginTimingMeasurementSpec`, excluded from the CI shards by a
tag, run locally by the executor) drives the real `AuthService` on the lane DB, warms up, then takes at least 40
interleaved samples per case. Five cases:
- 401 cases: (1) unknown email, (2) wrong password, (3) Google-only account. So that every sample stays a `401` and
  the throttle cannot turn them into fast `429`s, each 401 sample uses a FRESH email / fresh account (created before
  timing starts), and the throttle is wired with the production defaults (so the admission write is inside the timed
  path, as in prod).
- 429 cases: (4) locked existing account, (5) locked unknown email, each sample against an email pre-locked before
  timing starts.
The harness asserts the status of EVERY sampled response (401 for 1-3, 429 for 4-5) and fails on any mismatch; the
evidence file `openspec/changes/auth-login-lockout/measurements.md` records per case the sample count, status counts,
median and p90, before and after the D4 fix. Pass: after the fix, cases 1-3 have medians within 5% of each other and
cases 4-5 within 5% of each other (or within 1 ms absolute, whichever is larger, since 429s are fast); before the fix
case 3 is visibly lower than 1-2 (the red).

**D5. Audit and logs.** `auth.lockout` via the existing `AuditService.record` call shape (actor `None`, resource
`user`, metadata `{identifier: <email>}`), mirroring `auditFailedLogin`, which receives the email already normalized
by `RequestValidation.validateLoginRequest` (owner ruling 7: raw, i.e. unmasked, in the audit store). For an MFA
lockout the identifier is the account's email. One WARN log line per lockout with the email masked by a pure helper
(`LoginThrottle.maskEmail`: first character of the local part + `***@` + domain; no `@` → `***`). No log line carries
a password or a full email.

**D6. Config.** `LoginThrottleConfig.fromEnv()` reads `AUTH_LOGIN_MAX_FAILURES` (5), `AUTH_LOGIN_FAILURE_WINDOW_SECONDS`
(900), `AUTH_LOGIN_LOCKOUT_SECONDS` (900); a non-numeric value or one `< 1` falls back with a WARN naming the variable
(`PipelineRunGuardConfig.parseStaleRunAfterSeconds` shape, parse functions unit-testable with `Option[String]`).
CLAUDE.md env table gets one row each, stating "driver-proposed, owner-accepted 2026-12-05".

**D7. Client message without a header read.** Prod is cross-origin and CORS exposes no headers, so the frontend cannot
rely on `Retry-After`. The `429` message itself carries the wait ("Try again in 1 minute." / "Try again in N
minutes.", N = ceil(seconds/60), min 1). The existing thunks already surface `data.message`. Seam (`AskSeamSpec`
pattern): a backend seam spec drives the REAL `/api/auth/login` route and the REAL `/api/auth/mfa/verify` route into a
lock and writes `shared-test-fixtures/auth-lockout/login-locked.json` and `mfa-verify-locked.json`, each
`{status, retryAfter, body}` (status 429, the `Retry-After` header value, the body), asserting the route output equals
the file. `Retry-After` is pinned at the seam even though the browser does not read it (D7 choice). New frontend tests
`LoginPage.lockout.test.tsx` and `MfaVerifyPage.lockout.test.tsx` each read their fixture, mock the service to reject
with that status and body, and assert the message renders. Page code changes only if those tests are red. Exposing `Retry-After` in
CORS is left out (it would also change `runToUpdate.ts` behavior in prod; follow-up triage candidate).

**D8. Cleanup.** `LoginAttemptRepository.cleanupStale(now)` deletes rows whose lock is over (`locked_until IS NULL OR
locked_until <= now`) and whose window has expired, privileged pool, called from `PipelineSchedulerService.tick()`
beside `cleanupOldWindows` with the same `recover` + WARN shape.

## Risks / Trade-offs

- [An attacker can lock a victim's email out of password login for 15 minutes by guessing] → accepted by the owner
  rulings (lockout independent of the password is the ticket's requirement). Google sign-in stays available only for
  accounts without MFA; an MFA-enrolled account is blocked at the verify step for the cooldown whether it signed in
  by password or Google (stated in the PR's risk notes). Register is untouched.
- [Every unknown-email attempt inserts a row] → growth bounded by request rate and the tick cleanup; noted in the PR
  with HEL-837.
- [Without IP keying, one client can still try 5 passwords against every email] → HEL-837; stated in the PR.
- [Existing specs or e2e that fail login 5+ times for one email through `ApiRoutes`] → executor counts failed logins
  per email across a WHOLE spec (fixed emails like `nobody@example.com` recur across test cases), adds
  `login_attempts` to the embedded-DB `cleanDb()` helpers that run route specs, and fixes the rest with distinct
  emails; never by disabling the throttle in production wiring.
- [A refund race: refund after the row was reset] → refund on a missing row is a no-op; count never below 0.
- [RLS never runs in dev/CI] → the migration copies V105's deny-all shape plus the UPDATE-bearing GRANT. Proof runs on
  `ProductTelemetryDbHarness` (migrations only, NOSUPERUSER NOBYPASSRLS, no hand grants; the `PipelineRootWriteGrantsSpec`
  pattern), NOT on a fixture that runs `GRANT ... ON ALL TABLES ... TO helio_privileged` (those make a grant check
  vacuous): assert `has_table_privilege('helio_privileged','login_attempts', p)` for SELECT, INSERT, UPDATE, DELETE,
  the deny-all policy in `pg_policies`, and `relforcerowsecurity`; red by the named mutation "drop UPDATE from the
  GRANT".

## Migration Plan

Additive table; no backfill. Rollback = deploy the previous image; the table is inert without the code.

## Planner Notes

- Self-approved: hash key (D1), charge-and-refund admission (D2), no CORS change (D7), Google OAuth not counted.
- Self-approved after design round 2 (non-blocking notes): a `429` refusal writes NO audit row (bounded audit growth
  under attack; stated in the PR); a refused verify does NOT consume the MFA challenge's own `attempts`; the seam spec
  runs the real routes with a fixed `Clock` so `retryAfter` and the minutes text are deterministic; the PR risk notes
  name that a Google sign-in on a locked MFA account still creates a challenge row that then fails `429` at verify;
  `cleanupStale` failure is logged with the same level/shape as the `cleanupOldWindows` recover beside it.
- HEL-1856 fence: lifted; HEL-1856 is on origin/main (bbd25d47c) and this branch is based on it. Build on its versions
  of the auth files. `ServiceError`/`ServiceResponse` need no edit.
- File length: `AuthService.scala` is 328 lines; keep its growth small (throttle logic lives in `LoginThrottle`). Any
  file created or grown past ~400 lines is split in this PR.
