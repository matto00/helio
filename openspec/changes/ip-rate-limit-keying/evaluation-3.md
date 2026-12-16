## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed head: `fa000b62a6da1fd14708cb4d40b9a20d306250e2`. Nothing new on origin/main. The diff since cycle 2 is docs, one spec file and change artifacts; no production code.

### Phase 1: Spec Review — PASS

Both cycle 2 change requests are fixed. I checked the per-address section of `docs/deployment.md` and the address-limit rows of `CLAUDE.md` statement by statement:

| Statement | Checked against | Result |
|---|---|---|
| `1`..`5`, unset/`0`, `off`, invalid; which log ERROR or WARN; a working setting logs nothing | `ClientIpSource.fromEnv` | true |
| Step 1: short = too HIGH (ERROR), `more entries` = WARN, `at least half` = ERROR, too LOW; confirmed never cancels an ERROR | `ProxyTopologyMonitor` | true |
| Step 2: not limited answers `401`; about 30 calls on one instance, 50-70 on two | cycle 2 live run; 20 per hour, 2 instances | true |
| Step 3: not refused = count too HIGH, or no header from the proxy | cycle 2 live run (N=2, one entry: 25 x 401) | true |
| Step 4: B refused = shared key, count too LOW | cycle 2 live run (N=1, extra proxy: 20 x 401, then 5 x 429) | true |
| Budgets 1200, 20, 50, 100; 20,000 addresses; /64 and 8x /48 | `IpLimitPolicy`, `BoundedRateLimiter` | true |
| `1` in both deploy paths, two instances | `cd-backend.yml`, `deploy-backend.sh` | true |
| Window over 60 s leads to the session-check error screen, not a sign-out | `sessionCheck.ts` | true |

Two small imprecisions are listed as suggestions; neither can lead an operator to the wrong action.

### Phase 2: Code Review — PASS

Run by me at this head, all exit 0:
- check:scala-quality (clean; existing soft size warnings only), format:check, check:openspec.
- sbt `ClientIp*`, `TrustedProxyHops*`, `ProxyTopology*` specs: 8 suites, 89 passed, 0 failed.

Reused from cycle 2 (`d3221c580`), since no production or frontend code changed: the api, ratelimit and default-package shards, frontend jest, lint, typecheck, check:cloud-run-cpu, build.
Reused from cycle 1: the other backend packages, check:schemas and the Playwright auth specs.

The confirmed-line test now sends a signed-in and an anonymous request, each on its own tree and log, so neither can pass on the other's line.

### Phase 3: UI Review — PASS

Not re-run: no UI-affecting file changed since cycle 2, when the real-429 flows passed in both themes at 1440 and 390 px.

### Overall: PASS

### Non-blocking Suggestions

- `docs/deployment.md` step 1 does not explain the third ERROR, `the trusted X-Forwarded-For entry is not a public address`. "There must be no ERROR" still catches it.
- `CLAUDE.md`, `RATE_LIMIT_TRUSTED_PROXY_HOPS`: "every other entry is the caller's" is exact for `1`. For `2` or more, the entries after the chosen one are the trusted proxies' own. They are ignored either way.

### Not proven here

That Cloud Run appends exactly one entry is still an assumption, as the docs say. Only the post-deploy check (steps 2 to 4) can confirm it.
