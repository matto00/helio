## Standing Constraints

- [C1] Every matrix row (design D2) is red against a deliberately broken implementation, with the raw runner output committed as .txt, and red again under a named mutation after the fix.
- [C2] No client address in any log line, database row, or set that outlives its limit window plus one minute; the monitor keeps counts only (count a key's first refusal in the limiter).
- [C3] The driver brief .concertino/scratch/driver/prompts/p837.txt (main checkout) binds every sub-agent; re-read it after a compaction.

## 1. Red first

- [x] 1.1 Write the resolver matrix (D2 T1-T7), limiter, directive, monitor and route specs against stubs that hold the archived (prior-attempt) behaviour; run, save the raw output as `evidence/red-*.txt`, commit
- [x] 1.2 Real-socket spec (bound server, raw TCP bytes) for T1, T2, T3 and T4; red against the typed-header resolver

## 2. Backend

- [x] 2.1 `ClientIpSource` / `ClientIpResolver` (D3, T1-T7) in `services/ratelimit` or `api/http`, Guava as a direct dependency
- [x] 2.2 `BoundedRateLimiter` with an injected `Clock` (D4, T8), the atomic /64 + /48 step (T5; one request can insert two keys, so reserve two), eviction of expired plus oldest tenth in one pass, and the 60 s sweep on the actor system's scheduler
- [x] 2.3 `ProxyTopologyMonitor` (D5): immediate, window and confirmed lines (clean = no shorter chain, no unusable entry, under half longer), throttled, no addresses
- [x] 2.4 `IpLimitPolicy`, `IpRateLimitConfig.fromEnv` (D6 variables) and `ClientIpRateLimiter.limit` (D7), one WARN per window on first refusal
- [x] 2.5 `RateLimitDirective`: general wrap hands credential-less requests to the `anonymous` policy; a failed lookup is not limited; exemptions per D6; update scaladoc (also the stale `max-instances=3` in `RateLimiter`)
- [x] 2.6 Apply `register`, `sign_in`, `google_start` in the auth, MFA and OAuth routes; wire through `ApiRoutesCoreWiring`
- [x] 2.7 `application.conf`: `remote-address-attribute = on`, `ignore-illegal-header-for` for `x-forwarded-for`
- [x] 2.8 Set the hop count in `cd-backend.yml` and `deploy-backend.sh`; guard test over both files

## 3. Frontend

- [x] 3.1 Google button: a 429 shows the message and re-enables (login and register pages); any other failure still falls back
- [x] 3.2 Public share viewer: a 429 on the panel list shows the temporary state with "Try again"; split the page file only if it passes ~400 lines
- [x] 3.3 Connector completion page: a 429 on read or submit says to try again shortly
- [x] 3.4 `privacy.html`: addresses held briefly in memory for limits

## 4. Docs

- [x] 4.1 `CLAUDE.md`: new variables, the changed `RATE_LIMIT_REQUESTS_PER_WINDOW` and `AUTH_LOGIN_MAX_FAILURES` rows, auth endpoints; fix `docs/live-draft-preview.md` line on unthrottled requests
- [x] 4.2 `docs/deployment.md`: the four-step post-deploy key check (D5; step 2 fails past 100 calls, one IP family with `curl -4`, public forged values, repeat step 3 once before `off`), what each log line means, when the count changes (load balancer), the `off` switch
- [x] 4.3 `rate-limiting-directive` spec Purpose: it no longer defers address keying (edit the canonical spec directly; a delta cannot)

## 5. Tests

- [x] 5.1 Every D2 row green, and red again under a named mutation each; record the mutation table in `evidence/mutations.txt`
- [x] 5.2 Monitor: too low, too high, mixed, few padded, non-public entry, start confirmation, throttle, and no address in any captured log line
- [x] 5.3 Real tree (`ApiRoutes`): four policies, valid PAT and session behind an exhausted address, failing lookup is 503, `Retry-After` and CORS exposure, preflight not counted
- [x] 5.4 Jest: share viewer 429 then success, completion page 429, and 404/500/network unchanged; 429 on start, other failures unchanged; existing sign-up and sign-in forms show the 429 message
- [x] 5.5 Local run with the peer source: normal sign-in through the dev server is not limited (loopback)
- [x] 5.6 `sbt testFull` in shards, jest, lint, typecheck, format, schema and openspec checks; e2e auth specs

## 6. Cycle 2 (evaluation-1.md)

- [x] 6.1 `docs/deployment.md` post-deploy check is the D5 four-step key check; the one-entry behaviour is stated as an assumption (CR 1, 2)
- [x] 6.2 `CLAUDE.md` `RATE_LIMIT_WINDOW_SECONDS`: also the `anonymous` window, must not exceed 60 (CR 3)
- [x] 6.3 `BoundedRateLimiter` /48 budget in `Long`, with an `Int.MaxValue` spec red first (`evidence/red-cr4-overflow.txt`) (CR 4)
- [x] 6.4 Tree spec pins the monitor wiring and the refusal WARN, red with each removed (`evidence/mutation-cr5-*.txt`) (CR 5)
- [x] 6.5 Raw mutation output for T1, T2, T3, T4, T5, T6, T7, T8, T9, T10 and peer mode (`evidence/mutation-*.txt`); shard note corrected (CR 6)
- [x] 6.6 `privacy.html` "about an hour"; share viewer busy copy "Wait a minute, then try again." (CR 7)
- [x] 6.7 Suggestions: comments on the route-class defaults corrected (the defaults stay: 25+ OAuth fixtures construct them), Google error `role="alert"` and cleared on form submit, deploy guard matches the value's end
