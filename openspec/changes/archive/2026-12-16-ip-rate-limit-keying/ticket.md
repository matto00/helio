# HEL-837: IP-based rate-limit keying: trusted client-IP extraction behind Cloud Run's proxy

## Description

HEL-495 shipped per-user and per-PAT limits only. Requests with no valid credential are not limited at all. The IP path
was split out after the final gate refuted it three times with six real defects, all in the IP path: Pekko's
`extractClientIP` trusts caller-set headers; `RemoteAddress.value` keys per connection (`host:port`); the `hops >= 1` test
passed against the bug; `infra/deploy-backend.sh` never set the hop count; only the first `X-Forwarded-For` header instance
was read; the fallback tests could not tell right from wrong. The prior code is NOT on main; it is preserved in
`openspec/changes/archive/2026-08-25-core-rate-limiting-directive/ip-keying-followup-for-hel837.md`.

Decide first, in writing: (a) a vetted library, (b) hand-rolled from a threat model and a test matrix derived from it, or
(c) no IP limiting, with the exposure documented. A hop count of 1 is right only for fully managed Cloud Run with nothing in
front. Adding a load balancer, CDN or Cloud Armor makes it silently wrong. That failure must be detectable in production.

## Acceptance criteria

- [ ] The approach decision (a/b/c) is made and justified in writing
- [ ] If IP limiting ships: a written threat model, and a test matrix derived from it, each case red-verified against a
      deliberately broken implementation
- [ ] Multiple XFF header instances, comma-joined lists, and IPv6-with-port are all covered
- [ ] A wrong `trustedProxyHops` for the deployed topology is detectable, not only documented
- [ ] If IP limiting does not ship, the exposure is documented and the unauthenticated surface enumerated

## Additional requirements from the driver brief

- Verify Cloud Run's `X-Forwarded-For` behaviour from current Google documentation, quoted with its URL. No prod test, no gcloud.
- IP keying must not throttle helio-mcp's shared egress address for all its users; a 429 stays "unknown" to helio-mcp.
- `GET /api/auth/me` is retried by the web client on a 429: say which routes are covered and what a limited visitor sees.
- Every 429 carries `Retry-After`.
- State the behaviour of each malformed case; never a shared "unknown" bucket.
- Say whether the in-memory limiter (2 instances) is enough for auth endpoints, or a DB table is needed.
- Leave an API that HEL-1716 (password reset) can call, with the how-to in design.md.
- Do not log raw client IPs; keep `frontend/privacy.html` true.
- infra/ and .github/ changes are configuration only; nothing is deployed. Report variables the owner must know.
