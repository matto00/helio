## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 17e458bdb04f9cb1b3ab0cf402c59e23c2f60bf6. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=bug/bind-oauth-state-browser-pkce/hel-1857`.
- **Round-3 CR 2 (the CSRF rule): resolved.**
  - `requireCsrfHeader` passes when there is no `helio_session` cookie and answers 403 when the cookie is present
    without the header (`AuthDirectives.scala:197-207`).
  - D0 and the spec scenario now state exactly that rule. Task 1.1 tests the refusal through the full `ApiRoutes`
    tree with a session cookie. No route-local check is added. The harmlessness argument for a cookieless start is
    stated.
- **Round-3 CR 3 (frontend test plan): resolved.**
  - The `navigateTo.ts` mock seam is named. 1.5 asserts the exact mocked `authorizationUrl`.
  - Task 3.2 names the three factory mocks. It also says "any other found by grep", which covers
    `LoginPage.lockout.test.tsx:18` and `authErrors.seam.test.tsx:19`; both are factory mocks that render
    `LoginPage`.
  - Frontend mutations are in 4.1.
  - The `pageshow`/`persisted` reset is designed and tested.
- **Round-3 CR 1 (frontend/backend skew): the text is revised, but the mechanism is wrong.** See CR 1 below.
- **Still intact.**
  - HEL-1856: `OAuthCallbackPage` is unchanged, and the 403/409 responses only gain the cookie clear (D5, D6).
  - HEL-1861: D9 and C1 are unchanged.
  - SameSite: stated as reuse of `CookieConfig.sameSite`, so prod is `None; Secure`. It is proven by the D4 probe
    (Set-Cookie on a credentialed cross-site fetch, sub-path, positive control).
  - The folded nits are scoped to one comment and one default.
  - V153 is the next free migration number.
  - No HEL-1858 file is needed: the new `path("google" / "start")` lives in `OAuthRoutes`, under the existing
    `pathPrefix("auth")` mount.
- **Old-backend response to `POST /api/auth/google/start`, derived from the route tree at HEAD.**
  - `OAuthRoutes.scala:104,115` match only `path("google")` with `get` and `path("google" / "callback")` with
    `get`. `AuthRoutes` matches `register`, `login` and `logout`. None of these matches `google/start`.
  - `ApiRoutesTree.scala:105-130` concatenates four branches in order: `pathPrefix("auth")`, `connectors/completion`,
    `optionalAuthenticate` and `authenticate`. A request no route matches falls through to the last one.
  - `authenticate` (`AuthDirectives.scala:80-89`) **completes** `401 Unauthorized` when there is no credential. It
    does not reject, so no 404 or 405 is ever produced.
  - The caller is a signed-out user on the login or register page, so the old backend answers **401**.
  - The response also hits the global axios interceptor (`httpClient.ts:28-41`). It treats a 401 on any URL other
    than `/api/auth/me` or `/api/auth/mfa` as an expired session: it dispatches `auth/clearAuth` and calls
    `navigate("/login")`.

### Verdict: REFUTE

### Change Requests

1. **The skew fallback is keyed on status codes the old backend never returns. CR 1 from round 3 is therefore not
   resolved, and test 1.5 would prove the wrong thing.**
   - **Where the plan stands:** D0, D7, the Migration Plan, the spec ("If the call answers 404 or 405 (an older
     server)"), task 1.5 and the 4.1 mutation all fall back only on 404/405.
   - **What the old backend actually does:** a signed-out browser gets **401** from the `authenticate` branch, as
     traced above.
   - **The consequence:** during the release window, and after any backend-only rollback, every Google sign-in
     still lands on "Google sign-in failed". That is exactly the outage round 3 asked to prevent. The rollback
     sentence in the Migration Plan stays false.
   - **Why the tests would not catch it:** a jest test that mocks a 404 goes green while the real seam is broken.
   - **A second problem:** the 401 also fires the global interceptor (`httpClient.ts:31-38`). That interceptor
     clears auth and does an SPA `navigate("/login")` in parallel with the page's own handler, so on `RegisterPage`
     the two navigations race.
   - **Required changes:**
     - (a) Derive the fallback trigger from the old backend's real response. One option is to fall back to the
       legacy GET on any non-2xx or network failure: the design itself argues the legacy GET is never weaker on a
       new backend. The other is to include 401 explicitly. Either way, state the choice and why. Correct D0, D7,
       the Migration Plan, the spec scenario and the 1.5/4.1 wording to match.
     - (b) Add a **seam test** that pins the old-backend status. For example, a full-`ApiRoutes` backend test (red
       at HEAD) that records an unauthenticated `POST /api/auth/google/start` getting 401 today. Its output is the
       citation for the frontend test's mocked status. Do not hand-pick a status in jest.
     - (c) Decide how the start call relates to the 401 interceptor and test it. Either exempt
       `/api/auth/google/start` the way `/api/auth/me` and `/api/auth/mfa` are exempted, or show that the
       interceptor's `navigate("/login")` cannot win over or disturb the fallback navigation. Task 3.1 then names
       `httpClient.ts` as a changed file if it is touched.

### Non-blocking notes

- Spec: "A state with no stored verifier SHALL be rejected like an unknown state." Under D2 the DELETE has already
  consumed such a row before the NULL verifier is seen. This is harmless, because new rows always carry both
  columns, but the implementation must map a NULL `RETURNING` value to `None` rather than to `Some(null)`.
- Task 3.2: name `LoginPage.lockout.test.tsx` and `authErrors.seam.test.tsx` explicitly rather than relying on
  "found by grep".
