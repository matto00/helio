## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `eb5a187f7369f1ce9fbe72d184ae4b2d31223bcc`. Diff base was resolved live with `resolve-review-base.sh`:
`17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6`. That is also `origin/main` after a fresh fetch: main has no new commits,
and V153 is still the next free migration number. I treated the executor's and evaluator's reports as claims and
verified them myself.

### What I verified (with evidence)

**AC1: the state is bound to the browser by an HttpOnly cookie, and only a hash is stored.**
- `OAuthStateRepository.issue` creates a 32-byte nonce and a 32-byte verifier and stores `TokenHashing.sha256Hex(nonce)`.
- `validateAndConsume` is a single `DELETE ... WHERE state = ? AND binding_hash = ? AND expires_at > now() RETURNING code_verifier`.
- `OAuthRoutes.handleCallback` returns 400 with no database call when there is no cookie.
- `OAuthBindingCookie` sets `HttpOnly`, `Path=/api/auth/google` and `Max-Age=300`, and takes `Secure`/`SameSite` from `CookieConfig`.

**AC2: PKCE S256.**
- `buildGoogleAuthUrl` adds `code_challenge` (computed by `OAuthStateStore.s256Challenge`, which is base64url-nopad SHA-256) and `code_challenge_method=S256`.
- `exchangeCodeForTokenImpl(code, codeVerifier)` posts `code_verifier`.
- Live check: clicking the Google button in the real SPA (port 7289) landed on Google's sign-in page with
  `code_challenge=...&code_challenge_method=S256`, so Google accepted the challenge.
- `GoogleOAuthTokenExchangeSpec` observes the real form through a local stub server.

**AC3: a callback from a different browser is refused.** There are route tests and a live probe.
- Route tests in `GoogleOAuthBindingRoutesSpec`:
  - With no cookie: 400 `Invalid or missing OAuth state parameter`, zero exchanges, no session cookie, and the state stays usable (it answers 200 later with the right cookie).
  - With a cookie from another start or from a legacy kickoff: 400, zero exchanges, and the initiator still succeeds.
- Live probe through the Vite proxy on the lane DB. A real state was started with cookie jar A:
  - Browser B (no cookie): `400`.
  - Browser C (its own fresh binding cookie): `400`.
  - Browser A (the initiator): `502 Failed to exchange authorization code`. The binding was accepted and the fake code reached Google.
- In the Playwright browser, the SPA callback with the browser's own cookie reached the exchange (`502`) and landed on
  `/login?error=oauth_failed`, which shows the existing copy.

**Independent mutation (mine, not the executor's).**
- Setup: a detached scratch worktree at eb5a187f7, where I changed the predicate to `AND $bindingHash <> ''`.
- Result: `GoogleOAuthBindingRoutesSpec` "refuse a binding cookie from a different start or legacy kickoff" turned RED.
  `OAuthStateRepositoryBindingSpec` "delete nothing for a wrong binding..." and "refuse a legacy row..." also turned RED
  (3 failed, 9 passed).
- This matches the executor's M1 record exactly. I removed the scratch worktree afterwards.

**SameSite for the prod cross-site round trip.**
- The spec, design D4 and the code all reuse the session cookie's derivation, so prod gets `Secure; SameSite=None`.
- `GoogleOAuthBindingRoutesSpec` asserts the exact attributes under `CookieConfig(secure = true)` and `secure = false`.
- `evidence/samesite-probe-output.txt` (Chromium 140) uses real `Set-Cookie` headers on a credentialed cross-site fetch response:
  - The `None; Secure` cookie was stored and sent on the cross-site `/api/auth/google/callback` sub-path fetch.
  - The Lax cookie was not stored or sent cross-site.
  - The cookie was not sent outside its path.
  - The server-side request line was recorded as a positive control.
- Live dev check: the start sets `...; Path=/api/auth/google; HttpOnly; SameSite=Lax` with `cache-control: no-store`.
  The callback answers `helio_oauth_binding=; Max-Age=0; Path=/api/auth/google; HttpOnly; SameSite=Lax`.

**HEL-1856 / HEL-1861 intact (C1).**
- `completeOAuth` is untouched. `GoogleOAuthPkceSpec` drives the 403 and 409 refusals through the bound callback.
- `CapabilityTokenNoLogSinkSpec` changes only in its imports, the `bindingNonce` canary and the cookie header on the forced NUL-state request. No assertion line changed.
- The callback route has no `handleExceptions`.
- Frontend: `OAuthCallbackPage` is unchanged, and the `authErrors` seam tests pass.

**No new user-visible copy.** The only UI change is the Google button's `disabled` state while pending. It reuses the
existing `.auth-secondary-btn:disabled` rule (opacity 0.55, not-allowed). I checked it in screenshots in light and dark
on /login, and it reads correctly and consistently in both themes. Screenshots are scratch only, and no verdict rests on them:
`/home/matt/Development/helio/.concertino/scratch/HEL-1857/skeptic-final-login-{light,dark}-pending.png`.

**Folded nits.**
- `LoginThrottle.scala:92`: the comment was corrected.
- `CorsExposeApiBase.newRoutes`: the default is now `RateLimitConfig(120, 60)`.
- `ApiRoutesCorsExposeRunGuardSpec` is pinned the same way. That was the evaluator's cycle-1 catch.

**File sizes.** The largest file the change touches is `AuthService.scala` at 353 lines (unchanged). `OAuthRoutes.scala`
went from 195 to 235 lines. Every new file is at most 162 lines. Nothing is near 400.

**Red-first evidence.** The red runs were committed in ec894925b, before any implementation commit:
`red-1-assertion-red.txt` (8 failed at HEAD, with the measured 401 seam) and `red-2-compile-red.txt`. The mutation record
includes an honest "first attempt SURVIVED, test strengthened" entry for F3.

**Gates I re-ran myself at eb5a187f7.**
- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.api.routes.auth.* com.helio.infrastructure.persistence.auth.* com.helio.api.routes.dashboards.CapabilityTokenNoLogSinkSpec com.helio.api.ApiRoutesCorsExpose* com.helio.services.auth.*"`
  → `Tests: succeeded 332, failed 0, canceled 1` (43 suites). The one cancel is the opt-in `LoginTimingMeasurementSpec` (`HELIO_LOGIN_TIMING=1`), which is unrelated.
- Frontend jest (`src/features/auth`, `src/services/httpClient`, `src/app/connectMcpReturnTo`, 3 workers): 21 suites, 183 tests passed.
- `npm run lint`: exit 0, no output. `npm run typecheck`: clean.
- `npm run check:schemas`: in sync. `prettier --check` on the touched frontend files: clean.
- Servers were started with `start-servers.sh` on the lane DB, `assert-phase.sh servers` printed PASS, and I stopped them with `stop-servers.sh` (`STOPPED ports=7289,10196`).

### Verdict: CONFIRM

### Non-blocking notes
- A third-party page can POST `/start` cross-site and overwrite a victim's binding cookie. That only breaks the victim's own in-flight sign-in (self-DoS), never binds them to the attacker. design.md accepts this explicitly.
- The `Get` override in `GoogleOAuthRoutesSupport` attaches a binding cookie implicitly for the older specs. It is reset per test by `cleanDb()`. It is a bit magical, but it is documented, and the binding specs never arm it.
- I did not run the e2e suite or the full `testFull`. Main sources are byte-identical to what the evaluator's cycle-1 full 8-shard run covered, and the live probes above exercise the real seam.
