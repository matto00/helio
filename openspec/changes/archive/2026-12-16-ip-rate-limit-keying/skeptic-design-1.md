## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 402e30e4e991a1c568c6be9e361444662ac1b898 (planning artifacts are untracked in the worktree).

### What I verified (with evidence)

- **Pekko's header behaviour, over a real socket (pekko-http-core 1.1.0 jar, standalone probe).** Design T3 is correct:
  `garbage!!, 203.0.113.7`, `203.0.113.7:4711`, `[2001:db8::1]:443`, `[2001:db8::1]`, `1.2.3.4,,203.0.113.7`, `1.2.3.4,`,
  `fe80::1%eth0` and an empty value all arrive as `RawHeader` with the whole text. A typed lookup would miss them.
  Two header lines arrive as two headers, in order. A legal list arrives as the typed model, whose `.value` keeps the entry count
  and only re-spells IPv6 (`2001:db8:0:0:0:0:0:1`; `::ffff:203.0.113.7` becomes `203.0.113.7`). Reading `.value` by lower-case name is sound.
  NUL is 400, over 8192 characters is 431, both before any route.
- **D8 logging claim.** By default Pekko logs the malformed header with its value at WARN. With
  `pekko.http.server.parsing.ignore-illegal-header-for = ["x-forwarded-for"]` the warning is gone and the header is still delivered.
- **Guava 33.7.2-android** (already pinned, `build.sbt:409`): see change request 3.
- **Current code**: `RateLimitDirective`, `ApiRoutesTree`, `AuthRoutes`, `OAuthRoutes`, `MfaRoutes`. The general wrap covers all of `/api`,
  including the public dashboard, upload and connector-completion routes; only `/health` is outside. The exempt predicate, the nested
  limiters and the 503 on a failed lookup match what D6/T10 assume. CORS exposes `Retry-After`.
- **helio-mcp**: `patCheck.ts` maps 429 to `unknown`, and `httpApp.ts` then serves the request rather than revoking. Valid PATs never touch
  the address bucket. The claim holds. `deploy-mcp.sh` sets no VPC egress, so no private source address is expected from it.
- **HEL-1577 client** (`sessionCheck.ts`): waits for `Retry-After`, never signs out on 429. Holds for the default 60 s window.
- **HEL-1715** (read only): confirm needs a 256-bit token, send is session-only with per-user database limits. No extra policy needed, as D7 says.
- **HEL-1716**: D7's `limit(policy): Directive0` fits; the per-email half is correctly left to that ticket.
- **Undocumented `X-Forwarded-For` on run.app**: handled honestly. D1/Context label it an assumption, and the risks section states both
  failure directions. The weakness is in how the assumption gets confirmed (change requests 1 and 2).
- Fail-open on T6/T7 is not caller-inducible while the assumption holds. (b) over (a)/(c) is justified in writing.

### Verdict: REFUTE

The core resolver design is sound and I found no spoofing path in it. Five gaps would cause a real defect or an untestable requirement.

### Change Requests

1. **D5 and spec "A wrong hop count is visible": the first window is undefined, and a quiet instance can stay silent about a count that is too low.**
   D5 says "the first window also early, see below", but nothing below defines it; Risks says "an ERROR within 20 requests". Windows close only
   after 10 min AND 20 requests, and prod runs `--min-instances=0`. An instance that serves 19 requests behind a new load balancer and
   scales down logs no error, while every visitor shares one bucket. The spec scenario "requests arrive with three entries, an error is
   logged" gives no count, so it contradicts D5 and cannot be tested. Required: state the exact rule for the first window, log something at once when the
   first longer-than-N request is seen on an instance before any confirmation (WARN is enough, since one padded request can cause it), and
   put request counts in the scenarios.
   Also state which line wins: one padded request of exactly N entries yields the start "confirmed" line even when Google sends
   none, so the runbook must say that a confirmed line does not cancel an ERROR.

2. **D5/D8 runbook: the one check that validates the undocumented assumption cannot be carried out.** "Match one request's own address with
   `httpRequest.remoteIp`" compares Google's log with the operator's address; the service never logs or exposes what it KEYED on, so the
   step passes even if the Nth entry is a shared proxy address with a matching length. Lengths alone cannot see that either.
   Required: a step that tests the key. For example, limits run before the body is read, so empty-body `POST /api/auth/register`
   calls from network A (at most 41, for two instances) reach 429 without creating an account; the same call from network B must then not be 429, and
   changing a forged `X-Forwarded-For` from network A must stay 429. Say what to do on each failure (`off`). This is documentation only; nobody runs it in this ticket.

3. **T7: "not public" and "zone id" are not defined, and the obvious code gets them wrong.** Measured on the pinned Guava and JDK 21:
   `fc00::1` and `fd12::1` (IPv6 private) return false for `isSiteLocalAddress`, link-local and any-local, as do `100.64.0.1`, `0.1.2.3` and
   `240.0.0.1`; `InetAddresses.forString("2001:db8::1%lo")` is ACCEPTED, although T7 says a zone id is unresolved. Required: list the
   exact ranges (at least 0/8, 10/8, 100.64/10, 127/8, 169.254/16, 172.16/12, 192.168/16, 224/4, 240/4; `::`, `::1`, `fc00::/7`, `fe80::/10`,
   `ff00::/8`), reject `%` before parsing, and make each range a matrix row. State that documentation ranges (203.0.113.0/24, 2001:db8::/32) count as public, or the tests cannot use
   them. Also say whether the rule applies to the TCP-peer source (D3 exempts only loopback; a container gateway such as 172.17.0.1 would be one shared bucket, which the spec forbids).

4. **T5/T8: the threat model assumes an IPv6 attacker holds one /64.** A /56 or /48 is a normal allocation to a single customer and is free from
   tunnel brokers: a /48 is 65,536 /64 keys. One client can then do 65,536 x 20 sign-ups an hour, and cycling 20,000 keys evicts its own
   exhausted windows. "A botnet with many addresses is not stopped" does not cover this, because it is one client. Required: either add a
   coarser second budget (for example a /48 key at a multiple of the limit) with a matrix row, or record it in D2 and Risks as an accepted residual
   with this arithmetic and state whether eviction can be used this way. Either is acceptable; leaving it out is not.

5. **D6 "what a limited visitor sees" omits the public share viewer, where the new 429 states something false.**
   `PublicDashboardViewerPage.tsx` sends any failure of the panel list to the "denied" state: "This link isn't available. It may have been revoked,
   expired, or never existed. Ask the person who shared it for a new link." Today an anonymous viewer can never get a 429; after this change a classroom or
   office behind one address can (about 60 requests per load, so from about the 21st viewer in a minute), and is told a valid link is
   dead. Required: a 429 on that read shows a temporary "too many requests, try again shortly" state (or waits for `Retry-After` and retries),
   with a task, a spec scenario and a jest test. It reveals nothing about the token, because the refusal depends only on the address.
   State what a panel body shows when its own rows read is limited.

### Non-blocking notes

- Split with a limit of -1 (`"a,".split(",")` drops trailing empty entries in the JVM, which would turn an empty trusted entry into the caller's). Add "trusted entry empty,
  caller entry before it" to the matrix; it is a natural mutation.
- A missing remote-address attribute (route tests, misconfiguration) should be "unresolved", stated next to D3.
- `off` also ends topology reporting; say so in the runbook.
- MFA users spend two units of `sign_in` per sign-in, so 25 of them in 15 min fill an office's budget. Tell the owner with the four variables.
- `ANON_IP_RATE_LIMIT_PER_WINDOW` uses `RATE_LIMIT_WINDOW_SECONDS`; the client gives up above about 75 s of wait, so document not to raise that window past 60 s.
- NAT64 (`64:ff9b::/96`) and 6to4 clients share or split buckets by embedded IPv4; one sentence in D2 is enough.
- `rate-limiting-directive`'s Purpose still says IP keying is deferred to HEL-837; a delta does not change it, so fix it at archive. The `RateLimiter` scaladoc says `max-instances=3`; it is 2.
- When most traffic still uses the direct URL, a new load balancer carrying under half is reported as "confirmed". The line carries the `longer` count; say in the runbook to read it.
- Persist the real-socket cases above in task 1.2: they cost under a second.
