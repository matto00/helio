## Standing Constraints

- [C1] Never open, grep, source or print any .env file or scripts/concertino/.concertino.env; no env-dumping commands; no recursive search over scripts/, infra/, backend/ root, frontend/ root or the repo root.
- [C2] Red first: commit the raw red output (.txt) before the implementation; every guard has a named mutation that turns it red.
- [C3] Never send a real email; example addresses only.

## 1. Backend

- [x] 1.1 Red specs for D1, D2, D5 and D11 committed with raw output; verify they fail for the stated reason
- [x] 1.2 V161 grants migration (re-check the number); verify with a spec that runs the whole reset as `helio_privileged`
- [x] 1.3 Shared password rule incl. the 71-byte limit for sign-up and reset; login refuses only over 71 characters (D11); verify with route specs, a log capture, and a 40-character 80-byte password that still signs in (mutation: byte rule at login)
- [x] 1.4 `IssueLimits` with a window, `carriesLink`, unconsumed-only count (D3); verify verification limits unchanged and the new ones in repository specs
- [x] 1.5 Move the send-outcome rules into one shared class (D10); verify the HEL-1715 specs pass unedited apart from construction
- [x] 1.6 Reset messages, `PasswordResetService.request` (D1, D2) and the unverified variant of the verification mail; verify the account matrix spec
- [x] 1.7 Reset transaction (D5, D7) with `deleteAllSessions`/challenge deletes as composable actions; verify atomicity and both lockout cases
- [x] 1.8 Guard the password session insert, the challenge insert and `mfa/verify` against a reset in between (D5); verify with deterministic interleaving specs
- [x] 1.9 Notice mail and audit rows after commit; verify a refused and a hanging notice leave `200`
- [x] 1.10 Routes, protocols, `IpRateLimitConfig.passwordReset`, wiring, `EmailProvider`/`AppOrigin` WARN texts; verify in an API tree spec incl. CSRF header and 429
- [x] 1.11 Schemas, shared fixtures, schema-drift entries; verify `npm run check:schemas` (or its current name)

## 2. Frontend

- [x] 2.1 Reset service module with typed outcomes; verify with the shared fixtures
- [x] 2.2 `/forgot-password` page and the sign-in page link with the availability states (D8, D9); verify with component tests
- [x] 2.3 `/reset-password` page with every state, session re-check after success; verify with component tests
- [x] 2.4 `no-referrer` delivery for `/reset-password` in all four places, following HEL-1859's list if merged; verify with the header and denylist tests
- [x] 2.5 `/verify-email` offers the reset to a signed-out verified visitor; verify with a component test

## 3. Tests

- [x] 3.1 Timing proof D13 (table lock and hanging sender) with its three mutations recorded red; equal status, body and headers for all five cases
- [x] 3.2 Concurrency: two uses of one link, login in flight, MFA verify in flight, each red without its guard
- [x] 3.3 Cross-purpose refusal both ways, and no token, password or address in captured logs
- [x] 3.4 Seam: the same shared fixtures asserted by the server spec and the client test
- [x] 3.5 e2e: reset through the real backend with a seeded token hash, two sessions signed out, MFA still asked, refused states, no `Referer`, both themes at 375 and 1280 px
- [x] 3.6a Blank password refused at reset; request specs wait for their background jobs (final gate round 1)
- [x] 3.7 Audit race and `awaitIdle` (evaluation-3 CR 1 and 2); verify with a delayed audit write, red then green
- [x] 3.8 Revocation (D6): red specs first for AC7 and the in-flight create, then repositories, guard, lock order (incl. a token revoke interleaved with a reset, red with families deleted first), V161 grants, audit counts
- [x] 3.9 Revocation copy on the reset page (before submit and after success) and in the notice mail; verify with jest and the mail spec
- [x] 3.10 e2e: a real access token works before the reset and gets `401` after it; another user's token still works
- [x] 3.11 MCP: a helio-mcp test that a code and a refresh token over a deleted PAT give no access (existing tests may already prove it)
- [x] 3.12 Docs that say tokens survive, skill files, READMEs, privacy page
- [x] 3.6 Full gates: backend shards, frontend jest, lint, typecheck, format, schema, openspec, scala quality; every touched file under 400 lines

## 4. Docs (after the last merge from main)

- [x] 4.1 Endpoint and variable lines (design "Docs"), `docs/`, auth READMEs, `privacy.html` (Resend now also sends account emails); verify by reading the rendered page
