## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/bind-oauth-state-browser-pkce/hel-1857`.
- **Round-2 CR 1 (cookie partition): resolved by D0.**
  - Under D0 the binding cookie is set on the response to an SPA XHR (`httpClient`, `withCredentials: true`,
    `httpClient.ts:12-18`). It is read on the SPA's callback XHR (`authService.ts:70`), and both requests run with the
    SPA as the top-level site.
  - `helio_session` is set on that same callback XHR (`OAuthRoutes.scala:158`). Under top-level-site partitioning
    (Firefox TCP), the binding cookie and `helio_session` therefore live in one (SPA site, backend) partition.
  - Under third-party cookie blocking (Safari, or Chrome with 3P blocked), both cookies are blocked together. The
    "shares fate" Risk is now correct in mechanism.
  - Firefox and WebKit are not probed. Because the equivalence follows from the request shape, that is acceptable.
  - The legacy GET's partition failure is named, and it fails closed.
- **No HEL-1858 file is needed.** `oauth.routes` is mounted under `pathPrefix("auth")` inside `requireCsrfHeader`
  (`ApiRoutesTree.scala:100,125`). A new `path("google" / "start")` `post` lives entirely in `OAuthRoutes`.
- **Cookie path.** `API_BASE_URL` is the bare origin (`config/env.ts:1`). `Path=/api/auth/google` path-matches
  `/start`, the legacy kickoff and `/callback`, and nothing else.
- **PWA.** `navigateFallbackDenylist` keeps `/api/` off the shell (`pwaConfig.ts:63`), so the legacy GET still reaches
  the network from an old bundle. The `skipWaiting`/`clientsClaim` claim matches `pwaConfig.ts:43`.
- **Pop-up and navigation.** `window.location.assign` after an `await` is a same-window navigation, not
  `window.open`, so pop-up blockers do not apply. The `rememberReturnTo` stash (`postLoginReturnTo.ts`) still happens
  before the navigation.
- **Schema contract.** `schemas/auth/` exists and `check-schema-drift.mjs` pairs schemas with protocol case classes.
  Task 2.6 is adequate.
- **Round-1 resolutions still hold after the revision.**
  - D9 guard: `CapabilityTokenNoLogSinkSpec.scala:161-162,180-187` are unchanged. With a well-formed cookie, the
    NUL-state DELETE still throws into `TopLevelErrorHandlers`. C1 stands.
  - D5 scope: the route's own completions are unchanged (`OAuthRoutes.scala:133-171`).
  - D7: both overlap directions are covered, but only for backend instances. See CR 1.
  - Red-first: 1.1 and 1.2 compile today (a POST to `/start` is a rejection today, and an unbound callback succeeds
    today), so they are honest assertion-red tests. 1.3 and 1.4 are compile-red and each in its own file. 1.1 observes
    the exchange only through `GoogleOAuthRoutesSupport`, which addresses the round-2 note.
  - Folded nits: still correctly scoped. `LoginThrottle.scala:92` still has the stale `Retry-After` doc, and
    `CorsExposeApiBase.scala:93` still has the `fromEnv()` default.
  - Migration number: V152 is the latest, so V153 is correct.
- **HEL-1856.** `OAuthCallbackPage` is unchanged, and the 403/409 branch only gains the cookie clear. Intact.
- **HEL-1861.** Intact per D9 and C1.
- **SameSite.** It is stated (reuse `CookieConfig.sameSite`, `CookieConfig.scala:16`; prod is `None; Secure`), and
  the 4.2 probe now uses the D0 shape (Set-Cookie on a credentialed cross-site fetch). Adequate.

### Verdict: REFUTE

### Change Requests

1. **Deploy skew and rollback: D0 makes Google sign-in depend on the frontend and backend versions matching. The
   design does not cover that, and its rollback claim is false.**
   - `cd-frontend.yml` and `cd-backend.yml` both trigger independently on the same `v*` tag (lines 7-9 of each), and
     they run in parallel.
   - `docs/deployment.md:359-361` documents an independent backend rollback ("Cloud Run traffic split to previous
     revision") and an independent frontend rollback.
   - A new bundle against an old backend (either the release window, if Firebase finishes first, or any backend-only
     rollback) sends `POST /api/auth/google/start` to a server with no such route. The old `OAuthRoutes` has only
     `path("google")` `get` and `google/callback`, so this is a rejection, 404/405. The SPA then shows "Google sign-in
     failed" to **every** Google user. A retry does not help; only a frontend rollback does.
   - D7, D6 and the Migration Plan ("Rollback: old code ignores the new columns; in-flight sign-ins retry") cover
     backend instances only.
   - Required: do one of these.
     - (a) Make the SPA fall back to the legacy top-level `GET /api/auth/google` navigation when start answers
       404/405. This is never weaker: on a new backend the legacy GET binds too, and on an old backend it is today's
       flow. Add a frontend test for it.
     - (b) Name the window and the rollback breakage as a user-visible effect, and escalate accepting it, since it is
       a product and operations call.
   - Either way, correct the Migration Plan's rollback sentence and add the frontend/backend skew direction to D7.

2. **The CSRF scenario and task 1.1 claim a refusal the existing directive does not produce.**
   - `requireCsrfHeader` passes every non-GET request that carries **no** `helio_session` cookie. See
     `AuthDirectives.scala:197-207` ("`case None => pass`"), and its doc: "register/login naturally exempt
     themselves".
   - So the spec scenario "Start without the CSRF header is refused … as every other non-GET route is, and no state
     is issued" is false for the normal caller, an unauthenticated browser.
   - Task 1.1's "is refused without the CSRF header" cannot go green without new route-local CSRF logic, which would
     contradict "as every other non-GET route is".
   - A test that constructs `OAuthRoutes` directly never runs the directive at all.
   - Required:
     - Restate D0 and the scenario to match the real rule: the header is required only when a session cookie is
       present.
     - Either drop the refusal test, or make it send a `helio_session` cookie through the full `ApiRoutes` tree.
     - State why an unheadered, cookieless start is harmless: the attacker cannot read the response, learns no
       state, and can at most overwrite a binding cookie, which the legacy GET already allows by top-level navigation.
   - Do not add a route-local check to make a mis-specified test pass.

3. **The frontend test plan is not executable as written, and it has no mutations.**
   - (a) **No seam for `window.location.assign`.** Task 1.5 asserts the page "assigns `authorizationUrl`", but jsdom
     26 makes `window.location` non-configurable. `LoginPage.test.tsx:166-172` documents exactly this, and the
     existing tests only check the `sessionStorage` stash. Name the seam: a tiny navigation helper module that the
     test can mock with `jest.mock`. Then 1.5 asserts the exact URL from the mocked start response, not just that
     "something navigated".
   - (b) **Name the existing tests that change.** `LoginPage.test.tsx:12`, `RegisterPage.test.tsx:12` and
     `app/connectMcpReturnTo.test.tsx:16` use factory `jest.mock`s of `authService`. Without `startGoogleSignIn` they
     silently exercise the failure path, yet stay green. Task 3.1 must name them and add the mock.
   - (c) **Add frontend mutations to 4.1**, each turning a named 1.5 test red:
     - navigate to the legacy URL instead of `authorizationUrl`;
     - drop the failure-path navigation;
     - drop the pending guard;
     - (with CR 1a) drop the 404/405 fallback.
   - (d) **The pending state can stick after the back button.** It is the only new UI state, and it is set before a
     navigation away. A page restored from the back-forward cache keeps React state, so after Back from Google the
     button stays disabled until the page is reloaded. State how pending is reset (for example on `pageshow` with
     `persisted`, or by clearing it right before `assign`), and cover it in 1.5.

### Non-blocking notes

- `POST /api/auth/google/start` is unauthenticated, so the general limiter does not count it (the HEL-837 gap). Each
  call inserts an `oauth_states` row. This is the same exposure as the existing legacy GET, not new, but worth one
  line in Risks.
- On `RegisterPage`, the failure path lands the user on `/login?error=oauth_failed`, leaving the register page. That
  matches today's callback failures, and D6 already implies it. Making it explicit is optional.
- No e2e test clicks the Google button (only `auth-cookie-migration.spec.ts` stubs the callback). AC3 is met by the
  route test, which is adequate.
- D-numbering order (D0 first, then D7 after D9/D10) is cosmetic.
