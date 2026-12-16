## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD b564d151748dfc544a2d449204c9c8ce9a9fe021 (planning artifacts untracked). Read-only: nothing was run, no test or
server started.

### What I verified (with evidence)
- Rulings 1-4 and AC1-AC8 each map to a design decision, a spec requirement and a task. No ruling is contradicted.
- Owner tier: `AuthService.register` uses `UserTier.Free` always; verification never touches tier (D3). Task 3.5 proves it.
- Token design: 256-bit, hashed, purpose in the lookup predicate, account named only by the token, fragment link, POST only. Sound.
- Enumeration: `send` takes no address; `confirm` gives USED/EXPIRED only to a holder of a real token. Nothing new is revealed.
- Grants: V38 grants `helio_privileged` full DML on existing tables, `users` included, so `SELECT .. FOR UPDATE` and the update work.
- Real-email risk: `DevEnv.testEnv` forwards only the two connector keys to forked tests, and delivery also needs `HELIO_APP_URL`.
- `UserResponse.fromDomain` has one caller (the assembler); the assembler has four construction sites. D7's claim holds.
- Deploy: `--update-env-vars` is additive and the origin has no space, so the literal is safe. `deploy-mcp.sh` already uses that default.
- `frontend/app.html`, `pwaConfig.ts`, `firebase.json`, `shellRoutingPlugin.ts`, `UserRepository`, `GoogleSignInResolver`,
  `HttpResendEmailSender`, `ApiRoutes*Wiring`, `e2e/support/auth.ts`: read; findings below.

### Verdict: REFUTE

### Change Requests
1. **`Referrer-Policy: no-referrer` would not take effect (D5, tasks 2.3/2.4).** Two independent reasons:
   - `frontend/app.html` line 6 has `<meta name="referrer" content="strict-origin" />` (HEL-1010). A referrer meta replaces the policy
     delivered by the header, so the page ends up `strict-origin`. A test of `firebase.json` and the plugin would pass anyway.
   - The service worker answers `/verify-email` with precached `/app.html`, which lacks the header: `navigateFallbackDenylist`
     (`pwaConfig.ts`) does not exclude it. HEL-1709 excluded `/connect/` for this reason.
   Required: add `/verify-email` (query-tolerant) to the denylist with a `pwaConfig.test.ts` case; make the document's effective policy
   `no-referrer` while the page is shown (for example, set the existing meta's content and restore it on leaving); and prove it by
   the behaviour of the rendered page (no `Referer` on an outgoing same-origin request), not only by config tests.
   The fragment is never in a Referer, so this is an unmet stated requirement, not a token leak.

2. **Google accounts created by an older backend stay unverified forever (D1, Migration Plan).** V160 runs when the new revision
   starts, while the old one still serves; a rollback has the same effect for longer. The old `insertGoogleUser` leaves
   `email_verified_at` NULL after the one-time backfill, and nothing repairs it, which breaks "Google accounts count as verified"
   (AC7) and puts a beta gate and banner on them. Required: a returning Google sign-in sets `email_verified_at` when NULL and the
   verified profile email equals the stored email (normalized), and sends no welcome email. Add a test and the spec scenario.

3. **The wait on the email provider in `POST .../send` is unbounded relative to the request timeout (D4).** `HttpResendEmailSender`
   allows 10 s to connect, 60 s idle and 30 s to read the body; Pekko's request timeout is the 20 s default. A slow provider therefore
   gives the client Pekko's generic `503`, which the contract defines as "this server cannot send email": a false statement. Later
   the sender's `Left` discards the token, although the provider may have accepted the mail, so a delivered link reads INVALID and
   the send does not count against the limit. Required: state a send deadline below 20 s, the status it returns (`502`), and the
   rule for an ambiguous outcome. Recommended: discard only on an explicit provider rejection; on timeout or transport failure keep
   the token live and counted. Align the "failed send" wording in the spec and add a test with a sender that never answers.

4. **Mail bodies must not carry user-supplied text (D4, D8).** Anyone can register a victim's address with any `displayName`; putting
   that name in the mail would let an attacker send chosen text or links to a stranger from Helio's sender. The existing
   `BetaAccessService.requestBody` does include `displayName`, so it is the likely model to copy. Required: state in design and spec that
   the verification and welcome mails contain only fixed text and links built from `HELIO_APP_URL`, and test with a hostile display name.

### Non-blocking notes
- **Lock order (D2/D3).** `issue` locks `users`, then tokens; `consume` locks a token, then `users`, then the user's other tokens. Two
  concurrent confirms of two different live tokens of one user can deadlock (one gets a 500). Resolve the user from the hash,
  lock the `users` row first, then the token. HEL-1716 inherits this order, so it is worth fixing now.
- **Wiring order.** `emailSenderOpt` lives in `ApiRoutesServiceWiring`, while `authService`, `mfaServiceOpt` and `userResponses` are vals in
  `ApiRoutesCoreWiring`. Move the sender into the core wiring (or a trait before it); a plain reference risks null at initialization.
- **Malformed confirm body.** spray-json parse errors can quote the input. Include a malformed body holding a token in task 3.6's log
  sink guard, and check that the error response does not echo it.
- **`unavailable` precedence (D7).** Say that it wins over `link_pending` when sending is off but a live token exists.
- **Mass sign-up.** The per-user cap bounds mail to one address, not the number of addresses; registration is unthrottled until HEL-837.
  Add it to Risks, since sign-up now sends mail to strangers.
- **Migration number.** Flyway runs without `outOfOrder`, so a V159 merged and deployed after V160 would fail validation at startup. If
  HEL-2043 has not merged when this does, coordinate the order, not just uniqueness.
- **e2e backend.** Have `scripts/e2e-backend.sh` blank `HELIO_APP_URL` (shell wins over `.env`), so a future local `.env` value cannot turn on real
  sends to throwaway addresses.
