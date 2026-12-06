## Context

See proposal.md (Why). Current flow, re-derived from main at 17e458bdb:

1. `LoginPage`/`RegisterPage` do a top-level navigation to `${API_BASE_URL}/api/auth/google` (backend origin).
2. `OAuthRoutes` (`path("google")`) calls `authService.generateCsrfState()` -> `OAuthStateRepository.issue()` (insert
   into `oauth_states`, V105, privileged pool, 300 s TTL) and answers `302` to Google.
3. Google redirects to the SPA's `/auth/callback` (`GOOGLE_REDIRECT_URI`, e.g. `http://localhost:5173/auth/callback`).
4. `OAuthCallbackPage` reads `code`/`state` and calls `GET /api/auth/google/callback` through `httpClient`
   (`withCredentials: true`). `handleCallback` checks `validateAndConsume(state)` (atomic DELETE), then
   `exchangeCodeForTokenImpl(code)` -> `fetchGoogleProfileImpl` -> `authService.completeOAuth` (HEL-1856 refusals).

In prod step 1 and step 4 are cross-site (Firebase Hosting vs Cloud Run, no proxy); in dev/CI they are same-site
through the Vite proxy with `COOKIE_SECURE` unset.

## Goals / Non-Goals

**Goals:** bind each state to the browser that started it; PKCE S256 on the Google leg; a route test proving a
different browser is refused; the two folded HEL-1990 nits.

**Non-Goals:** the MCP connector OAuth flow; new login copy or error codes; IP keying; any change to HEL-1856's
`completeOAuth` refusals or HEL-1861's `LogSafeUri`/`CapabilityTokenNoLogSinkSpec` guard (both must stay green).

## Decisions

**D1. Binding = random nonce in an HttpOnly cookie, SHA-256 hash in the state row.** Kickoff generates 32 random
bytes (base64url, `SecureRandom`), sets cookie `helio_oauth_binding`, stores `sha256hex(nonce)` in a new
`oauth_states.binding_hash` column. Alternative "cookie holds the state itself" rejected: the state travels in the
URL the attacker hands over, so it cannot be the secret. Alternative "signed cookie (HMAC)" rejected: needs a new
server secret and key management; the DB row already exists.

**D2. Atomic consume with the binding in the predicate.** `validateAndConsume(state, bindingHash)` becomes one
statement: `DELETE FROM oauth_states WHERE state = ? AND binding_hash = ? AND expires_at > now() RETURNING
code_verifier`, returning `Option[String]` (the verifier). A missing cookie short-circuits to `None` without a DB
call. A wrong binding deletes nothing, so a third party's replay cannot burn the victim's own in-flight state, and
single-use (HEL-1019) is preserved. `RETURNING` needs SELECT, already granted to `helio_privileged` in V105.

**D3. PKCE verifier stored server-side with the state.** 32 random bytes -> 43-char base64url verifier in a new
`oauth_states.code_verifier` column; `code_challenge = base64url-nopad(SHA-256(verifier))`,
`code_challenge_method=S256` added to `buildGoogleAuthUrl`. The token-exchange hook becomes
`exchangeCodeForTokenImpl(code: String, codeVerifier: String)` and adds `code_verifier` to the form; every test
override is updated (no overload, so a stale override fails to compile rather than silently dropping the verifier).
Alternative "verifier in a second cookie" rejected: one cookie, one secret; the table is deny-all RLS, privileged
pool only.

**D0. The SPA starts the flow with a credentialed request, so the binding cookie is created in the SPA's context
(design-gate round 2).** New `POST /api/auth/google/start` (public, unauthenticated, sent by `httpClient` with
`withCredentials` and the CSRF header): issues the state (D1-D3), sets the binding cookie on its response, and
answers `200 {"authorizationUrl": "<google consent URL>"}` with `Cache-Control: no-store`. CSRF: it sits inside the
existing `requireCsrfHeader`, which requires the header only when a `helio_session` cookie is present
(`AuthDirectives.scala:197-207`, the same rule register/login live under); no route-local check is added. A
cookieless, unheadered cross-site start is harmless: the attacker cannot read the response, learns no state, and can
at most overwrite the victim's binding cookie, which a top-level navigation to the legacy GET already allows (and
which only breaks the victim's own in-flight sign-in, never binds them to the attacker).
`LoginPage`/`RegisterPage` `handleGoogleSignIn` stash the return path as today, call it, then navigate through a tiny
helper module (`features/auth/utils/navigateTo.ts`, wrapping `window.location.assign`) so jest can mock it (jsdom
makes `window.location` non-configurable, `LoginPage.test.tsx:166-172`). **Skew fallback (round 4):** if start does
not answer 2xx with a usable `authorizationUrl` (any non-2xx, a network failure, or a malformed body), the SPA falls
back to the legacy top-level navigation to `${API_BASE_URL}/api/auth/google`, i.e. today's flow. Why "any failure"
and not a status list: an older backend (the release window, since `cd-frontend.yml`/`cd-backend.yml` run
independently on one tag, or a backend-only rollback, `docs/deployment.md:359-361`) does not answer 404/405 to a
signed-out POST: the unmatched path falls through to the `authenticate` branch and answers **401** (round 4 traced
it; task 1.0 records it as evidence at HEAD). Keying on any failure covers that and any status a future tree change
produces, and costs nothing: the legacy GET is never weaker than today (on a new backend it binds too; on an old one
it is today's flow), and if the backend is genuinely down the legacy GET fails just as it does today. So a failed
start never shows a new error; the SPA's own "Google sign-in failed" path is unchanged (callback failures only).
**401 interceptor:** `setupAuthInterceptor` (`httpClient.ts:28-45`) clears auth and does an SPA
`navigate("/login")` on every 401 not under `/api/auth/me` or `/api/auth/mfa`. `/api/auth/google/start` is added to
that exemption list, so an old backend's 401 cannot race the fallback navigation (on `RegisterPage` the two would).
`httpClient.ts` is therefore a changed file. **Pending state:** set when the click starts the request (no second
request while pending); cleared on `pageshow` with `event.persisted` (a page restored from the back-forward cache
after Back from Google would otherwise keep the button disabled). Not cleared on start failure, since that path
navigates away. Why:
the binding cookie must be sent on the callback XHR, which the SPA makes while the SPA is the top-level site.
Browsers that partition cookies by top-level site (Firefox Total Cookie Protection, on by default) keep a cookie in
the partition of the top-level site where it was created. A cookie set on a top-level navigation to the backend
(the old kickoff shape) lands in the backend's own partition and would never reach the SPA's cross-site XHR, if prod
is cross-site. A cookie set on the response to an SPA XHR lands in the (SPA site, backend) partition, exactly where
`helio_session` is created (`OAuthRoutes.scala:158`) and read, so the binding cookie and the session cookie share
one fate in every browser. This holds whether prod's API origin is same-site or cross-site with the SPA (the repo
does not settle which: `VITE_API_BASE_URL` is a secret), so no topology assumption is needed.
Alternatives rejected: an SPA-held `sessionStorage` nonce sent as a header (works, but drops the AC's HttpOnly
property and puts the secret in script-readable storage); Firefox/WebKit probes of the top-level shape (need a
browser install under `~`, owner approval, and would only prove the weaker design).
If the start request fails for any reason, the SPA falls back to the legacy kickoff (skew fallback above); the
button is not re-clickable while the request is in flight.
**Legacy `GET /api/auth/google` stays** for SPA bundles cached before this deploy (the service worker uses
`skipWaiting`/`clientsClaim`, but an open tab keeps running old JS until it reloads). It shares the same issuance, so
it sets the binding cookie on its `302` (top-level) and adds the S256 challenge: it is never weaker than the new
path, it works where cookies are not partitioned, and it fails closed (generic message) where they are. Contract:
`schemas/auth/google-oauth-start-response.schema.json`.

**D4. Cookie attributes and SameSite (driver requirement).** `OAuthBindingCookie.issue(nonce, cookieConfig)` lives
beside `SessionCookies` in `api/http/CookieConfig.scala` (or a sibling file if that grows past ~400 lines):
`HttpOnly`, `Secure = config.secure`, `SameSite = config.sameSite`, `Max-Age = OAuthStateStore.TtlSeconds` (300),
`Path=/api/auth/google`. Choice: **reuse the session cookie's derivation, so prod is `SameSite=None; Secure`.**
Why not Lax: the cookie is *set* on the response to the SPA's start XHR and *sent* on the SPA's callback XHR. When
prod is cross-site both are cross-site subresource requests, and Lax/Strict cookies are neither set nor sent there
(RFC 6265bis 5.6.7); only `None; Secure` works. This is exactly why `helio_session` is `None` in prod (HEL-287), and
the binding cookie travels the same two kinds of request. When prod is same-site, `None; Secure` works too. Dev/CI
stay `Lax`, which works because both requests are same-site through the Vite proxy. The path `/api/auth/google`
covers `/api/auth/google/start`, the legacy kickoff and `/api/auth/google/callback`, and no other route.

Proof (both required, see tasks): (a) route tests asserting the exact `Set-Cookie` attributes under
`CookieConfig(secure = true)` and `secure = false`; (b) a Playwright/Chromium probe that:
- sets both a `None` and a `Lax` cookie through a real `Set-Cookie` on the response to a **credentialed cross-site
  `fetch` from the SPA-site page** to the "backend" host (the D0 start shape), never `context.addCookies`;
- uses for the `None` cookie an attribute string identical to the one the `CookieConfig(secure = true)` route test
  asserts (`Path=/api/auth/google`, `HttpOnly`, `Secure`, `SameSite=None`, `Max-Age=300`), and states that source;
- makes a credentialed cross-site `fetch` from a page on a different site to the **sub-path**
  `/api/auth/google/callback`, proving path-matching too;
- records a positive control that the request reached the server (the server-side request line and the raw `Cookie`
  header, or its absence), so a missing Lax cookie cannot be a request that never arrived;
- uses `localhost` vs `127.0.0.1` over http (different sites; both potentially trustworthy in Chromium); if Chromium
  refuses `Secure` over http on loopback, falls back to https with a self-signed cert and `ignoreHTTPSErrors`;
- treats an unexpected result (the `None` cookie not sent) as a finding to escalate, never a skip (constraint C2).
The probe script and its raw output live in the main checkout's `.concertino/runs/HEL-1857/evidence/` (C13), not in
the worktree.

**D5. Every callback response the route completes itself clears the binding cookie.** Success, MFA-required, every
400, 403/409 (HEL-1856), 502 and the route's own 500 carry a deleting `Set-Cookie` with the same Path, `Secure` and
`SameSite` (a cross-site response can only overwrite a `None` cookie with a `None; Secure` one), `Max-Age=0`.
Exempt: an exception that escapes the route (e.g. a DB failure inside `validateAndConsume`) is answered by
`TopLevelErrorHandlers`, outside the route, so it carries no clear; that cookie expires within 300 s. No
callback-local `handleExceptions` is added (it would stop that path reaching `TopLevelErrorHandlers`, which the
HEL-1861 guard depends on; see D9).

**D6. User-visible behavior: no new copy.** A refused callback is the existing `400 Invalid or missing OAuth state
parameter`; the SPA already maps any uncoded failure to `/login?error=oauth_failed`, which shows "Google sign-in
failed. Please try again." That is exactly what an expired or forged state shows today, so a callback opened in
another browser (or the earlier of two tabs, see Risks) shows that message. The one transient user-visible effect is
the rolling-deploy cutover (D7): a sign-in straddling it shows the same message and a retry succeeds. A failed start
request (D0) shows nothing new: it falls back to the legacy kickoff. The Google button gains a pending state (not
re-clickable while the start request is in flight) with no new text. The frontend changes are D0's kickoff in
`LoginPage`/`RegisterPage`, an `authService` function, the `navigateTo.ts` helper and the `httpClient.ts` 401
exemption; `OAuthCallbackPage` is unchanged.

**D7. Migration V153 (additive, nullable) and the rolling-deploy overlap.** `ALTER TABLE oauth_states ADD COLUMN
binding_hash TEXT, ADD COLUMN code_verifier TEXT;` No NOT NULL. Both overlap directions:
- An old-issued row (NULL binding/verifier) reaching a new instance's callback never satisfies the new predicate
  (`binding_hash = ?` is never true for NULL): `400`, generic message, retry succeeds.
- A new-issued state reaching an old instance's callback: the old code consumes the state without checking the
  binding and exchanges the code without `code_verifier`; Google saw a `code_challenge` at kickoff and refuses the
  exchange (`invalid_grant`): `502`, generic message, retry succeeds.
- Security: until cutover completes, old instances do not enforce the binding (the pre-existing exposure, for the
  overlap window only).
- Frontend/backend skew. New bundle + old backend (release window or backend-only rollback): start answers 401
  (pinned by task 1.0), the SPA falls back to the legacy GET, which is today's flow, so sign-in keeps working. Old bundle + new backend: the
  old bundle uses the legacy GET, which binds; it works where cookies are not partitioned and fails closed with the
  generic message where they are, until the tab reloads into the new bundle.
So: no crash and no data hazard; sign-ins straddling the cutover fail with the generic message and a retry
succeeds. Header comment follows V105's style (never edit after apply; shared dev DB). If a sibling lane lands a V153
first, renumber at the merge-from-main step.

**D9. HEL-1861 redaction guard stays intact.** `CapabilityTokenNoLogSinkSpec` (:161-162) forces
`/api/auth/google/callback?code=...&state=<canary>%00` with no cookie; the NUL makes the state DELETE throw and the
exception reach `TopLevelErrorHandlers`, and :180-187 assert a handler line exists for that path. With D2's
no-cookie short-circuit that request would become a plain `400` and the non-vacuity assertion would go red. So:
(a) the guard's forced OAuth request gains a well-formed binding cookie, so the NUL state still reaches the DELETE
and the handler; (b) the binding nonce is added to the guard's `canaries`; (c) no callback-local
`handleExceptions` (D5); (d) the guard's assertions stay byte-for-byte unchanged. Dropping that forced request or
relaxing an assertion is forbidden.

**D10. `Cache-Control: no-store` on the kickoff `302`**, so no intermediary caches a `Set-Cookie`-bearing redirect.

**D8. Folded nits.** `LoginThrottle.lockoutMessage` doc: the wait is in the body for display; `Retry-After` is also
exposed to cross-origin clients since HEL-1990. `CorsExposeApiBase.newRoutes` default becomes
`RateLimitConfig(120, 60)` (constructor verified: `RateLimitConfig(requestsPerWindow: Int, windowSeconds: Int)`).

**D11. Test hook `tokenEndpoint`.** `OAuthRoutes` gains `protected def tokenEndpoint: String` (constant
`https://oauth2.googleapis.com/token`, nothing request-derived) so `GoogleOAuthTokenExchangeSpec` can point the REAL
exchange at a local stub server and assert the posted form carries `code_verifier` (the other specs override the whole
exchange, so nothing else observes it).

## Risks / Trade-offs

- [Two sign-ins started in two tabs of one browser] -> the later cookie overwrites the earlier; the earlier tab's
  callback is refused with the generic message. Accepted: rare, and retrying works.
- [Browsers partitioning or blocking third-party cookies] -> with D0 the binding cookie is created and read by the
  same kinds of SPA-context request as `helio_session` (set on an SPA XHR response, sent on an SPA XHR), so it is in
  the same partition and shares its fate: where the session cookie works the binding cookie works, and where it does
  not, sign-in was already broken. Not proven in Firefox/WebKit (no browser install without owner approval); this
  equivalence rests on the two cookies being created by the same request shape, which the route tests pin.
- [A victim mid-sign-in opens an attacker's callback link] -> the 400 clears the victim's own binding cookie (D5), so
  the victim's in-flight sign-in breaks and a retry fixes it. Self-DoS only; never binds the victim to the attacker.
- [Unauthenticated start is not counted by the general limiter (the HEL-837 gap)] -> each call inserts one
  `oauth_states` row; same exposure as the existing GET kickoff, pruned on every issue. Not new.
- [Legacy `GET /api/auth/google` from a stale cached bundle in a partitioning browser] -> the binding cookie lands in
  the backend's own partition and the callback is refused with the generic message; reloading the tab loads the new
  bundle and the retry succeeds. Fails closed, never weaker.
- [Slick DEBUG logging binds `state` (HEL-1861 residual)] -> the nonce never reaches SQL (only its hash), but the
  verifier is bound in the INSERT. Same residual class, DEBUG-only, off in prod; stated in the PR, not fixed here.
- [Files near the size limit: `GoogleOAuthRoutesSpec` 330, `GoogleOAuthRoutesCallbackSpec` 331,
  `OAuthStateRepositorySpec` 279 lines] -> new tests go in new spec files; any file grown past ~400 is split in this
  PR.

## Migration Plan

No crash and no data hazard in either overlap direction (D7); sign-ins straddling the cutover fail with the generic
message and a retry succeeds; old instances leave the binding unenforced for the overlap window. Rollback: a backend
rollback leaves the new columns unused and the new bundle falls back to the legacy GET (D0 skew fallback), so sign-in
keeps working; a frontend rollback returns to the legacy GET, which the new backend binds. In-flight sign-ins retry.

## Planner Notes

- Self-approved: D1-D8. No new dependency (JDK `SecureRandom`/`MessageDigest`, `java.util.Base64`), no breaking
  API change: the callback's request/response shapes are unchanged; only a browser without the cookie is refused.
- Avoids HEL-1858's files (`ApiRoutesTree.scala`, `ApiTokenRoutes`, `McpRefreshFamilyRoutes`, `RequestValidation`,
  `ConnectMcpPage.tsx`, helio-mcp) and HEL-1987's source-read-limit files.
