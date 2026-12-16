## Context

See `ticket.md` for the owner rulings. Relevant current code: `AuthService.register` (free tier always, HEL-1852),
`GoogleSignInResolver` (refuses an unverified Google email, HEL-1856), `BetaAccessService` (the only `EmailSender`
consumer), `UserResponseAssembler` (the one builder of the wire user), `OAuthStateRepository`/`login_attempts` (deny-all RLS
tables written through `withSystemContext`), `ConnectorCompletionPage` (a token page: fragment token, stripped on load).

## Goals / Non-Goals

**Goals:** AC1-AC8; a token store HEL-1716 can reuse unchanged. **Non-Goals:** see `proposal.md`.

## Decisions

### D1 Data model (V160; re-check the number before merge)
- `users.email_verified_at TIMESTAMPTZ NULL`. Backfill `now()` only where `google_id IS NOT NULL`; password rows stay NULL.
  No tier is touched. `User.emailVerifiedAt: Option[Instant] = None` (the default is unverified, the safe side).
  A returning Google sign-in sets it when NULL and Google's verified email equals the stored one (an older revision serving during
  or after the migration inserts Google users without it). That repair sends no welcome email.
- `email_link_tokens(token_hash TEXT PK, user_id UUID NOT NULL REFERENCES users ON DELETE CASCADE, purpose TEXT NOT NULL
  CHECK (purpose IN ('verify_email','reset_password')), email TEXT NOT NULL, created_at, expires_at, consumed_at,
  superseded_at)` plus an index on `(user_id, purpose, created_at)`. ENABLE + FORCE RLS, deny-all policy, explicit GRANT to
  `helio_privileged`, exactly like V152. Both writers run before or without a user identity, so every access is
  `withSystemContext`. Register the table in `RlsPolicyGuardSpec`; prove in a NOBYPASSRLS session that the app role reads
  and writes nothing and that the privileged role can do every statement the repository runs, the `users` update included.

### D2 Tokens
- `EmailLinkPurpose` (sealed): `VerifyEmail` (24 h), `ResetPassword` (1 h). The lifetime belongs to the purpose. Only
  `VerifyEmail` has a caller; `ResetPassword` exists so the cross-purpose refusal is proven now.
- Raw token: 32 CSPRNG bytes, base64url. Stored as `TokenHashing.sha256Hex`. The raw value exists only in the email body and
  the confirm request body; no case class holding it has a default `toString`, and no log, audit row or exception carries it.
- `EmailLinkTokenRepository` (generic, purpose on every method), all times on the database clock:
  - Lock order everywhere: the `users` row first, then token rows (`consume` resolves the user from the hash, locks the user, then
    re-reads the token `FOR UPDATE`), so concurrent confirms of two links of one user cannot deadlock.
  - `issue(userId, purpose, hash, limits)`: one transaction that locks the `users` row `FOR UPDATE`, applies the limits
    (D4), inserts the row with the user's current email, prunes rows older than 30 days, and returns `Issued(email)` or
    `TooSoon(retryAfterSeconds)`.
  - `confirmSent(hash)`: supersedes that user's older live tokens of the purpose. `discard(hash)`: deletes a token whose email
    the provider rejected, so a rejection neither uses up the limit nor kills an earlier link that did arrive.
  - `consume(hash, purpose)(onConsumed: ConsumedToken => DBIO[A])`: one transaction: find by hash AND
    purpose, lock, classify as `Unknown | Used | Expired` (superseded counts as Expired), else set `consumed_at` and run the
    caller's action in the same transaction. HEL-1716 passes its password change here.
- Two concurrent confirms: the row lock lets exactly one win; the other reads `Used`.

### D3 Verifying
- `EmailVerificationService.confirm(raw)`: consume with an action that runs `UPDATE users SET email_verified_at = now() WHERE
  id = token.user_id AND lower(email) = lower(token.email) AND email_verified_at IS NULL`, and consumes every other live
  verify token of the user. The token names its account; the request carries nothing else, so no other account can be touched.
  Zero rows because the stored email differs is refused as invalid; zero rows because it is already verified is `Used`.
- The tier is never read or written here (AC3).

### D4 Sending and limits
- `register`: after the session is created, issue a token (awaited, so the response state is right) and start the send
  without awaiting it. Any issue or send failure is logged without the token and never fails sign-up.
- `POST /api/auth/email-verification/send` (no body, authenticated): the session user's own stored address only. A PAT caller
  is `403` via the same session-only rule MFA uses. Verified -> `409 ALREADY_VERIFIED`; unavailable -> `503`; over the limit ->
  `429` with `Retry-After` and the wait in the message; else the send runs under a 12 s deadline (below Pekko's 20 s request
  timeout, whose generic `503` would falsely read as "cannot send email").
- `EmailSender` failures become typed: `Rejected` (the provider answered with an error status) or `Unknown` (transport failure, timeout).
  Accepted -> `204`, older links superseded. Rejected -> `502`, token discarded, not counted. Unknown or deadline -> `502` saying the
  email may still arrive; the token stays live and counted, and older links stay live. Sign-up's background send follows the same rules.
  A result that arrives after the deadline is still applied: late acceptance supersedes older links, a late rejection discards the token.
- Mail bodies hold only fixed text and links built from `HELIO_APP_URL`: no display name or any other user-supplied text, since anyone
  can sign up with a stranger's address. (`BetaAccessService.requestBody` includes the display name; do not copy that.)
- Limits, per user and purpose, in the database so they hold across instances and restarts: 60 s between links and 5 per
  rolling 24 h (sign-up's own link counts). The daily cap stops a sign-up with someone else's address from flooding it.
- `EmailLinkDelivery` = `EmailSender` + app origin. It exists only when `RESEND_API_KEY`, `HELIO_EMAIL_FROM` AND
  `HELIO_APP_URL` are all usable; otherwise verification mail is "unavailable". The beta request keeps needing only the first two.

### D5 Links
- `HELIO_APP_URL`: absolute `https` origin (`http` allowed only for localhost), no path, query, fragment or user info; invalid ->
  unavailable plus one WARN naming the variable. Nothing is derived from a request. No default, so a missing value can never
  produce a localhost link. No existing variable fits: `CORS_ALLOWED_ORIGINS` is a list and `GOOGLE_REDIRECT_URI` is a
  registered callback. `cd-backend.yml` gets the literal `HELIO_APP_URL=https://helioapp.dev` in `--update-env-vars`;
  `deploy-backend.sh` takes it from the environment with the same default `deploy-mcp.sh` already uses. No owner action.
- Verify link: `<origin>/verify-email#token=<raw>`. The fragment is never sent to a host. The page strips it on load, as
  `ConnectorCompletionPage` does, and never stores it.
- A GET changes nothing. The page shows a "Verify email" button that POSTs `{token}`; it does not submit on load, because some
  scanners run scripts. `Referrer-Policy: no-referrer` is sent for `/verify-email` by `firebase.json` and by the dev/preview
  shell plugin. That is not enough alone: `app.html` has a `<meta name="referrer" content="strict-origin">` (HEL-1010) that overrides the
  header, and the service worker answers navigations with a precached `app.html`. So `/verify-email` (query-tolerant) joins
  `navigateFallbackDenylist` in `pwaConfig.ts` (as `/connect/` did, HEL-1709), and the page sets the meta to `no-referrer` while shown and
  restores it on leaving. Proof is behavioural: a same-origin request from the rendered page carries no `Referer`.

### D6 Confirm contract
`POST /api/auth/email-verification/confirm` is public, so a link works on another device. `200 {"status":"verified"}`; refusals
are `400` with `{message, code}`: `VERIFICATION_LINK_EXPIRED`, `VERIFICATION_LINK_USED`, `VERIFICATION_LINK_INVALID`. A caller
without the 256-bit token only ever sees INVALID, and no body names an address or account.

### D7 User payload
`UserResponse.emailVerification: Option[String]`, filled by `UserResponseAssembler` on every user response: `verified`,
`unavailable` (email cannot be sent; wins even when a live token exists), `link_pending` (a live token exists), `no_link`. A verified user costs no extra query. The
client treats an absent value (older backend) as "show nothing". The assembler's new collaborator is required at each of its
production construction sites, so no route can omit the field.

### D8 Welcome email
Sent after commit when an address first becomes verified: by the confirm that flipped `email_verified_at`, or by the creation of
a Google account (`wasCreated`). At most one, best effort, not retried. Existing Google accounts get none (no bulk mail).
Plain text, with a link to `<origin>/home`. Nothing else mails an unverified user.

### D9 Beta gate
`BetaAccessService.requestAccess` and `redeem` check, after the existing tier check, that the caller is verified; otherwise
`BetaAccessError.EmailUnverified` -> `403 {message, code: "EMAIL_UNVERIFIED"}` with no email, cooldown or code consumed.
Settings replaces the two controls with a line saying why and the same send action; the landing button gets its own message.

### D10 Frontend
- `features/auth/emailVerification/`: `EmailVerificationBanner`, `VerifyEmailPage`, a `useSendVerificationLink` hook shared by
  banner, page and Settings, and the service. `refreshCurrentUser` re-reads `/api/auth/me` and, on failure, changes nothing. It is
  a separate thunk: HEL-1577 is changing `rehydrateAuth`.
- The banner is its own row of the app shell under the command bar, never an overlay; the document still never scrolls
  (HEL-1585). Follow DESIGN.md tokens and reuse an existing notice pattern if one fits. It can be dismissed until the next load,
  since a user who mistyped the address, or a server without email, has no way to clear it. Not shown on public pages.
- Copy by state. `link_pending`: check `<email>` for the link, action "Send a new link". `no_link`: action "Send link".
  `unavailable`: the address is unverified and this server can't send email right now, no button. Never claim delivery.
- The page: ready, verifying, verified ("Open Helio" or "Sign in"), expired, already used, invalid, missing token, network error
  (retry keeps the token). Expired/used/invalid offer "Send a new link" to a signed-in unverified user, "Open Helio" to a
  verified one and "Sign in" to a signed-out one; with `unavailable` they show the banner's honest statement, no button. If signed in, success refreshes the current user.

### D11 Tests and e2e
- `emailSenderOpt` moves from `ApiRoutesServiceWiring` to the core wiring, before `authService`, to avoid a null at initialization.
- No real email: unit and route specs use a recording fake sender, injected into `ApiRoutes`. The forked test JVM gets no Resend
  key from `.env` (`DevEnv`), and local/CI/e2e backends have no `HELIO_APP_URL`, so verification mail is off even with a key.
  `scripts/e2e-backend.sh` also blanks `HELIO_APP_URL`, so a later local `.env` value cannot turn real sends on.
- The shared e2e `registerUser` helper marks its user verified through `db.cjs` (anchored) unless a spec opts out, so the banner
  does not shift the layouts other specs measure. Specs that register by hand are moved to the helper only where they need it.
- Page states run against the real backend with seeded token hashes; send outcomes use route mocks from the seam fixtures.

## Risks / Trade-offs

- A mistyped address cannot be corrected (no change-address feature); the account keeps working but cannot get beta.
- Someone can sign up with a victim's address and the victim can verify it. The mail says to ignore it if they did not sign up,
  and verification needs an explicit button. Requiring a sign-in first would break opening the link on another device.
- The caps bound mail per account, not the number of accounts: sign-up now mails strangers, and it is unthrottled until HEL-837 (next).
- Flyway runs without `outOfOrder`: a V159 (HEL-2043) deployed after V160 fails at startup. Check order, not only uniqueness, before merge.
- A process stop between the response and the send loses that mail; the user can ask again after 60 s.
- Without a working sender, password users on that server cannot reach beta. That is the ruling, stated in the banner.

## Migration Plan

Additive migration. Backend first or frontend first are both safe (D7). Rollback: the older backend ignores the new column/table.

## Planner Notes

Self-approved: the 60 s / 5 per day limits, superseding on accepted send, banner dismissal, distinct refusal codes, the
`HELIO_APP_URL` variable, and the welcome email for a new Google account (the literal reading of AC4).
