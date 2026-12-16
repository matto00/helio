## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed head: `fa000b62a6da1fd14708cb4d40b9a20d306250e2`, base `5743ea184` (origin/main, nothing newer).

### What I verified (with evidence)

All probes are my own: a throwaway ScalaTest spec (removed; `git status` clean apart from reports), a raw-header Node client
against the live backend on 9176 (lane DB), and a headless Chromium run against 6269 with a set `X-Forwarded-For`.

**Driver point 1, header lines joined in order, empty entries kept: holds.** 25 raw header shapes over a real socket: two and three
lines (mixed-case names), `1.2.3.4,`, `1.2.3.4,,`, `,`, an empty line, a malformed middle line. Example: lines `5.6.7.8`, `x!!`,
`1.2.3.4` give length 3 and key `1.2.3.4`; `1.2.3.4,` gives length 2 and `empty`, not the caller's entry. Pekko did not collapse
empty entries. Live: 30 requests with a forged entry on its own line, comma-joined, or with a junk line between were all 429.

**Driver point 2, too few entries is unresolved: holds.** N=2 with one entry: `too_short`. Live with N=2: 100 of 100 unlimited
(401) plus the ERROR `shorter than`; with N=1 and no header, 25 of 25 unlimited.

**Driver point 3, Peer mode never reads the header: holds.** The resolver and `ClientIpLimits` were given a header `Seq` that throws on any access; nothing
threw. Live with the count unset: 60 sign-ups and 1,400 anonymous requests with one constant public `X-Forwarded-For`, no 429.

**Driver point 4, store: holds.** 120,000 random operations (40 seeds, clock steps, sweeps, /64 plus /48) matched a naive reference
model exactly, and `Retry-After` was never short nor more than 1 s long. Flood of 200,000 IPv4 and 60,000 IPv6 addresses: the most
keys seen was 19,951 (cap 20,000); after the window a sweep leaves 0. Four threads on one key admitted exactly the limit. Live: a
refused address was served again right after its `Retry-After`.

**Red stub gone.** `forwardedLines` reads every line by name (no `.take(1)`, no typed header), the resolver has no first-entry path,
the store is a bounded `LinkedHashMap` with expiry, the sweep and monitor have bodies. Compared file by file with `dedc4a40b`.

| Criterion | Evidence |
|---|---|
| Approach a/b/c decided in writing | design.md D1: (b), with reasons against (a) and (c) |
| Threat model, matrix, each row red | design.md D2; `evidence/red-*.txt` (raw runner output), `mutation-*.txt`; specs green now |
| Multiple lines, comma lists, IPv6 with port | probe and `ClientIpRealSocketSpec` |
| Wrong count detectable | live ERROR for N too high; ERROR at start with `K_SERVICE` and no count; the key check below |
| C1 to C3 | C2: 0 documentation-range addresses in the backend log and in a full data dump of the lane DB; `user_sessions.ip_address` stays null |

**Limits over real HTTP (defaults).** Sign-up 20 then 429; another address unaffected; sign-in 50 over 52 different emails, MFA code
step shares it; Google start 100 over both routes; IPv6 rotating /64s stopped at exactly 160 (8x); port and `X-Real-Ip`,
`Remote-Address`, `Forwarded` changes do not help. Anonymous: 1,205 requests gave 1,200 x 401 and 5 x 429. Every 429 I read had
`Retry-After` and the JSON message.

**Authenticated path.** From an exhausted address: valid session 8 of 8 `200`, valid PAT 8 of 8 `200`; a dead session or PAT 429.
With `user_sessions` renamed away for a moment: 503 three times, not 429. `/health` unaffected.

**The documented key check separates the failure modes** (run as written, one instance):

| Topology | Step 2 | Step 3 | Step 4 |
|---|---|---|---|
| N correct | 20 x 401, 10 x 429 | 10 x 429 | 10 x 401: pass |
| N too high | 100 x 401: fails | 10 x 401: fails | |
| N too low (load balancer added) | reaches 429 | 429 | 10 x 429: fails |
| No header from the proxy | never 429: fails | | |

That Cloud Run appends exactly one entry stays an assumption. The docs say so, and nothing here can prove it; the owner must run the check after the deploy.

**UI (light and dark, 1280 and 390 px, real 429s).** Share viewer: temporary state, "Try again" refused, then loads the board after
the window. Connector completion, Google button (message shown, button enabled, no navigation), sign-in and sign-up forms: correct
text, shared components and tokens, no page errors. Screenshots persisted under `.concertino/runs/HEL-837/evidence/` (share-dark-1280, login-google-light-1280, verify-light-1280).

**Gates re-run:** sbt ratelimit, ClientIp, RateLimit and auth route specs: 37 suites, 323 passed, 0 failed. Jest: 19 suites, 94 passed. Typecheck and
check:openspec clean. The full suites are the evaluator's and executor's runs; I did not repeat them.

One unstable reading: a first `page.goto` timed out once at 30 s. A repeat of the same script passed twice. The cause was not
established; the page loads Google Fonts from the network, which is the likely one.

### Verdict: CONFIRM

### Non-blocking notes
1. `VerifyEmailPage` on a 429 says "Could not reach the server. Check your connection and try again."
   (`emailVerificationService.ts`, `CONFIRM_FALLBACK`). This is untrue for a limited visitor. "Try again" works, it needs more than 1,200
   requests a minute from one address, and 5xx answers already read the same. It is the one public page the 429 copy work missed
   (HEL-1715 was merged in later). A one-line fix if the branch is touched again.
2. `BoundedRateLimiter`'s comment claims amortised O(1). That holds in a flood (2.5 us IPv4, 11 us IPv6 per request), but when keys arrive just as fast as they expire
   at the cap (about 333 new addresses a second), each insert scans the whole store: 97 us on average. Harmless at that rate; only the comment is too strong.
3. `docs/deployment.md` step 1 does not name the third ERROR (`the trusted X-Forwarded-For entry is not a public address`). "There must be no ERROR" still catches it.
