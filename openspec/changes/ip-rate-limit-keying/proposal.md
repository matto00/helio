## Why

Requests without a valid credential have no rate limit today: one machine can mass-register accounts, spray passwords across
many emails (HEL-499 locks per email, not per client), fill `oauth_states`, or flood public reads. A public release and
password reset (HEL-1716) both need a limit per client address.

## What Changes

- A trusted client-address resolver (option (b): hand-rolled from a written threat model, with Guava parsing the literals).
  It trusts exactly `RATE_LIMIT_TRUSTED_PROXY_HOPS` entries from the end of `X-Forwarded-For`, read from every header
  instance in raw form, and keys IPv6 by /64.
- The general `/api` limiter also counts requests with no valid credential, per client address (default 1200 per 60 s).
- Tighter per-address limits on sign-up, sign-in (password and MFA code) and Google sign-in start.
- A request whose address cannot be trusted is not limited (never a shared bucket) and is counted as a topology fault.
- A topology check logs, without addresses, whether the deployed proxy chain matches the configured count.
- A bounded in-memory store for address keys; no address is logged or written to the database.
- Deploy files set the hop count; the Google button shows the limit message instead of falling back on a 429.
- Docs: `CLAUDE.md` variables, `docs/deployment.md` check, `frontend/privacy.html`.

## Capabilities

### New Capabilities
- `client-ip-rate-limiting`: trusted client address, per-address limits, topology detection.

### Modified Capabilities
- `rate-limiting-directive`: unauthenticated and invalid-credential requests are now counted per address.
- `production-deployment-docs`: deploys set the hop count.
- `google-oauth-login`: the client shows a 429 instead of falling back.

## Non-goals

- Cloud Armor, a load balancer, CAPTCHA or proof of work. A distributed (Redis or database) limiter.
- Password reset (HEL-1716) and email verification (HEL-1715) endpoints.
- Changing the per-user/PAT limits or the email lockout.

## Impact

Backend `api/http`, `services/ratelimit`, auth routes, route wiring; small frontend auth change; infra/CD env vars. No migration.
