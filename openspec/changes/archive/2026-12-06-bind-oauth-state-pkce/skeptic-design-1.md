## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6 (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/bind-oauth-state-browser-pkce/hel-1857`.
- Premise and current flow, against the tree:
  - `OAuthStateRepository.scala` (71 lines): `issue()` inserts an unbound row, and `validateAndConsume` is
    `DELETE ... WHERE state = $state AND expires_at > now()` through `sqlu`. Matches design Context.
  - `OAuthRoutes.scala` (195 lines): `handleCallback` checks only `validateCsrfState`. `buildGoogleAuthUrl` has no
    `code_challenge`. `exchangeCodeForTokenImpl(code)` sends no `code_verifier`. Confirmed.
  - `OAuthStateStore` is used only by `AuthService` and the wiring. The MCP connector OAuth flow does not share it,
    so the non-goal holds.
  - V105 grants `SELECT, INSERT, DELETE` to `helio_privileged`, so `DELETE ... RETURNING` (D2) is permitted. The
    latest migration is V152, so V153 is the next number.
  - `CookieConfig.sameSite` is `None` when `secure`, else `Lax`. Reusing it (D4) gives prod `SameSite=None; Secure`.
  - The routes are mounted at `pathPrefix("api")` > `pathPrefix("auth")` > `path("google")` and
    `path("google" / "callback")` (`ApiRoutesTree.scala:93,125`). So `Path=/api/auth/google` path-matches the
    callback and no other route.
  - `requireCsrfHeader` passes every `GET` (`AuthDirectives.scala:197-207`). A retried kickoff that carries an old
    binding cookie is not refused.
- SameSite reasoning (driver point 1): the reasoning is correct. The cookie is set on a top-level navigation response
  (first-party) and must be sent on a cross-site credentialed XHR (`httpClient.ts:14` `withCredentials: true`;
  `authService.ts:70`). Lax would be withheld there, and `None; Secure` is required. Whatever the prod
  `VITE_API_BASE_URL` resolves to (it is a secret in `cd-frontend.yml:39`), `None; Secure` works both same-site and
  cross-site, so the choice is robust. The proof plan has gaps (CR 3).
- D6, user-visible copy (driver point 3): verified. An uncoded failure maps to `oauth_failed` (`authErrorCodes.ts:40`),
  which shows "Google sign-in failed. Please try again." (`:25`). The behaviour changes (a second tab, a different
  browser) are named in Risks and Non-goals. One user-visible effect is unnamed: failures across the rolling-deploy
  cutover (CR 4).
- Folded nits (driver point 4): correctly scoped.
  - `LoginThrottle.scala:91`'s doc reads "a cross-origin browser cannot read `Retry-After`". HEL-1990 (9004b57f4)
    exposed it.
  - `CorsExposeApiBase.scala:92` defaults `RateLimitConfig.fromEnv()`. The constructor is
    `RateLimitConfig(requestsPerWindow: Int, windowSeconds: Int)` (`RateLimitConfig.scala:8`).
  - The consumers are `ApiRoutesCorsExposeRateLimitersSpec` and `ApiRoutesCorsExposeServiceRefusalsSpec`.
- HEL-1856 (driver point 2): `completeOAuth` refusals are untouched by the design; the 403/409 branch in
  `completeOAuthExchange` only gains a cookie clear. OK.
- HEL-1861 guard (driver point 2): broken by the plan as written (CR 1).
- File sizes: `GoogleOAuthRoutesSpec` is 330 lines, `GoogleOAuthRoutesCallbackSpec` 331, `GoogleOAuthRoutesSupport`
  189 and `OAuthStateRepositorySpec` 279. The design puts new tests in new files, and task 4.4 checks sizes. OK.
- E2E: `auth-cookie-migration.spec.ts:141-155` stubs `/api/auth/google/callback` with `page.route`, so it is
  unaffected.

### Verdict: REFUTE

### Change Requests

1. **The plan breaks HEL-1861's redaction guard, and the design does not say how it stays intact.**
   - The guard's OAuth case depends on the callback reaching the database. In
     `backend/src/test/scala/com/helio/api/routes/dashboards/CapabilityTokenNoLogSinkSpec.scala:161-162`, the forced
     request is `/api/auth/google/callback?code=...&state=<canary>%00` with no cookie. The NUL byte makes the
     state's DELETE throw, and the exception reaches `TopLevelErrorHandlers`. Lines 180-187 then assert that a
     handler line exists for `/api/auth/google/callback`.
   - D2 says "A missing cookie short-circuits to `None` without a DB call". That request would become a plain `400`,
     and the non-vacuity assertion at :187 goes red.
   - The tempting fixes are to drop that forced request or relax the assertion. Either one silently weakens the
     guard.
   - Required design and task changes:
     - (a) State that the guard's forced OAuth request gains a well-formed binding cookie, so the NUL state still
       reaches the DELETE and the handler. The guard's assertions stay byte-for-byte unchanged.
     - (b) Add the binding-cookie nonce to the guard's `canaries` (it is a new capability-adjacent secret on that
       request).
     - (c) Forbid a callback-local `handleExceptions`, which would stop that path reaching `TopLevelErrorHandlers`.
     - (d) Name this edit explicitly in task 2.6, not just "`CapabilityTokenNoLogSinkSpec` green".

2. **"Every callback response clears the binding cookie" is not implementable as written.**
   - D5 and the spec scenario "Callback clears the binding cookie" ("whether it succeeds, is refused, or fails")
     overclaim.
   - When `validateAndConsume` fails (DB error, or the NUL case above), the Future fails inside `onSuccess` and
     propagates to the top-level exception handler. That response is built outside the route, so a `setCookie`
     wrapper never applies.
   - Making it apply needs a local `handleExceptions`, which CR 1(c) forbids.
   - Scope D5, the spec scenario and task 1.3 to the outcomes the route completes itself:
     - success
     - MFA-required
     - every 400
     - 403/409
     - 502
     - the route's own 500
   - State that an exception that escapes to `TopLevelErrorHandlers` is exempt: the cookie expires within 300 s.

3. **D4's SameSite probe must exercise the real mechanism, not just generic browser behaviour.** Tighten task 4.2 so
   the probe:
   - (a) sets both cookies through a real `Set-Cookie` on a **top-level navigation** response (the kickoff's shape),
     not `context.addCookies`;
   - (b) uses, for the `None` cookie, an attribute string identical to the one the `CookieConfig(secure = true)`
     route test asserts (including `Path=/api/auth/google`, `HttpOnly`, `Max-Age=300`), and states where that string
     came from;
   - (c) makes the credentialed cross-site `fetch` to a **sub-path** (`/api/auth/google/callback`), so path-matching
     is proven too;
   - (d) records a positive control that the request reached the server (the server-side request line plus the raw
     `Cookie` header, or its absence), so a missing Lax cookie cannot be a request that never arrived;
   - (e) names the fallback if Chromium refuses `Secure` over http on loopback: https with a self-signed cert and
     `ignoreHTTPSErrors`;
   - (f) treats an unexpected result (the `None` cookie not sent) as a finding to escalate, never a skip.

   Also say where the probe script lives: the evidence or scratch dir per C13, not the worktree.

4. **D7's rolling-deploy analysis covers only one direction.**
   - It covers an old-issued row (NULL binding) reaching a new instance. It omits a new-issued state reaching an old
     instance's callback. The old code consumes the state without checking the binding, then exchanges the code
     without a `code_verifier`. Google received a `code_challenge` at kickoff, so it rejects the exchange
     (`invalid_grant`). The result is `502` and the generic "Google sign-in failed" message.
   - Also state the security consequence: until cutover completes, old instances do not enforce the binding.
   - Correct "Deploy order is safe either way" to say:
     - no crash and no data hazard;
     - sign-ins that straddle the cutover fail with the generic message, and a retry succeeds;
     - old instances leave the binding unenforced for the overlap window.
   - Name this in D6 as the one transient user-visible effect.

5. **Make red-first honest for the tests that change signatures.**
   - Task 1.4 (the new `validateAndConsume(state, bindingHash)` API) and the "token exchange receives that verifier"
     half of 1.2 (the new `exchangeCodeForTokenImpl(code, codeVerifier)` hook) cannot fail by assertion against
     today's code. They fail to compile, and that takes the whole test compile down.
   - State in tasks.md that these record a compile-red `.txt`, and keep the assertion-red tests (1.1, 1.3, and the
     `Location` half of 1.2) in a separate spec file, so their red run is a real assertion failure.
   - Add one mutation to 4.1 that 1.4 must catch: consume by `state` alone, then compare the binding (a wrong
     binding burns the victim's in-flight state). This guards the spec's "A rejected binding SHALL NOT consume the
     state".

### Non-blocking notes

- The Slick DEBUG residual (the verifier is bound in the kickoff INSERT) is correctly disclosed in Risks. Keep the
  PR mention.
- Consider `Cache-Control: no-store` on the kickoff `302`. It is harmless and keeps any intermediary from caching a
  `Set-Cookie`-bearing redirect.
- The proposal's Impact lists no frontend change. That is verified correct (`withCredentials`, `oauth_failed`
  mapping), and task 3.1 is the right check.
