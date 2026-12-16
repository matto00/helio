## Context

`RateLimitDirective` (HEL-495) keys on session user or PAT id and passes everything else unlimited. Archived prior attempt:
`2026-08-25-core-rate-limiting-directive/`. Prod: the browser on Firebase Hosting calls the `run.app` URL directly.

**What Google documents (read 2026-12-15).** The Cloud Run pages (container contract, ingress, troubleshooting, Firebase's
Cloud Run page) say NOTHING about `X-Forwarded-For` on a direct `run.app` request. Only the load balancer is documented:
"The load balancer appends two IP addresses to the `X-Forwarded-For` header" and "Any values before them come from the client
and aren't verified by the load balancer." (https://docs.cloud.google.com/load-balancing/docs/https). Request logs are
"created automatically" (https://docs.cloud.google.com/run/docs/logging) and `httpRequest.remoteIp` is "The IP address (IPv4
or IPv6) of the client that issued the HTTP request." (https://docs.cloud.google.com/logging/docs/reference/v2/rest/v2/LogEntry).
So "direct Cloud Run appends exactly one entry, the client" is an ASSUMPTION here, never a fact: the service checks it (D5).

## Goals / Non-Goals

**Goals:** limit credential-less callers per real client; no spoofable key; no shared bucket; a wrong hop count visible in prod;
an API for HEL-1716. **Non-Goals:** see `proposal.md`. A botnet, or a holder of many IPv6 /48s, is not stopped by this.

## Decisions

### D1 Approach: (b), hand-rolled, with a vetted parser
- (a) rejected: no JVM library resolves a trusted hop for Pekko. Tomcat `RemoteIpValve` needs the servlet API and proxy address
  ranges (Google publishes none for this path); Jetty's customizer and Pekko's `extractClientIP` take the caller's first entry.
  The literal parsing IS delegated: Guava `InetAddresses.forString` (already on the classpath, no DNS). `InetAddress.getByName`
  is never called on header text.
- (c) rejected: HEL-499 does not stop many emails or mass sign-up from one client, sign-up is about to send mail to strangers
  (HEL-1715), and HEL-1716 needs this. Cloud Armor needs a load balancer (a new topology and a monthly cost).

### D2 Threat model
Attacker: any internet client; controls every byte of its request, any number of header lines, many source ports, and an IPv6
allocation up to a /48 (65,536 /64s, free from tunnel brokers); cannot change what Google appends after its bytes. Trusted: the last N entries. Failures to prevent and the rule for each:

| # | Threat | Rule | Test case (red against) |
|---|---|---|---|
| T1 | Caller sets leading entries, `X-Real-Ip`, `Remote-Address`, `Forwarded` | Only the Nth entry from the end counts; other headers never read | vary them, last constant: 200 then 429 (first-entry resolver) |
| T2 | Two header lines, caller's first | Join ALL instances in order, then index from the end | separate lines (first-instance resolver) |
| T3 | Caller entry is garbage: Pekko then delivers the whole line as `RawHeader`, so a typed lookup sees no proxy entry (a seventh defect, in the archived code) | Match by lower-case NAME and read the raw value, never the typed model | `garbage!!, real` over a REAL socket (typed-header resolver) |
| T4 | New port per connection | Strip `v4:port`, `[v6]:port`, `[v6]` | same host, two ports (value-keyed) |
| T5 | Rotating inside an IPv6 /64, or over the /64s of a /48 | Key IPv6 on the /64 AND on its /48 at 8x the limit, in ONE atomic step: an exhausted /64 refuses without charging the /48; else an exhausted /48 refuses without creating or charging the /64; else both are charged. IPv4-mapped v6 is its IPv4 | two hosts in one /64 (full-address key); two /64s stay apart; rotating /64s end at 8x (no /48 budget); one /64 sending over 8x leaves a second /64 of the /48 served (charging refusals) |
| T6 | Fewer entries than N | Unresolved, not limited, counted; the caller's entry is never used | N=2, one varying entry, and no header (clamping resolver) |
| T7 | Trusted entry empty, not a literal, with a `%` zone, a hostname, or not public (list below) | Unresolved, not limited, counted; split with limit -1 so a trailing empty entry stays an entry | one row per range and form, and `1.2.3.4,` must not give the caller's entry |
| T8 | Filling memory with keys | Bounded store (D4) | N+1 keys (unbounded map) |
| T9 | Valid credential bypasses sign-in limits | Sign-in limits always key on the address | valid cookie plus login flood |
| T10 | 429 punishes valid users | A request whose credential resolves never touches an address bucket; a lookup that FAILS (database error) is not limited either (HEL-1577 answers 503) | bucket exhausted, valid PAT and session pass; failing repo is 503 not 429 |

**Not public** (the JDK helpers miss several, so the ranges are explicit): `0/8, 10/8, 100.64/10, 127/8, 169.254/16, 172.16/12, 192.168/16, 224/4,
240/4, ::, ::1, fc00::/7, fe80::/10, ff00::/8`. `%` is rejected before parsing (Guava accepts it). Documentation ranges (`203.0.113.0/24`,
`2001:db8::/32`) count as public, for tests. NAT64 and 6to4 clients are keyed as the IPv6 address they show.

**Fail-open on purpose.** With the right N the last entries are Google's, so no caller can cause T6/T7; they mean OUR configuration is
wrong. A shared "unknown" bucket would then lock every visitor out, so such requests pass and D5 raises an ERROR. HEL-499 still holds.

### D3 Where the address comes from (`ClientIpSource.fromEnv(env)`)
- `RATE_LIMIT_TRUSTED_PROXY_HOPS` 1..5: forwarded mode, N hops.
- Unset or `0`, and NOT on Cloud Run (`K_SERVICE` absent): the TCP peer (`remote-address-attribute = on`). A peer that is not
  public, loopback included, or a missing attribute is unresolved without a fault: it is a local proxy or container gateway (Vite, e2e,
  Docker), not a client, and would be one shared bucket. Headers are ignored.
- On Cloud Run unset or `0`, any invalid value, or `off`: address limits are disabled. `off` is the operator's kill switch (one
  WARN at start); the others log an ERROR at start. The peer there is Google's, so it is never used as a key.

### D4 Store: in memory, per instance, bounded
A new `BoundedRateLimiter` (implements `RateLimiter`, injected `Clock`), one per policy, at most 20,000 keys. When full it drops
expired windows, then the oldest tenth, so a flood of keys costs amortised O(1) and cannot lock anyone out. Evicting one's own exhausted window needs 20,000
live keys of that policy; with the /48 budget one sign-up window admits at most 160 keys per /48, so that takes 125 /48s (accepted). A 60 s timer (started by the wiring, not by
traffic) also drops every expired window, so an address is held at most its window (1 h) plus a minute. `InMemoryRateLimiter` stays for
users and PATs. Enough for auth endpoints: the cap is 2 instances, so the real limit is at most 2x, plus a reset on deploy or
scale-to-zero. Guessing one account is still bounded globally by `login_attempts`. A DB table (V152 pattern) would add a privileged-pool write
per anonymous request (5 connections) and would store addresses at rest (an IPv4 hash is reversible). So no migration.

### D5 Detecting a wrong hop count (`ProxyTopologyMonitor`)
A caller can only ADD entries, so the real chain length is a floor no caller can go below. Every `/api` request in forwarded
mode, signed in or not, reports its chain length; no address is kept. A window closes on the first request after 10 min AND 20 requests.
Lines, all per instance:
- the FIRST request longer than N on an instance that has not yet seen one of exactly N: WARN at once (one padded request can cause it, so not an
  ERROR). So a short-lived instance behind a new load balancer logs too; one that has already seen a matching request waits for the window close.
- any request SHORTER than N: the count is too high (or Google sends none). ERROR at once, then at most once per 10 min.
- at least half the requests LONGER than N: a proxy was added (a load balancer adds two). ERROR at window close. Half, not all, because
  an old direct URL can stay open beside a new load balancer. A flood of padded requests can also cause it; the text says so.
- an unusable trusted entry (T7): ERROR, same throttle; that request never counts as a match.
- otherwise INFO `Client address topology confirmed`, at window close, and once on the first request of exactly N entries. A confirmed line never cancels
  an ERROR (a padded request can have exactly N entries while Google sends none); the runbook says so, and says to read the `longer` count.
Fields: configured, shortest, longest, requests, longer, unresolved by reason, distinct addresses limited. Never an address. Silence is therefore also a
signal. `docs/deployment.md` gets a post-deploy check that tests the KEY, not only the length: (1) look for the confirmed line and no ERROR; (2) from network A send
empty-body `POST /api/auth/register` until TEN IN A ROW answer 429, so that every instance (at most two) is exhausted (about 50-70 calls; no account is created, the limit
runs before the body); (3) ten more from A, each with a different forged `X-Forwarded-For`: ALL must be 429, else the key is the caller's; (4) ten from network B (a phone off
Wi-Fi): NONE may be 429, else the bucket is shared. On any failure set `off` (which also ends topology lines) and report. Step 2 uses up A's sign-up budget for an hour. Limits are NOT switched off automatically on a fault: an attacker could pad its own requests
on a quiet night to cause that. Known limit: a proxy that adds no entry at all is invisible to lengths; a 429 spike with
one distinct address is the hint, and each policy logs one WARN per window when it first refuses (policy name and counts only).

### D6 What is limited, and what a limited visitor sees
| Policy | Routes | Default | Variable |
|---|---|---|---|
| `anonymous` | every `/api` request with no resolving credential, `/api/auth/me` included | 1200 / 60 s | `ANON_IP_RATE_LIMIT_PER_WINDOW` (window: `RATE_LIMIT_WINDOW_SECONDS`) |
| `register` | `POST /api/auth/register` | 20 / 1 h | `AUTH_REGISTER_IP_LIMIT` |
| `sign_in` | `POST /api/auth/login`, `POST /api/auth/mfa/verify` (one shared budget) | 50 / 15 min | `AUTH_SIGN_IN_IP_LIMIT` |
| `google_start` | `POST /api/auth/google/start`, `GET /api/auth/google` | 100 / 15 min | `AUTH_GOOGLE_START_IP_LIMIT` |

- A missing value is the default; non-numeric or `< 1` is the default with a WARN (as `LoginThrottleConfig`).
- 1200 is a flood guard, not a quota: a large shared dashboard costs about 60 requests, so 20 colleagues behind one address fit in a
  minute. A signed-out page load costs one `/api/auth/me`. Signed-in users are never counted here.
- The check runs inside the matched path and method, before the body is read and before the email lockout. An MFA sign-in costs two units.
- `RATE_LIMIT_WINDOW_SECONDS` must not be raised above 60: the client's session check gives up after about 75 s of waiting (documented in `CLAUDE.md`).
- 429 always has `Retry-After` (already exposed by CORS) and the `ErrorResponse` body. Auth policies say e.g. `Too many sign-up
  attempts from your network. Try again in 12 minutes.`, which the forms already show. `/api/auth/me` limited: the client waits for
  `Retry-After` (at most 60 s) and retries (HEL-1577), never signing anyone out.
- The Google button today falls back to the top-level `GET /api/auth/google` on ANY failure; on a 429 that would show raw JSON. On a 429
  it now shows the message in the page's existing error slot and is usable again. An old cached bundle still sees the JSON body.
- Public share viewer: today every failure of the panel list reads "This link isn't available", which would be false for a 429. On a 429 it shows a
  temporary state ("Too many requests right now", wait a minute, a "Try again" button). It says nothing about the token: the refusal depends only on the
  address. Every other failure keeps the one denied state. A panel whose own rows are limited shows its existing "Failed to load data." (true, and unchanged).
- The connector completion page likewise says the link "is invalid or has expired" on a limited read; on a 429 it says to try again in a minute instead.
- `/api/auth/google/callback` has only the general limit: it does nothing without a live state bound to the browser.
- The draft-preview and test-hook exemptions still skip only the user/PAT bucket; a credential-less call there is counted.
- helio-mcp: each call carries a PAT, so valid PATs never touch its shared address. Dead PATs do; past 1200/min `/api/auth/me` answers 429,
  which `patCheck.ts` reads as "unknown" (asserted, unchanged).
- Residual: proving a credential invalid costs one indexed lookup before the address is counted. Skipping it would punish valid users behind the address.

### D7 API for HEL-1716
`ClientIpRateLimiter` (one per service, in `ApiRoutesCoreWiring`) has `limit(policy: IpLimitPolicy): Directive0`, usable in any route with no credential:
```scala
val passwordReset = IpLimitPolicy("password_reset", limit = 10, windowSeconds = 3600, "Too many password reset requests from your network.")
path("password-reset" / "request") { post { clientIpLimiter.limit(passwordReset) { entity(as[...]) { ... } } } }
```
Apply it inside path and method, before the body. The refusal depends only on the address, so it reveals nothing about an account. A limit per email
or account must come from HEL-1716's own table. If HEL-1715 is on main at merge, its public confirm and session-only send need no extra policy.

### D8 Deploy and privacy
`RATE_LIMIT_TRUSTED_PROXY_HOPS=1` in `cd-backend.yml` and `deploy-backend.sh`; a guard test fails if either loses it. Pekko logs a malformed header WITH its
value, so `ignore-illegal-header-for` gets `x-forwarded-for`. `privacy.html` says addresses are held in server memory for about an hour at most, for limits.

## Risks / Trade-offs

- If the assumption is wrong at first deploy: too few entries means no limiting plus an ERROR; more than one means visitors share a proxy's
  bucket (20 sign-ups an hour for everyone) plus a WARN on the first request and an ERROR at the first window close. The runbook check and `off` bound that time.
- One abusive person in an office can block password sign-in there for up to 15 min; people already signed in are unaffected.

## Planner Notes

Self-approved: option (b), the four default limits, /64 and 8x /48 keying, in-memory store, `off` switch. No new dependency (Guava becomes a direct one), no migration.
