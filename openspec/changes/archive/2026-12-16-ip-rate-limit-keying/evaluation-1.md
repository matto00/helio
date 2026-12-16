## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed head: `729e91e8b82e3131d8735e6da67ba45029c1b7c5`; base resolved live: `5743ea1848e2ac52683f5492f1da7d14f9f601a8` (= origin/main).

### Phase 1: Spec Review — FAIL

- **Task 4.2 is ticked but not done.** `docs/deployment.md` "Post-deploy check" is not the check in design D5. D5 tests the KEY in
  four steps (exhaust sign-up from network A until ten 429 in a row; ten more from A with varying forged `X-Forwarded-For`, all 429; ten
  from network B, none 429; on failure set `off`). The shipped text sends ~100 requests with one constant forged entry to an endpoint that
  does not exist (`/api/health`) and expects no 429. That result is the same whether the key is right, is the caller's entry, or is a
  proxy shared by everyone, or limits are off. D5 says lengths alone are not proof, so this AC ("detectable, not only documented") loses its key check.
- The same section states "Cloud Run's front end appends the connecting address" as a fact. Design "What Google documents" says this is
  an ASSUMPTION, never a fact.
- **Design D6 requires `CLAUDE.md` to say `RATE_LIMIT_WINDOW_SECONDS` must not exceed 60** (the client's session check gives up after about
  75 s). The row is unchanged.
- **Standing constraint C1 is not met.** It asks for every matrix row red again under a named mutation, with raw output committed. T9 and T10 have
  no mutation at all. T1, T4, T5 keying, /48 budget and T8 have only hand-picked excerpts in `mutations.txt`, not raw output.
  For T10 "lookup failure" this matters: the unit case (`ClientIpRateLimiterSpec` "not refuse a request whose credential lookup fails") did not fail in the red
  run, and the tree case failed only on its precondition line (`ClientIpApiTreeSpec:80`), so neither is shown able to fail for its own reason.
- **One spec requirement has no test that can fail on the real tree**: "SHALL compare the length ... on every `/api` request". `clientIpLimiter.observe`
  (`ApiRoutesTree.scala:113`) is the only production call to the monitor. No test passes `clientIpTopologyLog` or looks for a topology line from `ApiRoutes` (grep over
  `backend/src/test`: only `ProxyTopologyMonitorSpec`). Deleting that line silently turns off the detectability AC. The per-policy refusal WARN
  (`ClientIpLimits.warnOncePerWindow`) also has no test. (By reading and grep; not run as a mutation, because I have no Edit tool. Both lines do work live, see Phase 3.)

Checked and fine: decision (b) in writing; threat model; multi-header, comma lists, IPv6 with port; Peer mode ignores the header; no shared
bucket; helio-mcp has no diff and `patCheck.test.ts:53` pins 429 -> "unknown"; no migration; red-stub behaviour is gone from the tree; spec deltas match the code.

### Phase 2: Code Review — FAIL

Gates, run by me in the worktree, all exit 0:

| Gate | Result |
|---|---|
| sbt shard: default package + domain + eval + spark + testkit + testsupport | 256 suites, 4613 passed, 10 canceled |
| sbt shard: infrastructure | 158 suites, 1333 passed |
| sbt shard: services | 384 suites, 3721 passed, 6 canceled |
| sbt shard: api (whole package) | 365 suites, 3652 passed |
| lint, format:check, typecheck, check:schemas, check:openspec, check:scala-quality | pass |
| frontend jest | 1253 suites, 12788 passed |
| frontend build | pass |
| Playwright auth-cookie-migration, hel1577, hel1923 (2 workers) | 15 passed |

Shard coverage: there are no `com.helio.app` or bare `com.helio` specs. The executor's shards did miss the two DEFAULT-PACKAGE specs (`ScalaTestSummaryGuardSpec`,
`DevEnvSpec`); its note "covering every test package" is wrong. I ran them: green. 256+158+384+365 = 1163 = number of Spec files.

Issues:
- **Integer overflow**: `BoundedRateLimiter.scala:47` `limit * wideFactor` is `Int`. Any limit above 268,435,455 overflows to a negative number
  (300000000*8 = -1894967296; 2147483647*8 = -8, confirmed in jshell), so `count >= negative` refuses every IPv6 client from its SECOND request until the
  window ends. `IpRateLimitConfig.fromEnv` accepts any `Int >= 1`, and a very large number is the natural way to write "no limit" for one policy.
- Init order after the HEL-1715 merge: no null found (`clientIp` is built before `rateLimitDirective`; the route vals read it from the core wiring; a real server starts and limits).
- Production wiring: `AuthRoutes`, `MfaRoutes` and `OAuthRoutes` get the real limiter explicitly, and the tree spec goes red if one is dropped. The comment at
  `ApiRoutesServiceWiring.scala:299` ("production cannot construct these without it") is still false, because the parameters have defaults (see suggestions).

### Phase 3: UI Review — PASS (one copy fix, CR 7)

Ran the real backend with `RATE_LIMIT_TRUSTED_PROXY_HOPS=1` and small budgets, so every 429 was real, not stubbed. Dark and light, 1440x900 and 390x844:
- Google 429 on login and register: message shown, no navigation, button enabled.
- Password sign-in 429: message with the wait.
- Share viewer 429: busy state in about 1.5 s; "Try again" (by keyboard) loads the dashboard once the window ends.
- Connector completion 429 on read and on submit: retry works, the typed credential is kept.
- No horizontal overflow, no page exceptions; console errors were only the expected 401/429 network lines and font CORS noise from my test header.
- Forged leading entries did not change the key. The topology WARN and confirmed lines and the refusal WARN appeared in the server log, which held zero client addresses.

### Overall: FAIL

### Change Requests

1. `docs/deployment.md` "Post-deploy check": replace it with the D5 four-step key check: (1) confirmed line present and no ERROR; (2) from network A, `curl -4`, empty-body
   `POST /api/auth/register` until TEN IN A ROW are 429, a FAILURE if not reached by 100 calls (normally 50-70; no account is created; uses A's sign-up budget for an
   hour); (3) ten more from A, each with a different forged PUBLIC `X-Forwarded-For`: all must be 429, repeat once before deciding on `off`; (4) ten from network B: none may be 429. Say what
   each failure means, that a confirmed line never cancels an ERROR, and to read `longer`. Remove `/api/health`. Keep the log-line explanations.
2. Same section: say that "Cloud Run appends exactly one entry" is an assumption Google does not document for direct `run.app` traffic, and that this check is what verifies it.
3. `CLAUDE.md`, `RATE_LIMIT_WINDOW_SECONDS` row: add that it also is the `anonymous` window and must not be raised above 60, with the reason from D6.
4. `BoundedRateLimiter.scala:47`: compute the /48 budget as `Long` (`limit.toLong * wideFactor`), and add a spec with `limit = Int.MaxValue` and a wide key that is red before the fix.
5. Pin the monitor wiring in `ClientIpApiTreeSpec`: pass a `CapturingLog` as `clientIpTopologyLog`, send an `/api` request with N entries and one with too few (one signed in, one not), and assert the
   confirmed line and the ERROR. Also assert the once-per-window refusal WARN. Show both red with `observe` and `warnOncePerWindow` removed.
6. Evidence for C1: run and commit raw `.txt` output of named mutations for T9 (the sign-in limit skipped when a credential is present) and T10 (an address bucket charged for a
   resolved credential; `LookupFailed` treated as `Missing`), and raw output for T1, T4, T5 (/64 key, /48 budget) and T8 in place of the excerpts. Correct `sbt-shards-merged-tree.txt` about the two default-package specs.
7. Two texts that are not strictly true:
   - `frontend/privacy.html`: "for an hour at most" is wrong by up to a minute (the sweep runs every 60 s). Use D8's wording, "for about an hour at most".
   - `PublicDashboardViewerPage.tsx` busy state: "This dashboard will be available again in a moment." promises a dashboard before the token was checked (it may be revoked).
     D6 says this state says nothing about the token, and to wait a minute. Use e.g. "Wait a minute, then try again."

### Non-blocking Suggestions

- Remove the `Unlimited`/`Defaults` default arguments from the three route classes (pass them in the specs), or correct the comment at `ApiRoutesServiceWiring.scala:299`.
- The new Google `auth-error` blocks have no `role="alert"`, so a screen reader is not told. Their older siblings on these pages lack it too, while `VerifyEmailPage` has it.
- After both a Google 429 and a password 429 the login card shows the same message twice; clearing the Google error on form submit would avoid it.
- `TrustedProxyHopsDeployGuardSpec` uses a substring match, so `=10` would pass; match the value's end.
