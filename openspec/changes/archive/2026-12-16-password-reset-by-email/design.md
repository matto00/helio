## Context
HEL-1715 gave us `email_link_tokens` (purpose-scoped, hashed, `consume(hash, purpose)(action)`), `EmailLinkDelivery` and
the send-outcome rules, all in `EmailVerificationService`. HEL-837 gave `ClientIpRateLimiter`. `LoginThrottle` (HEL-499)
locks an email for password login AND `mfa/verify`. `MfaService` keeps 5-minute login challenges. V160 marked only
Google accounts verified, so **every password account that has not pressed a verification link is unverified**. No
Google account gained or gains a password (HEL-1856 never links), but accounts linked before HEL-1856 can hold both.

## Goals / Non-Goals
**Goals:** AC1-AC6 in `ticket.md`. **Non-Goals:** `proposal.md`.

## Decisions
### D1 The answer never waits for anything about the account
`POST /api/auth/password-reset/request {email}`: per-IP limit, then parse, normalise and format-check the address (same
rule as sign-up), then `503 EMAIL_UNAVAILABLE` if email is not configured (depends only on config), then start ONE
background job and answer `202 {"status":"requested"}`. No lookup, count, token insert or send happens before or is
awaited by the answer. So status, body, headers and time cannot depend on the account. (Padding the time of a
lookup was rejected: never exact.) The job runs in `Future(...)` off the request
thread and swallows every failure. Its log lines use fixed text: no address, user id, token, or which branch ran. A
refused or failed send is logged only by the sender itself (`HttpResendEmailSender`: a fixed text with the provider's status
code, or the failure, never the provider's body, the address, the feature or the branch), and the job adds no line of its
own for it, so a log cannot say which case applied. Audit rows (stored per account, not logs) do record
`auth.password_reset.requested` for a known account.
### D2 What each account gets
| Account                       | Mail                                                   | Why                                    |
| ----------------------------- | ------------------------------------------------------ | -------------------------------------- |
| Password, verified            | reset link, 1 h                                        | the feature                            |
| Password, unverified          | the **verification link** (24 h), worded for this case | below                                  |
| Password and Google, verified | reset link; Google sign-in keeps working               | it has a password to reset             |
| Google only                   | "sign in with Google", a link to `/login`, no token    | owner ruling                           |
| Unknown                       | none                                                   | a mail would let anyone mail strangers |

Unverified accounts: the ruling says they get no mail except the verification link; recovery says they must not be
locked out. Both hold: the mail IS the verification link, with fixed text saying someone asked to reset the password,
the address must be confirmed first, and to ask again afterwards. Verifying needs no session (HEL-1715), so a signed-out
user can do it; the verified state of `/verify-email` offers "Reset your password" to a signed-out visitor. It uses the
`verify_email` purpose and its existing limits (60 s, 5 per 24 h). Cost: two steps once. A reset token is never issued
to an unverified account and using one never touches `email_verified_at`. Order of tests: no password hash and a
`google_id` -> Google mail; password hash and unverified -> verification link; password hash -> reset link; neither ->
nothing.
### D3 Per-account limit that cannot lock the owner out
Reset links: 60 s between links and 3 per rolling **hour**. The window equals the link's lifetime, so an account at its
limit always has a live, unspent link sent within the last hour; a stranger who keeps asking cannot stop the owner from
recovering. A 5-per-day cap (verification's) would allow exactly that, so it is not reused. `IssueLimits` becomes
`(minGapSeconds, max, windowSeconds)`; verification keeps 60 s / 5 / 24 h (there too the window equals the lifetime).
For reset links only unconsumed tokens count, so the "always has a live link" property stays true after
a reset. A provider-rejected link is discarded and not counted. Google notice: 60 s and 5 per 24 h. It is counted by an
`email_link_tokens` row of purpose `reset_password` inserted already superseded, with the hash of a random value that is
thrown away: it can never be used and needs no new table or purpose. `issue` takes `carriesLink: Boolean`; the live-link
limit and the notice limit never mix since an account is one kind or the other. An over-limit request sends nothing and
answers `202` as always. The page says so in general terms.
### D4 Per-IP limit
`IpRateLimitConfig.passwordReset`: 10 per hour, `AUTH_PASSWORD_RESET_IP_LIMIT`, applied inside path and method before
the body. Confirm needs no own budget: the token has 256 bits, bcrypt runs only for a live token (D5), and the anonymous
per-address budget already covers it.
### D5 Using a link
`POST /api/auth/password-reset/confirm {token, password}`, public, body parsed by hand (as HEL-1715) so no error can
echo it:
1. Password rule (shared with sign-up) -> `400 {message}`; the token is not looked at.
2. Empty or over-long (128) token refused; then read-only classification by hash and purpose. Unknown, used or expired -> coded `400`, no bcrypt.
3. bcrypt cost 12, outside any transaction, wrapped in `scala.concurrent.blocking` (as `SqlConnectorDriver`).
4. `EmailLinkTokenRepository.consume(hash, ResetPassword)` re-checks under the `users` row lock, and in that
   transaction: update `password_hash` where the stored email still equals the token's and `password_hash IS NOT NULL`
   (0 rows -> INVALID); set `consumed_at` on every other unconsumed reset token of the
   user, superseded rows too (or D3's count breaks); delete all `user_sessions`; delete all
   `mfa_login_challenges`; revoke per D6; clear the lockout per D7. Codes: `RESET_LINK_EXPIRED` (also replaced), `RESET_LINK_USED`,
   `RESET_LINK_INVALID`. `200 {"status":"reset"}`, no cookie set: the user signs in, with TOTP if enrolled. `user_mfa`
   and backup codes are not written. Two uses at once: the row lock gives exactly one `200`; the other reads USED.

A sign-in already in flight must not survive. Today login reads the hash, compares, then inserts a session in separate
statements, so an old-password login could commit its session after the reset. The password path's session insert and
challenge insert become conditional: one transaction locks the user row `FOR SHARE` and inserts only if `password_hash`
still equals the hash that was verified; otherwise the attempt fails as a wrong password. `mfa/verify` deletes the
challenge and inserts the session in one transaction under the same lock, and answers the uniform `401` if the challenge
is gone. Lock order is `users` first everywhere. Google sign-in is not touched: it never used the password. After
commit: audit `auth.password_reset`, then the notice mail, not awaited; its failure is logged without the address and
changes nothing.

### D6 What a reset revokes (owner ruling 2026-12-16, replaces "they survive")
In D5's transaction, after the sessions are deleted: count the user's `mcp_refresh_families`, then delete all their `api_tokens`;
the V147 cascade removes the families.

| Credential | Stored in | What a reset does |
| --- | --- | --- |
| Sessions, pending MFA sign-ins, other reset links | `user_sessions`, `mfa_login_challenges`, `email_link_tokens` | ended (D5) |
| Personal access tokens, scoped (webhook) ones included | `api_tokens` | deleted |
| MCP connection: the token underneath, its refresh families | `api_tokens`, `mcp_refresh_families` | deleted (cascade) |
| MCP authorization code, access and refresh token | nowhere; helio-mcp seals the PAT in them | dead, since the PAT is gone |
| Google sign-in in progress | `oauth_states` (names no user) | kept: it never used the password |
| Email verification link | `email_link_tokens` | kept: it can only verify the address |
| Dashboard share links | `share_tokens` | kept: they show one dashboard and act for nobody |
| Access the user granted to other accounts | `resource_permissions` | kept: it is those accounts' access, not a credential of this user |
| Connector completion links (1 h by default, 24 h at most, single use) | `connector_completion_tokens` | kept: they only fill in one pending connector's secret and act for nobody (agreed 2026-12-16) |
| API keys and passwords of the user's sources | `connector_credentials` | kept: they sign Helio in elsewhere, not anyone in to Helio |

**Codes.** A code seals a PAT minted before the reset. Exchanged afterwards, a refresh-capable client gets `invalid_grant`
(family create answers `401`); a client without the refresh grant gets a token whose first `/mcp` call gets `401`.
**Caches.** The backend has none: every request looks up the hash. helio-mcp remembers for 5 minutes
(`HELIO_MCP_LIVENESS_TTL_SECONDS`, 300) that a token was accepted, so for that long a stale one can open `/mcp` and list tool
names; every tool call still carries the PAT to the backend and gets `401`. No helio-mcp change.
**Mint in flight.** `POST /api/tokens` authenticates, then inserts. Without a guard, a request that passed authentication before
the reset could commit its token after it. The insert becomes one transaction: user row `FOR SHARE`, the calling session still
exists (read `FOR KEY SHARE`, so a logout cannot slip in), insert, as three statements (one combined statement could check the session in a snapshot older than the lock wait);
otherwise `401` and no token. The route passes the session cookie's hash, since `AuthenticatedUser` does not carry it.
**Lock order** is user, then token, then family. Family create and rotate take the user row `FOR KEY SHARE` before anything else.
`DELETE /api/tokens/:id` takes no user lock, but goes token, then family by the same cascade, so it cannot deadlock with a reset
(deleting the families first would). Accepted: starting a run with a token
locks token, then user, and the cascade's `SET NULL` touches several `pipeline_runs` rows that the heartbeat, reaper and retention
also update. A rare deadlock is possible there; if the reset is the side aborted, it rolls back and its link still works.
**Failure.** Any failed delete rolls the whole reset back. A refused, expired or repeated link never reaches these statements.
**Audit.** The `auth.password_reset` row carries counts only: sessions, access tokens, and refresh families (an MCP client without the refresh
grant has no family and counts only as an access token), named accordingly.
**Telling the user.** On `/reset-password` before the submit, on the success page, and in the notice mail: access tokens and
connected apps stop working and have to be set up again; share links keep working.

### D7 Login lockout
The reset deletes the email's `login_attempts` row **only when the account has no enabled MFA**. Without MFA it opens
nothing: the link's holder already has the new password, and a stranger cannot spend a link. With MFA the same counter
bounds TOTP guesses, so clearing it would give someone who reads the mailbox 5 more guesses per reset; it stays, and
that user may wait up to 15 minutes. The check is in the same statement as the delete.

### D8 Availability
`GET /api/auth/password-reset/availability` -> `{"available": bool}`, from config only. `/login` shows the link, or
"Password reset is unavailable on this server" when the answer is `false`; `/forgot-password` shows a notice instead of
the form. A failed check shows the link and the form (the POST still answers honestly).

### D9 Pages (outside `PublicOnlyRoute`, usable signed in or out)
- `/forgot-password`: one email field. After `202`: "If that address has a Helio account, a
  message is on its way", check spam, the limit in plain words, "Try another address", back to sign in. `429`, `503`,
  network error each have their own message.
- `/reset-password#token=`: token captured and stripped from the address on load, as `VerifyEmailPage`; nothing is sent
  until submit. One new-password field like sign-up. States: ready, saving, done, refused (expired / used / invalid,
  each with "Request a new link"), missing token, failed (retry keeps the token and the typed password). Done: "Sign
  in", plus the D6 sentences. The session is re-checked first: signed out -> "Sign in"; still signed
  in (another account) -> "Continue to Helio".
- `no-referrer` as `/verify-email`, from HEL-1859's `tokenPages.json` list: one entry for `/reset-password`, one
  `firebase.json` block (`^/reset-password/?$`), the page's own meta through `useNoReferrer`, the service-worker denylist and
  the dev/preview shell from that same list. Both `/reset-password` and `/forgot-password` are in the CSP route pattern fixture
  (every route needs one); `/forgot-password` carries no token, so it is not in the token page list.
- Components, tokens and states follow `DESIGN.md` and the existing auth card; both themes, 375 px and 1280 px.

### D10 Shared code
The accepted/rejected/unknown send rules move out of `EmailVerificationService` into one class used by both services.
`PasswordResetService` is new. Message text is fixed plus `HELIO_APP_URL` links, no user-supplied text.
All mail of the request job goes through the same sender, whose log texts name no feature, address or branch, and the
shared send class logs one fixed text ("Applying the result of an emailed-link send failed") with the exception class only. The unverified variant keeps an
"ignore this if it was not you" line.

### D11 Password length
scala-bcrypt 4.3.0 throws above 71 CHARACTERS, with the password in its text (sign-up and login reach it today), and bcrypt itself ignores bytes past 72. New passwords (sign-up, reset): at most 71 UTF-8 BYTES, refused with a message.
Login: only a password over 71 CHARACTERS, which no account can hold, is a wrong password (`401`) without calling the
library. One within 71 characters but over 71 bytes may belong to an existing account and is checked as today.

### D12 Migration
V161 (next free; re-check before merge): explicit idempotent grants to `helio_privileged` for what the reset transaction
does on `users`, `user_sessions`, `mfa_login_challenges`, `user_mfa`, `login_attempts`, `api_tokens` and `mcp_refresh_families`. V38's default privileges
should already cover them, but a missing grant only shows in prod (HEL-974). No table or column changes, so no new RLS.
A spec runs the whole transaction as `helio_privileged` (no superuser).

### D13 Proof of timing (AC2)
A route spec holds every stage: a second connection takes `LOCK TABLE users IN ACCESS EXCLUSIVE MODE` (a row lock does
not stop a plain read), and in a second case the sender's promise never completes. Known, unverified, Google-only,
over-limit and unknown addresses must all answer `202` with equal body and headers while the job is stuck. Three
mutations, each recorded red: await the lookup only; await the issue only; await the send only.

## Risks / Trade-offs
- Up to 3 reset mails an hour to a targeted account -> bounded, and each IP gets 10 an hour; the alternative is a
  lockout from recovery.
- A lost background job (process stop) loses the mail -> the user asks again after 60 s.
- A reset breaks the user's own integrations (scripts, webhooks, MCP clients) -> owner ruling; said before the submit.
- Sign-up still reveals a registered address with `409` (existing behaviour, outside this ticket).
- Someone who reads the mailbox can take a non-MFA account: inherent to email reset; the notice and audit row record it.

## Migration Plan
Additive; either side can ship first (frontend first: the form's POST 404s and the page says so). Rollback is safe.

## Docs (added after the last merge from main, per the driver)
Endpoint lines: the three routes with codes and limits. Variable line: `AUTH_PASSWORD_RESET_IP_LIMIT` (10 per hour per
address; not a whole number >= 1 -> default with WARN). `RESEND_API_KEY`/`HELIO_EMAIL_FROM`/`HELIO_APP_URL` also gate
reset. Into `.claude/skills/helio-api-contract` and `helio-env-vars` if on main, else `CLAUDE.md`.

## Planner Notes
Self-approved: D2's two-step recovery, 3 per hour, 10 per hour per IP, D7, D11 (a defect on the code path this change
shares), the availability route.
